// 职责：去重编排（DUP-01~05、DL-08 语义）——调用 core/DedupeEngine 纯算法，
// 分批/中断/进度回调 + 阈值即时重分组 + 删除只移曲库不删源文件。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import { Song } from '../model/Song';
import {
  DedupeSettings, DedupePair, DuplicateGroup, DedupeProgress,
  defaultDedupeSettings, emptyDedupeProgress, cloneDedupeProgress } from '../model/DedupeResult';
import {
  analyze, buildGroups, defaultSettings, qualityLabel, qualityScore
} from '../core/DedupeEngine';
import { rdbDatabase } from '../services/store/RdbDatabase';
import { libraryStore } from '../state/LibraryStore';

export interface DedupeSnapshot {
  progress: DedupeProgress;
  pairs: DedupePair[];
  groups: DuplicateGroup[];
  threshold: number;
}

export function emptySnapshot(): DedupeSnapshot {
  return {
    progress: emptyDedupeProgress(),
    pairs: [],
    groups: [],
    threshold: defaultDedupeSettings().threshold
  };
}

/** 生成带覆盖字段的进度快照（替代对象展开）。 */
function cloneDedupeProgressWith(p: DedupeProgress, phase: string, pairsFound: number): DedupeProgress {
  const out: DedupeProgress = cloneDedupeProgress(p);
  out.phase = phase;
  out.pairsFound = pairsFound;
  return out;
}

export class DedupeRepository {
  private snapshot: DedupeSnapshot = emptySnapshot();
  private stopped: boolean = false;

  current(): DedupeSnapshot {
    return this.snapshot;
  }

  settings(): DedupeSettings {
    return defaultSettings();
  }

  /** 分析：进度/中断经回调透传，避免一次性阻塞 UI。 */
  async run(songs: Song[], onProgress: (p: DedupeProgress) => void = (): void => {}): Promise<DedupePair[]> {
    this.stopped = false;
    const cfg: DedupeSettings = defaultSettings();
    const pairs: DedupePair[] = [];
    const progress: DedupeProgress = emptyDedupeProgress();
    progress.total = songs.length;
    const collected: DedupePair[] = analyze(
      songs,
      cfg,
      (done: number, total: number, found: number): void => {
        progress.done = done;
        progress.total = total;
        progress.pairsFound = found;
        onProgress(cloneDedupeProgress(progress));
      },
      (batch: DedupePair[]): void => {
        for (const pair of batch) {
          pairs.push(pair);
        }
      },
      (): boolean => this.stopped
    );
    this.snapshot = {
      progress: cloneDedupeProgressWith(progress, 'done', collected.length),
      pairs: collected,
      groups: buildGroups(songs, collected, cfg.threshold),
      threshold: cfg.threshold
    };
    return collected;
  }

  /** 阈值变化只重分组，不重扫（AC-DUP-05）。 */
  setThreshold(threshold: number, songs: Song[]): DuplicateGroup[] {
    const value: number = Math.max(0, Math.min(1, threshold));
    const groups: DuplicateGroup[] = buildGroups(songs, this.snapshot.pairs, value);
    const next: DedupeSnapshot = {
      progress: this.snapshot.progress,
      pairs: this.snapshot.pairs,
      groups: groups,
      threshold: value
    };
    this.snapshot = next;
    return groups;
  }

  stop(): void {
    this.stopped = true;
  }

  /** 只移曲库（DELETE FROM songs），绝不删源文件（DUP-08 / DL-08）。 */
  async removeFromLibrary(ids: string[]): Promise<number> {
    let removed: number = 0;
    for (const id of ids) {
      await rdbDatabase.deleteSongById(id);
      removed++;
    }
    const all: Song[] = await rdbDatabase.allSongs();
    libraryStore.songs = all;
    return removed;
  }

  label(song: Song): string {
    return `${qualityLabel(song)} (${qualityScore(song)})`;
  }
}

/** 全局单例。 */
export const dedupeRepository: DedupeRepository = new DedupeRepository();
