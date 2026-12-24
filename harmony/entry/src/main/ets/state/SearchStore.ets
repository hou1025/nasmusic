// 职责：三源聚合搜索状态仓（UI-05/13-A/13-B、AC-UI-05、TC-UI-13-A/B）。
// 三源：本地（LOCAL）/ 曲库（NAS 等非本地来源）/ 在线（在线音源聚合结果）。
// 编排口径：
//   1) 连续输入停顿 250ms 后才发起搜索（TC-UI-13-B）；
//   2) 30s 内同一关键词复用结果、不发新请求（TC-UI-13-A）；
//   3) 在线音源胶囊可切换音源，单源失败不影响其它源；
//   4) 搜索历史持久化在 preferences，写入 await flush。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import { common } from '@kit.AbilityKit';
import { preferences } from '@kit.ArkData';
import { Song, SourceType, isNas } from '../model/Song';
import { OnlineTrack, WebSourceKey, sourceShortName } from '../model/OnlineTrack';
import { matches } from '../core/Pinyin';
import { libraryStore } from './LibraryStore';
import { onlineSearchService } from '../services/online/OnlineSearchService';
import { onlineKeyStore } from '../services/online/OnlineKeyStore';
import { prefString, prefNumber, prefBoolean } from '../services/store/PrefsValue';

const DEBOUNCE_MS: number = 250;
const CACHE_TTL_MS: number = 30000;
const HISTORY_STORE: string = 'nasmusic_search';
const K_HISTORY: string = 'search_history';
const MAX_HISTORY: number = 20;

@ObservedV2
export class SearchStore {
  @Trace keyword: string = '';
  @Trace localResults: Song[] = [];
  @Trace libraryResults: Song[] = [];
  @Trace onlineResults: OnlineTrack[] = [];
  @Trace history: string[] = [];
  @Trace loading: boolean = false;
  @Trace activeSource: string = 'ALL';
  @Trace message: string = '';

  private debounceTimer: number = -1;
  private lastKeyword: string = '';
  private lastSearchAt: number = 0;
  private context: common.Context | undefined = undefined;

  attachContext(context: common.Context): void {
    this.context = context;
    onlineKeyStore.attachContext(context);
    onlineKeyStore.setServiceUrlChangedListener((): void => {
      // 服务地址变更后触发重搜（SET-11）。
      this.lastSearchAt = 0;
      if (this.keyword.length > 0) {
        this.search(this.keyword);
      }
    });
  }

  async loadHistory(): Promise<void> {
    if (this.context === undefined) {
      return;
    }
    try {
      const store: preferences.Preferences = await preferences.getPreferences(this.context, HISTORY_STORE);
      const text: string = await prefString(store, K_HISTORY, '[]');
      this.history = parseHistory(text);
    } catch (error) {
      this.history = [];
    }
  }

  /** 输入变化：只重置 250ms 防抖，不在每个字符上发请求。 */
  onInput(keyword: string): void {
    this.keyword = keyword;
    if (this.debounceTimer >= 0) {
      clearTimeout(this.debounceTimer);
    }
    this.debounceTimer = setTimeout((): void => {
      this.debounceTimer = -1;
      this.search(keyword);
    }, DEBOUNCE_MS);
  }

  /** 立即搜索（回车/点击历史触发），带 30s 复用守卫。 */
  search(keyword: string): void {
    const clean: string = keyword.trim();
    if (clean.length === 0) {
      this.clearResults();
      return;
    }
    const now: number = Date.now();
    if (clean === this.lastKeyword && now - this.lastSearchAt < CACHE_TTL_MS) {
      return; // 30s 内复用，不发新请求。
    }
    this.lastKeyword = clean;
    this.lastSearchAt = now;
    this.loading = true;
    this.execute(clean).catch((): void => {
      this.loading = false;
      this.message = '搜索失败，请稍后重试';
    });
  }

  private async execute(keyword: string): Promise<void> {
    const all: Song[] = libraryStore.visibleSongs();
    const local: Song[] = [];
    const nas: Song[] = [];
    for (const song of all) {
      if (!matches(`${song.title} ${song.artist} ${song.album}`, keyword)) {
        continue;
      }
      if (song.sourceType === SourceType.LOCAL) {
        local.push(song);
      } else if (isNas(song)) {
        nas.push(song);
      }
    }
    this.localResults = local;
    this.libraryResults = nas;
    let online: OnlineTrack[] = [];
    try {
      online = await onlineSearchService.searchFlat(keyword);
    } catch (error) {
      online = []; // 单源失败不影响本地/曲库结果。
    }
    this.onlineResults = this.filterBySource(online);
    await this.pushHistory(keyword);
    this.loading = false;
  }

  /** 在线音源胶囊切换：只过滤已聚合结果，不重新发请求。 */
  setActiveSource(source: string): void {
    this.activeSource = source;
    this.onlineResults = this.filterBySource(this.onlineResults.concat([]));
  }

  /** 胶囊可选项：已启用在线音源 + 全部。 */
  async sourceCapsules(): Promise<string[]> {
    const keys: WebSourceKey[] = await onlineKeyStore.enabledKeys();
    const out: string[] = ['ALL'];
    for (const key of keys) {
      out.push(sourceShortName(key));
    }
    return out;
  }

  private filterBySource(tracks: OnlineTrack[]): OnlineTrack[] {
    if (this.activeSource === 'ALL') {
      return tracks;
    }
    return tracks.filter((track: OnlineTrack): boolean => sourceShortName(track.source) === this.activeSource);
  }

  private async pushHistory(keyword: string): Promise<void> {
    const next: string[] = [keyword];
    for (const item of this.history) {
      if (item !== keyword && next.length < MAX_HISTORY) {
        next.push(item);
      }
    }
    this.history = next;
    if (this.context === undefined) {
      return;
    }
    try {
      const store: preferences.Preferences = await preferences.getPreferences(this.context, HISTORY_STORE);
      await store.put(K_HISTORY, JSON.stringify(next));
      await store.flush();
    } catch (error) {
      // 历史写失败不影响搜索结果。
    }
  }

  clearResults(): void {
    this.localResults = [];
    this.libraryResults = [];
    this.onlineResults = [];
    this.message = '';
    this.lastKeyword = '';
    this.lastSearchAt = 0;
  }

  /** 退出搜索页时取消未触发的防抖任务。 */
  dispose(): void {
    if (this.debounceTimer >= 0) {
      clearTimeout(this.debounceTimer);
      this.debounceTimer = -1;
    }
  }
}

function parseHistory(text: string): string[] {
  try {
    const raw: string[] = JSON.parse(text) as string[];
    return raw.slice(0, MAX_HISTORY);
  } catch (error) {
    return [];
  }
}

/** 全局单例。 */
export const searchStore: SearchStore = new SearchStore();
