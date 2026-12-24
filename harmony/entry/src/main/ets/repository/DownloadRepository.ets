// 职责：下载编排（DL-01/02/03/04/05/07/08、SET-07）——Range 续传、路径清洗、任务状态落库。
// 红线：只写应用沙箱（filesDir/<relativePath>），不使用公共目录写权限；删除歌曲只移库不删源文件（DUP-08）。
// 状态机：PENDING → RUNNING → COMPLETED / FAILED / CANCELED；中断保留分片供续传（E-DL-002）。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查；媒体库登记 DL-07 列为真机待验项）。

import { common } from '@kit.AbilityKit';
import { fileIo } from '@kit.CoreFileKit';
import http from '@ohos.net.http';
import util from '@ohos.util';
import { BusinessError } from '@kit.BasicServicesKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { Song, SourceType, emptySong } from '../model/Song';
import { DownloadTask, DownloadStatus, newDownloadTask, progressOf , cloneDownloadTask } from '../model/DownloadTask';
import { sanitizeFileName, sanitizeFolder, relativePath, DEFAULT_DOWNLOAD_FOLDER } from '../core/PathSanitizer';
import { rdbDatabase } from '../services/store/RdbDatabase';
import { ErrorCodes, messageFor } from '../services/ErrorMapper';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'DownloadRepository';

/** 下载目标路径：清洗目录 + 清洗文件名，绝不出现 .. 或非法字符（DL-05/08）。 */
export function targetPathOf(context: common.Context, folder: string, song: Song): string {
  const cleanFolder: string = relativePath(sanitizeFolder(folder));
  const cleanName: string = sanitizeFileName(`${song.title} - ${song.artist}`);
  const ext: string = extOf(song);
  const dir: string = `${context.filesDir}/${cleanFolder}`;
  try {
    fileIo.mkdirSync(dir, true);
  } catch (error) {
    hilog.warn(DOMAIN, TAG, 'mkdir download dir failed');
  }
  return `${dir}/${cleanName}.${ext}`;
}

function extOf(song: Song): string {
  const dot: number = song.uri.lastIndexOf('.');
  const raw: string = dot >= 0 ? song.uri.substring(dot + 1).split('?')[0] : '';
  return raw.length > 0 ? sanitizeFileName(raw) : 'mp3';
}

export class DownloadRepository {
  private context: common.Context | undefined = undefined;

  attachContext(context: common.Context): void {
    this.context = context;
  }

  async all(): Promise<DownloadTask[]> {
    return await rdbDatabase.allDownloads();
  }

  /** 创建任务并持久化；同 songId 复用未完成/已完成任务，避免重复文件。 */
  async enqueue(song: Song, folder: string = DEFAULT_DOWNLOAD_FOLDER): Promise<DownloadTask> {
    const ctx: common.Context | undefined = this.context;
    if (ctx === undefined) {
      throw new Error(messageFor(ErrorCodes.DL_NO_PERMISSION));
    }
    const existing: DownloadTask | undefined = (await this.all())
      .find((t: DownloadTask): boolean => t.songId === song.id);
    if (existing !== undefined) {
      return existing;
    }
    const path: string = targetPathOf(ctx, folder, song);
    const task: DownloadTask = newDownloadTask(util.generateRandomUUID(), song.id, song.title, path);
    await rdbDatabase.putDownload(task);
    return task;
  }

