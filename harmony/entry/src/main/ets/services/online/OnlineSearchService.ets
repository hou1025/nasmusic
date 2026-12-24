// 方案B 在线搜索编排：并发已注册音源、单源超时、去重、按音质分层 + 来源轮转排序。
// 语义对齐 Android core/OnlineResults.kt 的 arrangeOnlineResults / arrangeByQuality：
//   按 qualityRank 分层，层内按来源分组，再 round-robin 交错，保证各源结果均衡露出。
// 阶段1 只注册咪咕(musicdl) + 酷我；阶段2 追加 QQ / 网易云只需 register() 一行。
// 合规：单源失败不影响其它源；不携带用户 Cookie；不做任何付费绕过。
import { hilog } from '@kit.PerformanceAnalysisKit';
import {
  OnlineTrack, OnlineSourceOutcome, OnlineSearchBundle, AudioTarget,
  WebSourceKey, qualityRank, emptyAudioTarget
} from '../../model/OnlineTrack';
import { SearchSource, dedupeKey, failedOutcome } from './SearchSource';
import { MiguSource } from './sources/MiguSource';
import { KuwoSource } from './sources/KuwoSource';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'OnlineSearchService';
const SOURCE_TIMEOUT_MS: number = 35000;
const MAX_PER_SOURCE: number = 10;

/** 单源超时包装：超时返回带中文原因的失败 outcome，绝不抛到编排层。 */
async function withTimeout(source: SearchSource, keyword: string): Promise<OnlineSourceOutcome> {
  const started: number = Date.now();
  const timeout = new Promise<OnlineSourceOutcome>((resolve) => {
    setTimeout(() => {
      resolve(failedOutcome(source.key, `搜索超时（${SOURCE_TIMEOUT_MS / 1000}s）`, Date.now() - started));
    }, SOURCE_TIMEOUT_MS);
  });
  const work = source.search(keyword).catch((error: Object): OnlineSourceOutcome => {
    const e: Error = error as Error;
    return failedOutcome(source.key, e.message.length > 0 ? e.message : '未知错误', Date.now() - started);
  });
  return Promise.race([work, timeout]);
}

export class OnlineSearchService {
  private sources: SearchSource[] = [];

  constructor() {
    // 阶段1：咪咕 + 酷我。QQ / 网易云留阶段2。
    this.sources.push(new MiguSource());
    this.sources.push(new KuwoSource());
  }

  /** 阶段2 追加音源的唯一入口。 */
  register(source: SearchSource): void {
    if (this.sources.findIndex((item: SearchSource) => item.key === source.key) < 0) {
      this.sources.push(source);
    }
  }

  sourceOf(key: WebSourceKey): SearchSource | undefined {
    return this.sources.find((item: SearchSource) => item.key === key);
  }

  /** 已启用的音源 key（供 UI 四源胶囊做「未开放」置灰判断）。 */
  enabledKeys(): WebSourceKey[] {
    return this.sources.map((item: SearchSource) => item.key);
  }

  /** 完整结果：含每个源的 outcome、耗时与错误。 */
  async search(keyword: string): Promise<OnlineSearchBundle> {
    const tasks: Promise<OnlineSourceOutcome>[] = [];
    for (const source of this.sources) {
      tasks.push(withTimeout(source, keyword));
    }
    const outcomes: OnlineSourceOutcome[] = await Promise.all(tasks);
    // 单源上限裁剪，避免异常服务端打爆内存。
    for (const outcome of outcomes) {
      if (outcome.tracks.length > MAX_PER_SOURCE) {
        outcome.tracks = outcome.tracks.slice(0, MAX_PER_SOURCE);
        outcome.count = outcome.tracks.length;
      }
    }
    const total: number = outcomes.reduce((sum: number, o: OnlineSourceOutcome) => sum + o.count, 0);
    hilog.info(DOMAIN, TAG, 'search %{public}s: %{public}d tracks', keyword, total);
    return { keyword: keyword, outcomes: outcomes, total: total };
  }

  /** 供 UI 直接渲染的扁平列表：去重 + 排序（对齐 arrangeOnlineResults）。 */
  async searchFlat(keyword: string): Promise<OnlineTrack[]> {
    const bundle: OnlineSearchBundle = await this.search(keyword);
    const all: OnlineTrack[] = [];
    for (const outcome of bundle.outcomes) {
      for (const track of outcome.tracks) {
        all.push(track);
      }
    }
    return arrangeOnlineResults(all, keyword);
  }

