// 职责：音乐去重判定引擎（DUP-01~DUP-05）——三级判定 / 元数据相似度 / UnionFind 分组 /
// keeper 音质排序 / 阈值即时重分组。无 IO、无平台依赖，完整移植 Android 端 core/DedupeEngine.kt。
// 结果模型见 model/DedupeResult.ets；分析范围控制/UI（DUP-06~08）留后续批次。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import { Song, SourceType } from '../model/Song';
import {
  DedupeLevel, DedupeSettings, DedupePair, DuplicateItem, DuplicateGroup,
  defaultDedupeSettings
} from '../model/DedupeResult';

/** 命中结果（内部）。 */
interface DedupeMatch {
  level: DedupeLevel;
  similarity: number;
  reason: string;
}

/** 规范化后的标题/歌手/文件名。 */
interface Norm {
  title: string;
  artist: string;
  fileName: string;
}

/** 分析进度回调：done/total/found。 */
export type OnProgress = (done: number, total: number, found: number) => void;
/** 分批配对回调，供 UI 边算边显示。 */
export type OnPairs = (pairs: DedupePair[]) => void;
/** 中断检查回调：true 表示停止。 */
export type ShouldStop = () => boolean;

const LOSSLESS_TOKENS: string[] = [
  'flac', 'wav', 'ape', 'alac', 'aiff', 'aif', 'dsf', 'dff', 'wv', 'pcm', 'dsd', 'tta'
];

// 版本/音质噪音词：规范化时从标题剔除，避免“同一首歌”被判成不同。
const NOISE_TOKENS: string[] = [
  'remastered', 'remaster', 'live', 'explicit', 'clean', 'version', 'radio edit',
  'instrumental', 'karaoke', 'acoustic', 'demo', 'bonus', 'deluxe', 'mono', 'stereo',
  '320k', '192k', '128k', 'flac', 'mp3', '无损', '母带', '发烧', '高清', '现场版',
  '伴奏', '原版', 'remix', 'cover', 'edit', 'mix', 'hq', 'sq', 'hd'
];

// 正则用 g 标志以 replaceAll（对应 Kotlin Regex.replace 默认全部替换）。
const EXT_RE: RegExp = /\.(mp3|flac|m4a|aac|wav|ogg|oga|opus|wma|ape|alac|aiff|aif|dsf|dff|wv|mp4)$/g;
const PAREN_RE: RegExp = /\([^)]*\)|\[[^\]]*\]|（[^）]*）|【[^】]*】|\{[^\}]*\}/g;
const FEAT_RE: RegExp = /\s*(feat\.?|ft\.?|featuring|with|&)\s+.*$/gi;
const TRACK_RE: RegExp = /^\d{1,3}\s*[-_.·]\s*/;

/** 取最后一个分隔符之后的片段（对齐 Kotlin substringAfterLast）。 */
function afterLast(value: string, separators: string[]): string {
  let result: string = value;
  for (const sep of separators) {
    const idx: number = result.lastIndexOf(sep);
    if (idx >= 0) {
      result = result.substring(idx + sep.length);
    }
  }
  return result;
}

/** 是否字母或数字（覆盖 ASCII / CJK / 假名 / 韩文 / 拉丁扩展），对齐 Kotlin isLetterOrDigit。 */
function isLetterOrDigitChar(code: number): boolean {
  if (code >= 48 && code <= 57) return true;      // 0-9
  if (code >= 65 && code <= 90) return true;      // A-Z
  if (code >= 97 && code <= 122) return true;     // a-z
  if (code >= 0x00c0 && code <= 0x024f) return true; // 拉丁扩展
  if (code >= 0x3040 && code <= 0x30ff) return true; // 假名
  if (code >= 0x3400 && code <= 0x9fff) return true; // CJK
  if (code >= 0xac00 && code <= 0xd7af) return true; // 韩文
  return false;
}

