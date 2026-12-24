// 职责：曲库与音源状态仓（V2）——扫描进度、来源筛选、连通翻转编排入口（SRC-12/21/22）。
// MVVM 单向数据流：UI 只读 @Trace 状态、只调 intent；扫描/连通编排的具体实现后续批次落地。
// V2 装饰器：@ObservedV2 类 + @Trace 字段。本批只建结构与基本读写。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import { Song, SourceType, cloneSong } from '../model/Song';
import { NasSource } from '../model/NasSource';
import { musicLibrary } from '../services/MusicLibrary';
import { rdbDatabase } from '../services/store/RdbDatabase';
import { LibraryFilterState, defaultLibraryFilter, filterAllowed } from '../core/LibraryFilter';

/** 扫描进度快照（UI 绑定的状态）。 */
export interface ScanProgress {
  running: boolean;
  sourceId: string;
  scanned: number;
  found: number;
  current: string;
  message: string;
  errorCode: string;
}

export function emptyScanProgress(): ScanProgress {
  return { running: false, sourceId: '', scanned: 0, found: 0, current: '', message: '', errorCode: '' };
}

/** 音源连通状态：unknown/online/offline。 */
export enum Connectivity {
  UNKNOWN = 'UNKNOWN',
  ONLINE = 'ONLINE',
  OFFLINE = 'OFFLINE'
}

@ObservedV2
export class LibraryStore {
  @Trace songs: Song[] = [];
  @Trace sources: NasSource[] = [];
  @Trace filter: LibraryFilterState = defaultLibraryFilter();
  @Trace scan: ScanProgress = emptyScanProgress();
  /** 音源连通状态：sourceId → 状态。 */
  @Trace connectivity: Map<string, Connectivity> = new Map<string, Connectivity>();
  /** 当前来源筛选（'ALL' 或某个 SourceType 字符串）。 */
  @Trace sourceFilter: string = 'ALL';
  /** 是否已建立首次连通基线（SRC-21b：首次探测失败不删库）。 */
  @Trace baselineReady: boolean = false;
  @Trace loading: boolean = false;

  /** 冷启动加载：音源配置 + 曲库（RDB 优先，回退本地扫描），应用过滤规则。 */
  async intentLoad(): Promise<void> {
    this.loading = true;
    try {
      this.sources = await musicLibrary.listSources();
      let all: Song[] = [];
      try {
        all = await rdbDatabase.allSongs();
      } catch (error) {
        all = [];
      }
      if (all.length === 0) {
        all = await musicLibrary.scanLocalSongs();
      }
      this.songs = filterAllowed(all, this.filter);
    } finally {
      this.loading = false;
    }
  }

  /** 更新过滤规则并即时重筛（SRC-09/10）。 */
  intentSetFilter(filter: LibraryFilterState): void {
    this.filter = filter;
    this.songs = filterAllowed(this.songs, filter);
  }

  /** 来源筛选切换。 */
  intentSetSourceFilter(type: string): void {
    this.sourceFilter = type;
  }

  /** 按当前筛选返回可见曲目（UI 列表的数据源）。 */
  visibleSongs(): Song[] {
    if (this.sourceFilter === 'ALL') {
      return this.songs;
    }
    return this.songs.filter((s: Song): boolean => s.sourceType === this.sourceFilter);
  }

  /** 收藏切换：持久化后整体替换引用触发观察（FAV-03）。 */
  async intentToggleFavorite(songId: string): Promise<void> {
    await rdbDatabase.toggleFavorite(songId);
    const next: Song[] = this.songs.map((s: Song): Song => {
      if (s.id === songId) {
        const copy: Song = cloneSong(s);
        copy.isFavorite = !s.isFavorite;
        return copy;
      }
      return s;
    });
    this.songs = next;
  }

  /**
   * 连通翻转编排入口（SRC-21）：首次只建基线不删库；状态变化才触发清库/重扫。
   * 本批仅维护 @Trace 状态与基线标志，清库/重扫的实际 IO 在后续批次接入 ConnectivityMonitor。
   */
  intentApplyConnectivity(sourceId: string, online: boolean): void {
    const nextState: Connectivity = online ? Connectivity.ONLINE : Connectivity.OFFLINE;
    const prev: Connectivity | undefined = this.connectivity.get(sourceId);
    const next: Map<string, Connectivity> = new Map<string, Connectivity>(this.connectivity);
    next.set(sourceId, nextState);
    this.connectivity = next;

    if (prev === undefined) {
      // 首次探测：只建立基线，不删库（防冷启动误删）。
      if (!this.baselineReady) {
        this.baselineReady = true;
      }
      return;
    }
    if (prev === nextState) {
      return; // 状态未变，不写库不扫描。
    }
    // 状态翻转的具体清库/重扫/队列清理在后续批次实现（需 ConnectivityMonitor 与 PlaybackStore 联动）。
  }

  /** 扫描进度更新（SRC-12）。 */
  intentUpdateScan(progress: ScanProgress): void {
    this.scan = progress;
  }

  /** 扫描取消（SRC-12）：标记停止，不写回部分结果。 */
  intentCancelScan(): void {
    const next: ScanProgress = emptyScanProgress();
    next.sourceId = this.scan.sourceId;
    next.scanned = this.scan.scanned;
    next.found = this.scan.found;
    next.current = this.scan.current;
    next.errorCode = this.scan.errorCode;
    next.running = false;
    next.message = '已取消扫描（不写回部分结果）';
    this.scan = next;
  }

  /** 按来源类型统计曲目数（供 UI 角标）。 */
  countByType(type: SourceType): number {
    return this.songs.filter((s: Song): boolean => s.sourceType === type).length;
  }
}

/** 全局单例。 */
export const libraryStore: LibraryStore = new LibraryStore();
