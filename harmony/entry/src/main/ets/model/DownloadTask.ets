// 职责：下载任务领域模型（DL-01~DL-04）。
// 对齐 architecture §2.4 downloads 表；承载进度回调（DL-04）与状态机。
// 下载执行体（DownloadRepository）在后续批次实现，本文件只定义数据与状态判定。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

/** 下载任务状态机。 */
export enum DownloadStatus {
  PENDING = 'PENDING',
  RUNNING = 'RUNNING',
  PAUSED = 'PAUSED',
  COMPLETED = 'COMPLETED',
  FAILED = 'FAILED',
  CANCELED = 'CANCELED'
}

/** 下载任务：songId 关联曲库，totalBytes<=0 表示未知总长。 */
export interface DownloadTask {
  id: string;
  songId: string;
  title: string;
  /** 目标沙箱文件路径（已由 PathSanitizer 清洗）。 */
  targetPath: string;
  status: DownloadStatus;
  totalBytes: number;
  downloadedBytes: number;
  /** 0~100 的整数百分比；由 progressOf() 计算，无需手工维护。 */
  progress: number;
  /** 错误码（E-DL-*），成功时为空串。 */
  errorCode: string;
  createdAt: number;
  updatedAt: number;
}

export function emptyDownloadTask(): DownloadTask {
  return {
    id: '', songId: '', title: '', targetPath: '', status: DownloadStatus.PENDING,
    totalBytes: 0, downloadedBytes: 0, progress: 0, errorCode: '', createdAt: 0, updatedAt: 0
  };
}

/** 新建下载任务：初始化为 PENDING，进度 0。 */
export function newDownloadTask(id: string, songId: string, title: string, targetPath: string): DownloadTask {
  const now: number = Date.now();
  const task: DownloadTask = emptyDownloadTask();
  task.id = id;
  task.songId = songId;
  task.title = title;
  task.targetPath = targetPath;
  task.status = DownloadStatus.PENDING;
  task.createdAt = now;
  task.updatedAt = now;
  return task;
}

/** 计算 0~100 进度：总长未知时返回 0，避免除零与误导性百分比。 */
export function progressOf(downloadedBytes: number, totalBytes: number): number {
  if (totalBytes <= 0 || downloadedBytes <= 0) {
    return 0;
  }
  const value: number = Math.floor(downloadedBytes * 100 / totalBytes);
  return value < 0 ? 0 : (value > 100 ? 100 : value);
}

/** 是否为终态（不可再推进的状态）。 */
export function isTerminal(task: DownloadTask): boolean {
  return task.status === DownloadStatus.COMPLETED ||
    task.status === DownloadStatus.FAILED ||
    task.status === DownloadStatus.CANCELED;
}

/** 显式字段拷贝：替代 ArkTS 不支持的对象展开。 */
export function cloneDownloadTask(t: DownloadTask): DownloadTask {
  return {
    id: t.id, songId: t.songId, title: t.title, targetPath: t.targetPath,
    status: t.status, totalBytes: t.totalBytes, downloadedBytes: t.downloadedBytes,
    progress: t.progress, errorCode: t.errorCode, createdAt: t.createdAt,
    updatedAt: t.updatedAt
  };
}