  /**
   * 执行下载：已有分片则带 Range 续传；上游必须 200（全量）或 206（起始一致）。
   * 完成后写入本地歌曲记录（仅入曲库，源文件保留），供本地列表展示。
   */
  async run(task: DownloadTask, song: Song, headers: Record<string, string> = {}): Promise<DownloadTask> {
    let current: DownloadTask = cloneDownloadTask(task);
    current.status = DownloadStatus.RUNNING;
    current.updatedAt = Date.now();
    await rdbDatabase.putDownload(current);
    let offset: number = 0;
    try {
      if (fileIo.accessSync(current.targetPath)) {
        offset = fileIo.statSync(current.targetPath).size;
      }
    } catch (error) {
      offset = 0;
    }
    const request: http.HttpRequest = http.createHttp();
    try {
      const options: http.HttpRequestOptions = {
        method: http.RequestMethod.GET,
        header: headers,
        expectDataType: http.HttpDataType.ARRAY_BUFFER,
        connectTimeout: 15000,
        readTimeout: 60000
      };
      if (offset > 0) {
        (options.header as Record<string, string>)['Range'] = `bytes=${offset}-`;
      }
      const response: http.HttpResponse = await request.request(song.uri, options);
      const code: number = response.responseCode;
      if (code !== 200 && code !== 206) {
        throw new Error(messageFor(ErrorCodes.DL_FAILED));
      }
      if (code === 206 && offset > 0) {
        const range: string = response.header['Content-Range'] ?? '';
        const start: number = Number.parseInt(range.replace(/^bytes\s+/, '').split('-')[0], 10);
        if (!Number.isNaN(start) && start !== offset) {
          throw new Error(messageFor(ErrorCodes.DL_INCOMPLETE));
        }
      }
      const data: ArrayBuffer = response.result as ArrayBuffer;
      const bytes: Uint8Array = data.byteLength > 0 ? new Uint8Array(data) : new Uint8Array(0);
      const append: boolean = code === 206 && offset > 0;
      const file: fileIo.File = fileIo.openSync(current.targetPath,
        append ? fileIo.OpenMode.WRITE_ONLY : (fileIo.OpenMode.CREATE | fileIo.OpenMode.TRUNC | fileIo.OpenMode.WRITE_ONLY));
      try {
        if (append) {
          // WhenceType.SEEK_SET 在各 SDK 小版本命名不一，直接传 0（标准 whence 值）。
          fileIo.lseekSync(file.fd, offset, 0);
        }
        const payload: ArrayBuffer = bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.byteLength);
        fileIo.writeSync(file.fd, payload);
      } finally {
        fileIo.closeSync(file);
      }
      const size: number = fileIo.statSync(current.targetPath).size;
      const totalHeader: string = response.header['Content-Length'] ?? '0';
      const total: number = code === 206 && offset > 0
        ? size : (Number.parseInt(totalHeader, 10) || size);
      current.downloadedBytes = size;
      current.totalBytes = total > 0 ? total : size;
      current.progress = progressOf(size, total);
      if (total > 0 && size < total) {
        current.status = DownloadStatus.PAUSED;
        current.errorCode = ErrorCodes.DL_INCOMPLETE;
      } else {
        current.status = DownloadStatus.COMPLETED;
        current.progress = 100;
        current.errorCode = '';
        await this.registerLocalSong(song, current.targetPath);
      }
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      current.status = DownloadStatus.FAILED;
      current.errorCode = e.message.includes('不完整') ? ErrorCodes.DL_INCOMPLETE : ErrorCodes.DL_FAILED;
      hilog.error(DOMAIN, TAG, 'download failed: %{public}s', e.message);
    } finally {
      request.destroy();
      current.updatedAt = Date.now();
      await rdbDatabase.putDownload(current);
    }
    return current;
  }

  /** 完成后登记入本地曲库（DL-07 媒体库登记在真机待验；此处为曲库内登记）。 */
  private async registerLocalSong(source: Song, path: string): Promise<void> {
    const song: Song = emptySong();
    song.id = `dl:${source.id}`;
    song.title = source.title;
    song.artist = source.artist;
    song.album = source.album;
    song.uri = `file://${path}`;
    song.sourceType = SourceType.LOCAL;
    song.durationMs = source.durationMs;
    song.artworkUri = source.artworkUri;
    song.lyricsUri = source.lyricsUri;
    song.sizeBytes = source.sizeBytes;
    song.mimeType = source.mimeType;
    song.addedAt = Date.now();
    await rdbDatabase.putSong(song);
  }

  async cancel(id: string): Promise<void> {
    const tasks: DownloadTask[] = await this.all();
    const task: DownloadTask | undefined = tasks.find((t: DownloadTask): boolean => t.id === id);
    if (task === undefined) {
      return;
    }
    const next: DownloadTask = cloneDownloadTask(task);
    next.status = DownloadStatus.CANCELED;
    next.updatedAt = Date.now();
    await rdbDatabase.putDownload(next);
  }

  /** 受限曲目拒绝下载（DL-05 合规边界）。 */
  static rejectRestricted(): string {
    return messageFor(ErrorCodes.DL_RESTRICTED);
  }
}

/** 全局单例。 */
export const downloadRepository: DownloadRepository = new DownloadRepository();