/** 全角转半角 + 小写 + 去括号/版本词/音质标记/标点，只保留文字与数字。 */
function plain(raw: string, dropNoise: boolean): string {
  let s: string = raw.trim().toLowerCase();
  if (dropNoise) {
    s = s.replace(EXT_RE, '');
    s = s.replace(PAREN_RE, ' ');
    s = s.replace(FEAT_RE, '');
    s = s.replace(TRACK_RE, '');
    for (const w of NOISE_TOKENS) {
      s = s.split(w).join(' ');
    }
  }
  const parts: string[] = [];
  for (let i: number = 0; i < s.length; i++) {
    const code: number = s.charCodeAt(i);
    if (code === 0x3000) {
      parts.push(' ');
    } else if (code >= 0xff01 && code <= 0xff5e) {
      // 全角 ASCII -> 半角（偏移 0xFEE0）。
      parts.push(String.fromCharCode(code - 0xfee0));
    } else if (isLetterOrDigitChar(code)) {
      parts.push(s.charAt(i));
    }
  }
  return parts.join('');
}

function normalize(song: Song): Norm {
  return {
    title: plain(song.title, true),
    artist: plain(song.artist, false),
    fileName: plain(afterLast(song.uri, ['/', '\\']), true)
  };
}

function isLossless(song: Song): boolean {
  const ext: string = afterLast(song.uri, ['.']);
  const text: string = `${song.mimeType} ${ext}`.toLowerCase();
  for (const token of LOSSLESS_TOKENS) {
    if (text.includes(token)) {
      return true;
    }
  }
  return false;
}

/** 音质分：数值越大音质越好（无损权重最高 + 码率 + 采样率微调）。 */
export function qualityScore(song: Song): number {
  let kbps: number = 0;
  if (song.bitrate > 0) {
    kbps = song.bitrate / 1000;
  } else if (song.sizeBytes > 0 && song.durationMs > 0) {
    kbps = (song.sizeBytes * 8 / 1000) / (song.durationMs / 1000);
  }
  return (isLossless(song) ? 1000 : 0) + kbps + song.sampleRate / 1000 * 0.1;
}

/** 可读音质标签：格式 + 无损/码率 + HiRes，供去重结果逐首展示。 */
export function qualityLabel(song: Song): string {
  const ext: string = afterLast(song.uri, ['.']).toLowerCase();
  const mime: string = afterLast(song.mimeType, ['/']).toLowerCase();
  const fmt: string = ext.length > 0 ? ext.toUpperCase() : (mime.length > 0 ? mime.toUpperCase() : '音频');
  let kbps: number = 0;
  if (song.bitrate > 0) {
    kbps = Math.floor(song.bitrate / 1000);
  } else if (song.sizeBytes > 0 && song.durationMs > 0) {
    kbps = Math.floor((song.sizeBytes * 8 / 1000) / (song.durationMs / 1000));
  }
  let out: string = fmt;
  if (isLossless(song)) {
    out += ' · 无损';
  } else if (kbps > 0) {
    out += ` · ${kbps}k`;
  }
  if (song.sampleRate >= 96000) {
    out += ' · HiRes';
  } else if (song.sampleRate >= 48000) {
    out += ` · ${Math.floor(song.sampleRate / 1000)}kHz`;
  }
  return out;
}

/** 中文/英文通用 bigram Dice 系数，短标题也能给出稳定相似度。 */
function bigrams(s: string): Set<string> {
  const out: Set<string> = new Set<string>();
  if (s.length === 0) {
    return out;
  }
  if (s.length < 2) {
    out.add(s);
    return out;
  }
  for (let i: number = 0; i < s.length - 1; i++) {
    out.add(s.substring(i, i + 2));
  }
  return out;
}

function dice(a: string, b: string): number {
  if (a === b) return 1;
  if (a.length < 2 || b.length < 2) return 0;
  const ga: Set<string> = bigrams(a);
  const gb: Set<string> = bigrams(b);
  let inter: number = 0;
  for (const g of ga) {
    if (gb.has(g)) {
      inter++;
    }
  }
  return 2 * inter / (ga.size + gb.size);
}

/** 歌手一致：任一为空时宽容放过（很多曲库缺歌手标签）。 */
function artistCompatible(a: Norm, b: Norm, minSim: number): boolean {
  if (a.artist.length === 0 || b.artist.length === 0) return true;
  if (a.artist === b.artist || a.artist.includes(b.artist) || b.artist.includes(a.artist)) return true;
  return dice(a.artist, b.artist) >= minSim;
}

