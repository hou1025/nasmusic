// 职责：去重结果领域模型（DUP-01~DUP-05）。
// 逐字段移植 Android 端 core/DedupeEngine.kt 的数据类：
// DedupeLevel / DedupeSettings / DedupePair / DuplicateItem / DuplicateGroup / DedupeProgress。
// 引擎（core/DedupeEngine.ets）引用本文件模型，UI 去重页（后续批次）消费。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import { Song } from './Song';

/** 命中层级，从严格到宽松。数值越小越严格（替代 Kotlin enum.ordinal 语义）。 */
export enum DedupeLevel {
  EXACT = 0,
  SAME_AUDIO = 1,
  SAME_RECORDING = 2
}

/** 层级的中文说明，与 Android label 一致。 */
export function dedupeLevelLabel(level: DedupeLevel): string {
  switch (level) {
    case DedupeLevel.EXACT:
      return '完全相同的文件';
    case DedupeLevel.SAME_AUDIO:
      return '同一音频流';
    case DedupeLevel.SAME_RECORDING:
      return '同一录音';
    default:
      return '未知';
  }
}

/** 可调参数。threshold 即时生效（只重新分组），其余影响分析。 */
export interface DedupeSettings {
  /** 相似率下限：低于它不显示。默认 0.56。 */
  threshold: number;
  /** 配对存储下限：存得更宽，调 threshold 时无需重新分析。默认 0.35。 */
  ceiling: number;
  /** 时长容差（比例），默认 0.06。 */
  durationTolerance: number;
  /** 时长容差（毫秒下限），默认 6000。 */
  durationFloorMs: number;
}

export function defaultDedupeSettings(): DedupeSettings {
  return { threshold: 0.56, ceiling: 0.35, durationTolerance: 0.06, durationFloorMs: 6000 };
}

/** 一条待确认的重复关系；a/b 是 songs 列表下标。 */
export interface DedupePair {
  a: number;
  b: number;
  similarity: number;
  level: DedupeLevel;
  reason: string;
}

/** 组内的一首歌。 */
export interface DuplicateItem {
  song: Song;
  /** 0~1，相对保留项（或组内最相近成员）的相似率。 */
  similarity: number;
  level: DedupeLevel;
  reason: string;
  isKeeper: boolean;
  /** 与保留项是否有直接配对（false = 通过组内其它歌串起来的）。 */
  direct: boolean;
}

/** 一个重复分组，items[0] 恒为推荐保留项。 */
export interface DuplicateGroup {
  id: string;
  items: DuplicateItem[];
  /** 清理掉非保留项可释放的字节数。 */
  wastedBytes: number;
}

/** 分析进度快照。 */
export interface DedupeProgress {
  running: boolean;
  /** idle / analyzing / matching / done / cancelled / error */
  phase: string;
  done: number;
  total: number;
  message: string;
  pairsFound: number;
}

export function emptyDedupeProgress(): DedupeProgress {
  return { running: false, phase: 'idle', done: 0, total: 0, message: '', pairsFound: 0 };
}

/** 显式字段拷贝：替代 ArkTS 不支持的对象展开。 */
export function cloneDedupeProgress(p: DedupeProgress): DedupeProgress {
  return {
    running: p.running, phase: p.phase, done: p.done, total: p.total,
    message: p.message, pairsFound: p.pairsFound
  };
}
