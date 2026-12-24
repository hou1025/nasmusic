// 职责：封面获取与沙箱缓存（LYRIC-09/12/16-A/17-A/18、SET-02）。
// FNOS 封面需带签名头 → FnosApi.coverBytes 取字节 → 写沙箱 cacheDir/covers 后交给 Image；
// 普通 http(s) 封面 → 系统 http 栈取字节 → 同样落沙箱缓存；命中缓存不发请求。
// 自动匹配失败不写"永久跳过"标记（LYRIC-16-B），下次播放可再次尝试；失败仅日志，不弹 UI。
// 封面取色（artworkColor）需平台像素解码，标注待 DevEco 验证，默认 0（跟随主题色），不伪造取色结果。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import { common } from '@kit.AbilityKit';
import { fileIo } from '@kit.CoreFileKit';
import http from '@ohos.net.http';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { Song, SourceType } from '../model/Song';
import { NasSource } from '../model/NasSource';
import { musicLibrary } from '../services/MusicLibrary';
import { FnosApi } from '../services/FnosApi';
import { playerUiStore } from '../state/PlayerUiStore';
import { fnosApiFor } from './StreamUriResolver';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'CoverFetcher';

/** 稳定缓存文件名：把 URL 里非字母数字换成下划线并截断，避免路径注入。 */
export function cacheKeyOf(uri: string): string {
  const clean: string = uri.replace(/[^A-Za-z0-9]/g, '_');
  return clean.length > 96 ? clean.substring(0, 96) : clean;
}

export class CoverFetcher {
  private context: common.Context | undefined = undefined;

  attachContext(context: common.Context): void {
    this.context = context;
  }

  private cacheDir(): string {
    const ctx: common.Context | undefined = this.context;
    if (ctx === undefined) {
      return '';
    }
    const dir: string = `${ctx.cacheDir}/covers`;
    try {
      fileIo.mkdirSync(dir, true);
    } catch (error) {
      hilog.warn(DOMAIN, TAG, 'mkdir covers failed');
    }
    return dir;
  }

  /** 返回可直接给 Image 使用的本地路径；无封面或失败返回空串。 */
  async resolve(song: Song): Promise<string> {
    const uri: string = song.artworkUri;
    if (uri.length === 0) {
      playerUiStore.intentSetArtworkColor(0);
      return '';
    }
    const dir: string = this.cacheDir();
    if (dir.length === 0) {
      return uri;
    }
    const path: string = `${dir}/${cacheKeyOf(uri)}.img`;
    try {
      if (fileIo.accessSync(path)) {
        return `file://${path}`;
      }
    } catch (error) {
      // 未命中缓存，继续拉取。
    }
    let bytes: Uint8Array = new Uint8Array(0);
    try {
      if (uri.startsWith('fnos-cover://')) {
        bytes = await this.fnosCover(song, uri);
      } else if (uri.startsWith('http://') || uri.startsWith('https://')) {
        bytes = await this.httpCover(uri);
      }
    } catch (error) {
      hilog.warn(DOMAIN, TAG, 'cover fetch failed silently: %{public}s', song.id);
    }
    if (bytes.byteLength === 0) {
      return '';
    }
    try {
      const file: fileIo.File = fileIo.openSync(path, fileIo.OpenMode.CREATE | fileIo.OpenMode.WRITE_ONLY);
      try {
        const payload: ArrayBuffer = bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.byteLength);
        fileIo.writeSync(file.fd, payload);
      } finally {
        fileIo.closeSync(file);
      }
      playerUiStore.intentSetArtworkColor(0);
      return `file://${path}`;
    } catch (error) {
      hilog.warn(DOMAIN, TAG, 'cover cache write failed');
      return '';
    }
  }

  /** 切歌钩子：重置色源状态并尝试取封面（异步，不阻塞播放）。 */
  onSongChanged(song: Song): void {
    this.resolve(song).catch((): void => {
      hilog.warn(DOMAIN, TAG, 'onSongChanged cover failed silently');
    });
  }

  private async fnosCover(song: Song, uri: string): Promise<Uint8Array> {
    const parts: string[] = uri.substring(12).split('/');
    const sourceId: string = parts.length > 0 ? parts[0] : song.sourceId;
    const coverId: string = parts.length > 1 ? parts[1] : '';
    if (coverId.length === 0) {
      return new Uint8Array(0);
    }
    const sources: NasSource[] = await musicLibrary.listSources();
    const source: NasSource | undefined = sources.find((s: NasSource): boolean => s.id === sourceId);
    if (source === undefined) {
      return new Uint8Array(0);
    }
    const api: FnosApi = await fnosApiFor(source);
    const bytes: Uint8Array | undefined = await api.coverBytes(coverId);
    return bytes === undefined ? new Uint8Array(0) : bytes;
  }

  private async httpCover(uri: string): Promise<Uint8Array> {
    const request: http.HttpRequest = http.createHttp();
    try {
      const response: http.HttpResponse = await request.request(uri, {
        method: http.RequestMethod.GET,
        expectDataType: http.HttpDataType.ARRAY_BUFFER,
        connectTimeout: 15000,
        readTimeout: 30000
      });
      if (response.responseCode !== 200) {
        return new Uint8Array(0);
      }
      const data: ArrayBuffer = response.result as ArrayBuffer;
      return data.byteLength > 0 ? new Uint8Array(data) : new Uint8Array(0);
    } finally {
      request.destroy();
    }
  }

  /** 清理封面缓存（SET-07 缓存上限的一部分），保留当前播放曲目的封面。 */
  async clearCache(currentSong: Song): Promise<number> {
    const dir: string = this.cacheDir();
    if (dir.length === 0) {
      return 0;
    }
    const keep: string = `${cacheKeyOf(currentSong.artworkUri)}.img`;
    let removed: number = 0;
    try {
      const names: string[] = fileIo.listFileSync(dir);
      for (const name of names) {
        if (name === keep) {
          continue;
        }
        try {
          fileIo.unlinkSync(`${dir}/${name}`);
          removed++;
        } catch (error) {
          // 单个文件删除失败不影响其它文件。
        }
      }
    } catch (error) {
      hilog.warn(DOMAIN, TAG, 'list cover cache failed');
    }
    return removed;
  }
}

/** 全局单例。 */
export const coverFetcher: CoverFetcher = new CoverFetcher();

/** 供 UI 判断是否需要展示来源标识（与 Song.sourceLabel 语义一致，避免重复实现）。 */
export function needsCoverHint(song: Song): boolean {
  return song.sourceType !== SourceType.LOCAL;
}
