// 职责：在线点播解析 + 换源候选编排（UI-10/11、PLAY-20-B/20b-B、TC-PLAY-20-B/20b-B）。
// 关键口径：
//   1) 换源候选排除 Live/现场/翻唱/伴奏/纯音乐/Remix 等，避免误切到不同录音（PLAY-20-B）；
//   2) 解析/缓存失败全程静默、仅日志，不弹 UI、不写 errorMessage（E-PLAY-005/006 静默契约）；
//   3) 受限曲目（restricted）不尝试绕过付费墙，仅弱化展示。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import { hilog } from '@kit.PerformanceAnalysisKit';
import { Song, SourceType, emptySong } from '../model/Song';
import {
  OnlineTrack, AudioTarget, artistText, maxQuality, onlineSongId, emptyAudioTarget
} from '../model/OnlineTrack';
import { onlineSearchService, OnlineTargetResult } from '../services/online/OnlineSearchService';
import { playbackStore } from '../state/PlaybackStore';
import { lyricsRepository } from './LyricsRepository';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'OnlinePlaybackResolver';

/** 换源噪音词：命中即不作为换源候选（与去重噪音词区分语义，PLAY-20-B）。 */
const FALLBACK_NOISE: string[] = [
  'live', '现场', '翻唱', '伴奏', '纯音乐', 'remix', 'dj', '串烧', 'cover', 'instrumental', 'karaoke'
];

export function isFallbackCandidate(track: OnlineTrack): boolean {
  if (track.restricted) {
    return false;
  }
  const text: string = `${track.title} ${track.album}`.toLowerCase();
  for (const noise of FALLBACK_NOISE) {
    if (text.includes(noise)) {
      return false;
    }
  }
  return true;
}

/** 按候选顺序挑第一个合规且非受限的曲目（换源编排入口）。 */
export function pickFallback(tracks: OnlineTrack[]): OnlineTrack | undefined {
  return tracks.find((track: OnlineTrack): boolean => isFallbackCandidate(track));
}

/** OnlineTrack → Song（解析真实直链后；无直链返回空 uri，由调用方静默处理）。 */
export function trackToSong(track: OnlineTrack, url: string, ext: string): Song {
  const song: Song = emptySong();
  song.id = onlineSongId(track);
  song.title = track.title;
  song.artist = artistText(track);
  song.album = track.album;
  song.uri = url;
  song.sourceType = SourceType.ONLINE;
  song.durationMs = track.durationSec * 1000;
  song.artworkUri = track.coverUrl;
  song.mimeType = ext.length > 0 ? `audio/${ext}` : '';
  song.bitrate = 0;
  song.addedAt = Date.now();
  return song;
}

export class OnlinePlaybackResolver {
  /** 点播：解析直链 → 入队起播；失败静默（仅日志），不写 errorMessage。 */
  async play(track: OnlineTrack): Promise<boolean> {
    if (track.restricted) {
      hilog.info(DOMAIN, TAG, 'restricted track skipped silently: %{public}s', track.uid);
      return false;
    }
    try {
      const result: OnlineTargetResult = await onlineSearchService.resolveUrl(track);
      if (result.url.length === 0) {
        hilog.info(DOMAIN, TAG, 'no public audio url, silent: %{public}s', track.uid);
        return false;
      }
      const song: Song = trackToSong(track, result.url, result.ext);
      const target: AudioTarget = result.target ?? emptyAudioTarget();
      if (target.sizeBytes > 0) {
        song.sizeBytes = target.sizeBytes;
      }
      playbackStore.intentSetQueue([song], 0, 0);
      // 歌词 token 缓存（LYRIC-13），失败静默。
      const token: string = track.extra.lyricUrl;
      if (token.length > 0) {
        lyricsRepository.cacheToken(song, token, result.provider).catch((): void => {});
      }
      return true;
    } catch (error) {
      const e: Error = error as Error;
      hilog.warn(DOMAIN, TAG, 'resolve failed silently: %{public}s', e.message);
      return false;
    }
  }

  /** 下一首播放在线结果。 */
  async playNext(track: OnlineTrack): Promise<boolean> {
    try {
      const result: OnlineTargetResult = await onlineSearchService.resolveUrl(track);
      if (result.url.length === 0) {
        return false;
      }
      playbackStore.intentPlayNext([trackToSong(track, result.url, result.ext)]);
      return true;
    } catch (error) {
      hilog.warn(DOMAIN, TAG, 'playNext resolve failed silently');
      return false;
    }
  }

  /** 音质标签（UI 展示，与 maxQuality 口径一致）。 */
  qualityOf(track: OnlineTrack): string {
    return maxQuality(track);
  }
}

/** 全局单例。 */
export const onlinePlaybackResolver: OnlinePlaybackResolver = new OnlinePlaybackResolver();