/** 跨来源同曲判定：本地与网络音源同名歌曲，标题高度一致即纳入同组。 */
function matchCrossSource(a: Song, b: Song, na: Norm, nb: Norm): DedupeMatch | undefined {
  if (a.sourceType === b.sourceType) return undefined;
  if (na.title.length < 2 || nb.title.length < 2) return undefined;
  const sim: number = dice(na.title, nb.title);
  if (sim >= 0.85 && artistCompatible(na, nb, 0.5)) {
    return {
      level: DedupeLevel.SAME_RECORDING,
      similarity: 0.86,
      reason: `本地与网络音源的同名歌曲（${labelOf(a.sourceType)} / ${labelOf(b.sourceType)}）`
    };
  }
  return undefined;
}

/** 来源短标签（仅用于 reason 文案，与 Song.sourceLabel 同口径）。 */
function labelOf(type: SourceType): string {
  switch (type) {
    case SourceType.LOCAL: return '本地';
    case SourceType.SMB: return 'NAS · SMB';
    case SourceType.WEBDAV: return 'NAS · WebDAV';
    case SourceType.FNOS: return '飞牛音乐';
    case SourceType.ONLINE: return '在线曲库';
    default: return '未知来源';
  }
}

/** 分层判定：三级 + 跨来源专用通道。 */
function match(a: Song, b: Song, na: Norm, nb: Norm, cfg: DedupeSettings): DedupeMatch | undefined {
  const cross: DedupeMatch | undefined = matchCrossSource(a, b, na, nb);
  if (cross !== undefined) {
    return cross;
  }

  // 第 1 层：完全相同的文件。
  if (a.uri === b.uri) {
    return { level: DedupeLevel.EXACT, similarity: 1, reason: '曲库中同一路径被重复收录' };
  }
  const sizeSame: boolean = a.sizeBytes > 0 && a.sizeBytes === b.sizeBytes;
  const durKnown: boolean = a.durationMs > 0 && b.durationMs > 0;
  const durSame: boolean = durKnown && Math.abs(a.durationMs - b.durationMs) <= 1500;
  if (sizeSame && durSame && na.fileName.length > 0 && na.fileName === nb.fileName) {
    return { level: DedupeLevel.EXACT, similarity: 1, reason: '文件大小、时长与文件名完全一致' };
  }

  // 第 2 层：同一音频流，只是标签/容器/来源不同。
  if (sizeSame && durSame) {
    return { level: DedupeLevel.SAME_AUDIO, similarity: 0.97, reason: '文件大小与时长一致，疑似同一音频流' };
  }
  if (durSame && a.mimeType.length > 0 && a.mimeType === b.mimeType &&
      a.bitrate > 0 && a.bitrate === b.bitrate &&
      na.title.length >= 2 && dice(na.title, nb.title) >= 0.90) {
    return { level: DedupeLevel.SAME_AUDIO, similarity: 0.95, reason: '编码参数一致，仅标签不同' };
  }

  // 第 3 层：同一录音的不同版本。时长未知时只认标题+歌手几乎完全一致，避免误报。
  if (!durKnown) {
    if (na.title.length >= 4 && nb.title.length >= 4 &&
        dice(na.title, nb.title) >= 0.94 && artistCompatible(na, nb, 0.90)) {
      return { level: DedupeLevel.SAME_RECORDING, similarity: 0.60, reason: '标题与歌手一致（时长未知）' };
    }
    return undefined;
  }
  const tol: number = Math.max(cfg.durationFloorMs, Math.max(a.durationMs, b.durationMs) * cfg.durationTolerance);
  if (Math.abs(a.durationMs - b.durationMs) > tol) {
    return undefined;
  }
  const titleSim: number = (na.title.length >= 2 && nb.title.length >= 2) ? dice(na.title, nb.title) : 0;
  if (titleSim < 0.62 || !artistCompatible(na, nb, 0.55)) {
    return undefined;
  }
  const durPenalty: number = Math.min(
    Math.abs(a.durationMs - b.durationMs) / Math.max(1, Math.max(a.durationMs, b.durationMs)) * 0.12,
    0.06
  );
  const sim: number = clamp(0.56 + 0.38 * titleSim - durPenalty, 0.5, 0.94);
  return {
    level: DedupeLevel.SAME_RECORDING,
    similarity: sim,
    reason: '标题/歌手相近且时长接近，疑似同一录音的不同版本'
  };
}

