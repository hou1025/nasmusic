// 职责：歌词编排（LYRIC-01/02/09/13/16-B/17-B、SET-06，TC-LYRIC-01 叠加语义）。
// 顺序：本地 .lrc（含 [offset:]）→ 歌词 token（RDB 缓存）→ 在线音源歌词 → 纯文本近似时间轴。
// 关键口径：
//   1) 文件自带 offset（LrcParser.parse 的 offsetMs）与用户手动 offset（设置 lyricsOffsetMs）
//      在 PlayerUiStore.intentUpdatePosition 叠加，不在解析器里二次叠加；
//   2) 自动匹配失败不写"永久跳过"标记，下次播放可再次尝试（TC-LYRIC-16-B）；
//   3) 网络曲目不发 Range 读内嵌标签（TC-LYRIC-17-B），本类只读完整文本/缓存；
//   4) 全程失败静默（仅日志），不弹 UI、不影响播放（E-PLAY-005/006 静默契约）。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import { fileIo } from '@kit.CoreFileKit';
import util from '@ohos.util';
import http from '@ohos.net.http';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { Song, SourceType, isNas } from '../model/Song';
import { Lyrics, parse, fromPlain } from '../core/LrcParser';
import { playerUiStore } from '../state/PlayerUiStore';
import { appSettingsStore } from '../state/SettingsStore';
import { rdbDatabase } from '../services/store/RdbDatabase';
import { playbackStore } from '../state/PlaybackStore';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'LyricsRepository';

/** 网络曲目判定：ONLINE 与 NAS 均视为网络曲目，不对其发 Range 做内嵌标签读取。 */
export function isNetworkSong(song: Song): boolean {
  return song.sourceType === SourceType.ONLINE || isNas(song);
}

/** 读沙箱文本；不存在/失败返回空串（静默）。 */
export function readLocalText(path: string): string {
  if (path.length === 0) {
    return '';
  }
  try {
    const file: fileIo.File = fileIo.openSync(path, fileIo.OpenMode.READ_ONLY);
    try {
      const stat: fileIo.Stat = fileIo.statSync(path);
      const buf: ArrayBuffer = new ArrayBuffer(stat.size);
      fileIo.readSync(file.fd, buf);
      const decoder: util.TextDecoder = new util.TextDecoder();
      return decoder.decodeToString(new Uint8Array(buf));
    } finally {
      fileIo.closeSync(file);
    }
  } catch (error) {
    hilog.warn(DOMAIN, TAG, 'readLocalText failed: %{public}s', path);
    return '';
  }
}

/** 在线歌词：先查 RDB token 缓存，命中则 GET 全文（不带 Range）。 */
async function loadByToken(song: Song): Promise<string> {
  try {
    const token: string = await rdbDatabase.lyricTokenBySongId(song.id);
    if (token.length === 0 || !token.startsWith('http')) {
      return '';
    }
    const request: http.HttpRequest = http.createHttp();
    try {
      const response: http.HttpResponse = await request.request(token, {
        method: http.RequestMethod.GET,
        expectDataType: http.HttpDataType.STRING,
        connectTimeout: 15000,
        readTimeout: 30000
      });
      if (response.responseCode !== 200) {
        return '';
      }
      return typeof response.result === 'string' ? response.result : '';
    } finally {
      request.destroy();
    }
  } catch (error) {
    return '';
  }
}

/** 网络曲目在线歌词匹配延后 600ms，给音频首块让路（AC-LYRIC-16 / TC-LYRIC-16-A）。 */
export const ONLINE_LYRICS_DELAY_MS: number = 600;

export class LyricsRepository {
  /** 切歌取消令牌：每次切歌自增，旧任务的延后定时器与结果回写均失效。 */
  private generation: number = 0;
  private delayTimer: number = -1;

  /**
   * 切歌钩子（PlaybackObserver.onSongChanged 调用）：
   * 1) 取消上一首的附加信息任务（generation 自增 + clearTimeout）；
   * 2) 本地歌词/封面即时加载，不受延后影响；
   * 3) 网络曲目（ONLINE / NAS）的"在线歌词匹配"延后 600ms，给音频首块让路；
   * 4) 失败不写永久跳过标记，下次播放该曲可重试（TC-LYRIC-16-B）。
   */
  onSongChanged(song: Song): void {
    this.generation++;
    this.cancelPending();
    const token: number = this.generation;
    playerUiStore.intentOnSongChanged(song.id);
    playerUiStore.intentSetLyricOffset(appSettingsStore.settings.lyricsOffsetMs);
    // 本地文本即时加载（allowOnline=false 不发网络请求）。
    this.load(song, false).catch((): void => {
      hilog.warn(DOMAIN, TAG, 'local lyrics load failed silently: %{public}s', song.id);
    });
    if (!isNetworkSong(song)) {
      return;
    }
    this.delayTimer = setTimeout((): void => {
      this.delayTimer = -1;
      if (token !== this.generation) {
        return; // 已切歌，取消上一首附加任务。
      }
      this.load(song, true).catch((): void => {
        hilog.warn(DOMAIN, TAG, 'online lyrics match failed silently, retry allowed: %{public}s', song.id);
      });
    }, ONLINE_LYRICS_DELAY_MS);
  }

  private cancelPending(): void {
    if (this.delayTimer >= 0) {
      clearTimeout(this.delayTimer);
      this.delayTimer = -1;
    }
  }

  /** 停止编排（退出/播放页销毁时调用），不写任何"已尝试"标记。 */
  dispose(): void {
    this.generation++;
    this.cancelPending();
  }

  /**
   * 加载并写入 PlayerUiStore；allowOnline=false 时只读本地文本，不发 Range/HTTP。
   * 返回 Lyrics 供 Hypium 用例直接断言；失败返回 null 且不落持久标记 → 下次可重试。
   */
  async load(song: Song, allowOnline: boolean = true): Promise<Lyrics | null> {
    const token: number = this.generation;
    let text: string = readLocalText(song.lyricsUri);
    if (text.length === 0 && allowOnline) {
      text = await loadByToken(song);
    }
    if (token !== this.generation) {
      return null; // 切歌后旧任务不得回写 UI。
    }
    if (text.length === 0) {
      playerUiStore.intentSetLyrics(null);
      return null;
    }
    const parsed: Lyrics | undefined = parse(text);
    const lyrics: Lyrics = parsed === undefined
      ? fromPlain(text, song.durationMs > 0 ? song.durationMs : playbackStore.durationMs)
      : parsed;
    playerUiStore.intentSetLyrics(lyrics);
    playerUiStore.intentUpdatePosition(playbackStore.positionMs);
    return lyrics;
  }

  /** 手动调节 offset（SET-06），实时影响高亮计算。 */
  setOffset(offsetMs: number): void {
    playerUiStore.intentSetLyricOffset(offsetMs);
    appSettingsStore.intentSetNumber('lyrics_offset_ms', offsetMs).catch((): void => {});
  }

  /** 缓存歌词 token（LYRIC-13），成功才写，失败不落标记。 */
  async cacheToken(song: Song, token: string, source: string): Promise<void> {
    if (token.length === 0) {
      return;
    }
    await rdbDatabase.putLyricToken(song.id, song.title, song.artist, token, source);
  }
}

/** 全局单例。 */
export const lyricsRepository: LyricsRepository = new LyricsRepository();