  /** 点播前解析真实地址；返回 url 为空表示无公开直链，UI 应弱化提示而非崩溃。 */
  async resolveUrl(track: OnlineTrack): Promise<OnlineTargetResult> {
    const source: SearchSource | undefined = this.sourceOf(track.source);
    if (source === undefined) {
      return { url: '', provider: '', ext: 'mp3' };
    }
    const target = await source.resolveUrl(track);
    return { url: target.url, provider: target.provider, ext: target.ext, target: target };
  }

  async lyric(track: OnlineTrack, targetUrl: string): Promise<string> {
    const source: SearchSource | undefined = this.sourceOf(track.source);
    if (source === undefined) {
      return '';
    }
    // lyric(target) 需要 AudioTarget；这里用已解析的 url 构造最小 target。
    const target: AudioTarget = emptyAudioTarget();
    target.url = targetUrl;
    target.provider = track.source;
    return source.lyric(target);
  }
}

/** 点播解析结果（避免 UI 直接依赖 AudioTarget 的全部字段）。 */
export interface OnlineTargetResult {
  url: string;
  provider: string;
  ext: string;
  target?: AudioTarget;
}

/**
 * 对齐 Android arrangeByQuality：
 * 1) 去重（标题+歌手归一化），重复时保留 qualityRank 更高者；
 * 2) 按 qualityRank 分层（flac > 320k > 192k > 128k > unknown）；
 * 3) 层内按来源分组，round-robin 交错取出，保证各源均衡露出；
 * 4) restricted 曲目降权到该层末尾（弱化展示而非隐藏）。
 */
export function arrangeOnlineResults(tracks: OnlineTrack[], keyword: string): OnlineTrack[] {
  const seen: Map<string, OnlineTrack> = new Map<string, OnlineTrack>();
  for (const track of tracks) {
    const key: string = dedupeKey(track.title, track.artists);
    const existing: OnlineTrack | undefined = seen.get(key);
    if (existing === undefined) {
      seen.set(key, track);
    } else if (qualityRank(maxQualityOf(track)) > qualityRank(maxQualityOf(existing))) {
      seen.set(key, track);
    }
  }
  const unique: OnlineTrack[] = Array.from(seen.values());

  // 分层：按最高音质档位。
  const tiers: Map<number, OnlineTrack[]> = new Map<number, OnlineTrack[]>();
  for (const track of unique) {
    const rank: number = qualityRank(maxQualityOf(track));
    const bucket: OnlineTrack[] | undefined = tiers.get(rank);
    if (bucket === undefined) {
      tiers.set(rank, [track]);
    } else {
      bucket.push(track);
    }
  }
  const ranks: number[] = Array.from(tiers.keys()).sort((a: number, b: number) => b - a);
  const out: OnlineTrack[] = [];
  for (const rank of ranks) {
    const tier: OnlineTrack[] = tiers.get(rank) ?? [];
    const bySource: Map<WebSourceKey, OnlineTrack[]> = new Map<WebSourceKey, OnlineTrack[]>();
    const order: WebSourceKey[] = [];
    for (const track of tier) {
      const bucket: OnlineTrack[] | undefined = bySource.get(track.source);
      if (bucket === undefined) {
        bySource.set(track.source, [track]);
        order.push(track.source);
      } else {
        bucket.push(track);
      }
    }
    // Android 把 MUSICDL（已验证直链）放首位优先露面。
    order.sort((a: WebSourceKey, b: WebSourceKey) =>
      (a === WebSourceKey.MUSICDL ? -1 : 0) - (b === WebSourceKey.MUSICDL ? -1 : 0));
    let max: number = 0;
    for (const bucket of bySource.values()) {
      max = Math.max(max, bucket.length);
    }
    for (let round: number = 0; round < max; round++) {
      for (const key of order) {
        const bucket: OnlineTrack[] | undefined = bySource.get(key);
        const track: OnlineTrack | undefined = bucket === undefined ? undefined : bucket[round];
        if (track !== undefined) {
          out.push(track);
        }
      }
    }
  }
  // restricted 稳定降权到末尾（弱化展示，不隐藏）。
  const normal: OnlineTrack[] = out.filter((t: OnlineTrack) => !t.restricted);
  const restricted: OnlineTrack[] = out.filter((t: OnlineTrack) => t.restricted);
  return normal.concat(restricted);
}

function maxQualityOf(track: OnlineTrack): string {
  let best: string = 'unknown';
  let rank: number = -1;
  for (const quality of track.qualities) {
    const current: number = qualityRank(quality);
    if (current > rank) {
      rank = current;
      best = quality;
    }
  }
  return best;
}

/** 全局单例，供 UI 直接调用。 */
export const onlineSearchService: OnlineSearchService = new OnlineSearchService();