/** 时长排序键：未知时长的排在末尾。 */
function durKey(ms: number): number {
  return ms > 0 ? ms : Number.MAX_SAFE_INTEGER / 4;
}

/** 有序数组里第一个 > value 的下标。 */
function upperBound(sorted: number[], value: number): number {
  let lo: number = 0;
  let hi: number = sorted.length;
  while (lo < hi) {
    const mid: number = (lo + hi) >>> 1;
    if (sorted[mid] <= value) {
      lo = mid + 1;
    } else {
      hi = mid;
    }
  }
  return lo;
}

function clamp(value: number, min: number, max: number): number {
  return Math.max(min, Math.min(max, value));
}

/** 配对去重键：小下标在前，用字符串避免 32 位位运算溢出。 */
function pairKey(a: number, b: number): string {
  const lo: number = Math.min(a, b);
  const hi: number = Math.max(a, b);
  return `${lo}:${hi}`;
}

/**
 * 分析曲库，产出所有 similarity >= ceiling 的配对。
 * 分级流水线：按时长排序 → 滑动窗口 → 分层判定；随后按标题补一轮跨来源通道。
 * onPairs 分批交出结果，shouldStop 可随时中断。
 */
export function analyze(
  songs: Song[],
  cfg: DedupeSettings,
  onProgress: OnProgress = (): void => {},
  onPairs: OnPairs = (): void => {},
  shouldStop: ShouldStop = (): boolean => false
): DedupePair[] {
  const n: number = songs.length;
  if (n < 2) {
    return [];
  }
  const norms: Norm[] = songs.map((s: Song): Norm => normalize(s));
  const order: number[] = [];
  for (let i: number = 0; i < n; i++) {
    order.push(i);
  }
  order.sort((x: number, y: number): number => durKey(songs[x].durationMs) - durKey(songs[y].durationMs));
  const sortedDur: number[] = order.map((idx: number): number => durKey(songs[idx].durationMs));

  const out: DedupePair[] = [];
  let flushed: number = 0;
  for (let pos: number = 0; pos < n - 1; pos++) {
    if (shouldStop()) {
      break;
    }
    const i: number = order[pos];
    const base: number = sortedDur[pos];
    const limit: number = base + Math.max(cfg.durationFloorMs, base * cfg.durationTolerance);
    const end: number = upperBound(sortedDur, limit);
    if (end <= pos + 1) {
      if (pos % 200 === 0) {
        onProgress(pos, n, out.length);
      }
      continue;
    }
    for (let k: number = pos + 1; k < end; k++) {
      const j: number = order[k];
      const m: DedupeMatch | undefined = match(songs[i], songs[j], norms[i], norms[j], cfg);
      if (m !== undefined && m.similarity >= cfg.ceiling) {
        out.push({ a: i, b: j, similarity: m.similarity, level: m.level, reason: m.reason });
      }
    }
    if (pos % 200 === 0) {
      onProgress(pos, n, out.length);
      if (out.length > flushed) {
        onPairs(out.slice(flushed));
        flushed = out.length;
      }
    }
  }

  // 标题索引通道：按规范化标题补一轮，让本地+云上跨来源同曲进入同组。
  const byTitle: Map<string, number[]> = new Map<string, number[]>();
  for (let i: number = 0; i < n; i++) {
    const t: string = norms[i].title;
    if (t.length >= 2) {
      const bucket: number[] | undefined = byTitle.get(t);
      if (bucket !== undefined) {
        bucket.push(i);
      } else {
        byTitle.set(t, [i]);
      }
    }
  }
  const existing: Set<string> = new Set<string>();
  for (const p of out) {
    existing.add(pairKey(p.a, p.b));
  }
  for (const idxs of byTitle.values()) {
    if (shouldStop()) {
      break;
    }
    for (let x: number = 0; x < idxs.length; x++) {
      for (let y: number = x + 1; y < idxs.length; y++) {
        const i: number = idxs[x];
        const j: number = idxs[y];
        if (songs[i].sourceType === songs[j].sourceType) {
          continue;
        }
        const key: string = pairKey(i, j);
        if (existing.has(key)) {
          continue;
        }
        existing.add(key);
        const m: DedupeMatch | undefined = matchCrossSource(songs[i], songs[j], norms[i], norms[j]);
        if (m !== undefined && m.similarity >= cfg.ceiling) {
          out.push({ a: i, b: j, similarity: m.similarity, level: m.level, reason: m.reason });
        }
      }
    }
  }
  onProgress(n, n, out.length);
  if (out.length > flushed) {
    onPairs(out.slice(flushed));
  }
  return out;
}

