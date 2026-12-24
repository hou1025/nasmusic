// 职责：把 PlaybackCore 的状态观察者/AVSession 命令目标接到应用编排（第三批-D 接线闭合）。
// 由 EntryAbility 注入 PlaybackCore.setObserver 与 AvSessionBridge.setCommandTarget，
// 消除第二批留下的 AVSession updateMetadata/updatePlaybackState 零调用点。
// MVVM：命令一律转发为 PlaybackStore.intent*，不直接改服务对象。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import { hilog } from '@kit.PerformanceAnalysisKit';
import { Song } from '../model/Song';
import { PlaybackObserver } from './PlaybackCore';
import { AvCommandTarget } from './AvSessionBridge';
import { avSessionBridge } from './AvSessionBridge';
import { playbackStore } from '../state/PlaybackStore';
import { playerUiStore } from '../state/PlayerUiStore';
import { rdbDatabase } from '../services/store/RdbDatabase';
import { lyricsRepository } from '../repository/LyricsRepository';
import { coverFetcher } from '../repository/CoverFetcher';
import { newPlayHistory } from '../model/PlayHistory';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'AppPlaybackObserver';

/** 元数据/状态同步 + 歌词/封面编排；所有异步失败仅日志，不弹 UI。 */
export class AppPlaybackObserver implements PlaybackObserver {
  onSongChanged(song: Song): void {
    avSessionBridge.updateMetadata(song).catch((): void => {
      hilog.warn(DOMAIN, TAG, 'updateMetadata failed');
    });
    playerUiStore.intentOnSongChanged(song.id);
    lyricsRepository.onSongChanged(song);
    coverFetcher.onSongChanged(song);
    rdbDatabase.touchPlayHistory(newPlayHistory(song.id, Date.now(), 0)).catch((): void => {
      hilog.warn(DOMAIN, TAG, 'touchPlayHistory failed');
    });
  }

  onPlaybackStateChanged(isPlaying: boolean, positionMs: number, durationMs: number): void {
    avSessionBridge.updatePlaybackState(isPlaying, positionMs, durationMs).catch((): void => {
      hilog.warn(DOMAIN, TAG, 'updatePlaybackState failed');
    });
    // 歌词高亮由位置流驱动（文件 offset + 用户 offset 在 PlayerUiStore 叠加）。
    playerUiStore.intentUpdatePosition(positionMs);
  }
}

/** AVSession 锁屏/通知栏命令 → Store intent（保持单向流）。 */
export class AppAvCommandTarget implements AvCommandTarget {
  togglePlayPause(): void {
    playbackStore.intentTogglePlayPause();
  }

  next(): void {
    playbackStore.intentNext();
  }

  prev(): void {
    playbackStore.intentPrev();
  }

  seek(positionMs: number): void {
    playbackStore.intentSeek(positionMs);
  }

  playNext(): void {
    playbackStore.intentNext();
  }
}

export const appPlaybackObserver: AppPlaybackObserver = new AppPlaybackObserver();
export const appAvCommandTarget: AppAvCommandTarget = new AppAvCommandTarget();
