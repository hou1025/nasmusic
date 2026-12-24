// 职责：最近播放（播放记录）领域模型（FAV-04）。
// 对齐 architecture §2.4 play_history 表；Android 端播放历史由 PlaybackController 写历史、
// UI 层读最近播放列表，未建独立 Entity，鸿蒙端按契约落 RDB.play_history 表。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

/** 一条播放记录：songId 关联曲库，playedAt 为最近一次播放时间戳（毫秒）。 */
export interface PlayHistory {
  id: string;
  songId: string;
  playedAt: number;
  /** 播放到的位置快照（毫秒），用于“继续播放”展示；无则 0。 */
  positionMs: number;
}

export function emptyPlayHistory(): PlayHistory {
  return { id: '', songId: '', playedAt: 0, positionMs: 0 };
}

/** 新建/刷新一条播放记录。id 由持久化层分配，createdAt 语义由 playedAt 承担。 */
export function newPlayHistory(songId: string, playedAt: number, positionMs: number): PlayHistory {
  return { id: '', songId: songId, playedAt: playedAt, positionMs: positionMs };
}