/** 并查集：路径压缩分组。 */
class UnionFind {
  private parent: number[] = [];

  constructor(n: number) {
    for (let i: number = 0; i < n; i++) {
      this.parent.push(i);
    }
  }

  find(x: number): number {
    let r: number = x;
    while (this.parent[r] !== r) {
      r = this.parent[r];
    }
    let c: number = x;
    while (this.parent[c] !== r) {
      const next: number = this.parent[c];
      this.parent[c] = r;
      c = next;
    }
    return r;
  }

  union(a: number, b: number): void {
    const ra: number = this.find(a);
    const rb: number = this.find(b);
    if (ra !== rb) {
      this.parent[ra] = rb;
    }
  }
}

/** keeper 比较器：音质分 > 体积 > 时长 > 路径长度 > 路径（降序优先保留）。 */
function keeperCompare(songs: Song[], x: number, y: number): number {
  const a: Song = songs[x];
  const b: Song = songs[y];
  const q: number = qualityScore(b) - qualityScore(a);
  if (q !== 0) return q;
  const sr: number = b.sizeBytes - a.sizeBytes;
  if (sr !== 0) return sr;
  const dr: number = b.durationMs - a.durationMs;
  if (dr !== 0) return dr;
  const pr: number = a.uri.length - b.uri.length;
  if (pr !== 0) return pr;
  return a.uri < b.uri ? -1 : (a.uri > b.uri ? 1 : 0);
}

/**
 * 按阈值把配对连成组：只过滤查询，不重新分析（拖动滑块即时生效）。
 * 组内 items[0] 恒为推荐保留项（keeper），similarity 相对 keeper 计算。
 */
export function buildGroups(songs: Song[], pairs: DedupePair[], threshold: number): DuplicateGroup[] {
  const active: DedupePair[] = pairs.filter((p: DedupePair): boolean => p.similarity >= threshold);
  if (active.length === 0 || songs.length === 0) {
    return [];
  }
  const uf: UnionFind = new UnionFind(songs.length);
  for (const p of active) {
    uf.union(p.a, p.b);
  }

  // 每首歌与相邻成员的最小“不相似度”，用于给组内成员标相似率。
  const adjacency: Map<number, Map<number, number>> = new Map<number, Map<number, number>>();
  const best: Map<number, number> = new Map<number, number>();
  const levelOf: Map<number, DedupeLevel> = new Map<number, DedupeLevel>();
  const reasonOf: Map<number, string> = new Map<number, string>();
  for (const p of active) {
    const da: Map<number, number> = adjacency.get(p.a) ?? new Map<number, number>();
    const db: Map<number, number> = adjacency.get(p.b) ?? new Map<number, number>();
    const dissim: number = 1 - p.similarity;
    da.set(p.b, Math.min(da.get(p.b) ?? 2, dissim));
    db.set(p.a, Math.min(db.get(p.a) ?? 2, dissim));
    adjacency.set(p.a, da);
    adjacency.set(p.b, db);
    best.set(p.a, Math.min(best.get(p.a) ?? 2, dissim));
    best.set(p.b, Math.min(best.get(p.b) ?? 2, dissim));
    // 组内统一采用最强命中层级（数值最小）的说明。
    const la: DedupeLevel | undefined = levelOf.get(p.a);
    if (la === undefined || p.level < la) {
      levelOf.set(p.a, p.level);
      reasonOf.set(p.a, p.reason);
    }
    const lb: DedupeLevel | undefined = levelOf.get(p.b);
    if (lb === undefined || p.level < lb) {
      levelOf.set(p.b, p.level);
      reasonOf.set(p.b, p.reason);
    }
  }

  const buckets: Map<number, number[]> = new Map<number, number[]>();
  for (const p of active) {
    const ra: number = uf.find(p.a);
    const rb: number = uf.find(p.b);
    const ba: number[] | undefined = buckets.get(ra);
    if (ba !== undefined) {
      ba.push(p.a);
    } else {
      buckets.set(ra, [p.a]);
    }
    const bb: number[] | undefined = buckets.get(rb);
    if (bb !== undefined) {
      bb.push(p.b);
    } else {
      buckets.set(rb, [p.b]);
    }
  }

  const groups: DuplicateGroup[] = [];
  for (const raw of buckets.values()) {
    const seen: Set<number> = new Set<number>();
    const members: number[] = [];
    for (const id of raw) {
      if (!seen.has(id)) {
        seen.add(id);
        members.push(id);
      }
    }
    members.sort((x: number, y: number): number => keeperCompare(songs, x, y));
    if (members.length < 2) {
      continue;
    }
    const keeper: number = members[0];
    const items: DuplicateItem[] = [];
    for (let idx: number = 0; idx < members.length; idx++) {
      const id: number = members[idx];
      const isKeeper: boolean = idx === 0;
      const directDissim: number | undefined = isKeeper
        ? undefined
        : (adjacency.get(id)?.get(keeper));
      const dissim: number = isKeeper
        ? 0
        : (directDissim !== undefined ? directDissim : (best.get(id) ?? 1));
      items.push({
        song: songs[id],
        similarity: clamp(1 - dissim, 0, 1),
        level: isKeeper ? DedupeLevel.EXACT : (levelOf.get(id) ?? DedupeLevel.SAME_RECORDING),
        reason: isKeeper ? '推荐保留' : (reasonOf.get(id) ?? '与组内其它歌曲相似'),
        isKeeper: isKeeper,
        direct: isKeeper || directDissim !== undefined
      });
    }
    let wasted: number = 0;
    for (let i: number = 1; i < items.length; i++) {
      wasted += items[i].song.sizeBytes;
    }
    groups.push({ id: songs[keeper].id, items: items, wastedBytes: wasted });
  }
  groups.sort((a: DuplicateGroup, b: DuplicateGroup): number => b.wastedBytes - a.wastedBytes);
  return groups;
}

/** 默认配置再导出，便于调用方单点引用。 */
export function defaultSettings(): DedupeSettings {
  return defaultDedupeSettings();
}

/*
 * 纯函数自测示例（输入 → 输出，静态推演，供 Q1 写 Hypium 用例参考）：
 * 1) 两首 uri 相同 → analyze 产出 1 对 EXACT(sim=1)；buildGroups 得 1 组，items[0].isKeeper=true。
 * 2) 两首 sizeBytes=5MB、durationMs=200000、文件名相同但 uri 不同 → EXACT(sim=1)。
 * 3) AC-DUP-04：128k 与 320k 同曲（mp3，320k sampleRate 更高）→ qualityScore(320k)>128k → keeper=320k。
 * 4) AC-DUP-05：analyze 得 pairs 后，buildGroups(pairs, 0.8) 与 (pairs, 0.6) 仅过滤阈值，不二次 analyze。
 * 5) 跨来源：本地 FLAC《晴天》与 FNOS MP3《晴天》(时长差 5s) → 标题通道产出 SAME_RECORDING(sim≈0.86)。
 * 6) AC-DUP-01（BUG-20261221-104 补覆盖）：两首同名同 sizeBytes 同 bitrate/码率、uri 不同、
 *    durationMs 相同但 mimeType 缺省 → sizeSame&&durSame 命中 SAME_AUDIO(sim=0.97)，
 *    或 durSame&&mimeType 同&&bitrate 同&&标题相似度≥0.90 命中 SAME_AUDIO(sim=0.95)；
 *    buildGroups 得 1 组 DedupeLevel.SAME_AUDIO，keeper 为 qualityScore 较高者（不删源文件）。
 * 边界：n<2 返回空；时长未知走保守判定；空标题/歌手宽容放过；全角标题规范化后参与 bigram。
 */
