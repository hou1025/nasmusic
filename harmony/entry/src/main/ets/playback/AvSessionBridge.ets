// 职责：AVSession 锁屏/通知栏控制（PLAY-12/CAR-05，Q-05 等效 MediaSession）。
// audio 类型 session + setAVMetadata（displayArtist 含来源标识）+ setAVPlaybackState +
// 命令回调 play/pause/next/prev/seek/playNext 转发 Controller + wantAgent 点击打开播放页。
// 对标安卓 MediaSession 通知栏/锁屏；自定义样式差异按 CC-01 验收口径可接受（能力等效）。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查；AVSession 接口按 API 12 标准写法）。

import avSession from '@ohos.multimedia.avsession';
import { common, wantAgent, WantAgent } from '@kit.AbilityKit';
import { BusinessError } from '@kit.BasicServicesKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { Song, displayArtist } from '../model/Song';
import { playbackStore } from '../state/PlaybackStore';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'AvSessionBridge';

/** AVSession 命令接收：转发给 Controller 的 intent（经 Store，保持单向流）。 */
export interface AvCommandTarget {
  togglePlayPause(): void;
  next(): void;
  prev(): void;
  seek(positionMs: number): void;
  playNext(): void;
}

/**
 * AVSession 桥接：把播放状态同步到系统媒体会话，接收锁屏/通知栏命令。
 * 由 EntryAbility 在启动时 attachContext 并 activate，退出时 destroy。
 */
export class AvSessionBridge {
  private session: avSession.AVSession | undefined = undefined;
  private context: common.Context | undefined = undefined;
  private commandTarget: AvCommandTarget | undefined = undefined;
  private activated: boolean = false;

  attachContext(context: common.Context): void {
    this.context = context;
  }

  setCommandTarget(target: AvCommandTarget): void {
    this.commandTarget = target;
  }

  /** 激活 audio 类型会话并注册命令回调（PLAY-12）。 */
  async activate(): Promise<void> {
    if (this.activated) {
      return;
    }
    try {
      const ctx: common.Context = this.requireContext();
      const session: avSession.AVSession = await avSession.createAVSession(
        ctx, 'NasMusicAudioSession', 'audio'
      );
      this.session = session;
      await this.registerCommandCallbacks(session);
      await this.setSessionActivity(session);
      await session.activate();
      this.activated = true;
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.warn(DOMAIN, TAG, 'activate failed: %{public}d %{public}s', e.code, e.message);
    }
  }

  private requireContext(): common.Context {
    if (this.context === undefined) {
      throw new Error('AvSessionBridge 尚未绑定 Context');
    }
    return this.context;
  }

  /** 注册锁屏/通知栏命令回调，转发到 Controller。 */
  private async registerCommandCallbacks(session: avSession.AVSession): Promise<void> {
    const target: AvCommandTarget | undefined = this.commandTarget;
    await session.on('play', (): void => {
      if (playbackStore.isPlaying) return;
      target?.togglePlayPause();
    });
    await session.on('pause', (): void => {
      if (!playbackStore.isPlaying) return;
      target?.togglePlayPause();
    });
    await session.on('stop', (): void => {
      target?.togglePlayPause();
    });
    await session.on('playNext', (): void => {
      target?.next();
    });
    await session.on('playPrevious', (): void => {
      target?.prev();
    });
    await session.on('seek', (data: avSession.SeekCommandData): void => {
      target?.seek(data.position);
    });
    await session.on('playFromMediaId', (data: avSession.MediaIdCommandData): void => {
      // 从媒体 id 起播：本轮以播放队列内定位为主，后续批次细化按 id 精确跳转。
      hilog.info(DOMAIN, TAG, 'playFromMediaId: %{public}s', data.mediaId);
    });
  }

  /** 点击通知/锁屏卡片打开播放页（CAR-05）。 */
  private async setSessionActivity(session: avSession.AVSession): Promise<void> {
    try {
      const info: wantAgent.WantAgentInfo = {
        wants: [{ bundleName: 'com.nasmusic.harmony', abilityName: 'EntryAbility' }],
        operationType: wantAgent.OperationType.START_ABILITY,
        requestCode: 0
      };
      const agent: WantAgent = await wantAgent.getWantAgent(info);
      await session.setSessionActivity(agent);
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.warn(DOMAIN, TAG, 'setSessionActivity failed: %{public}s', e.message);
    }
  }

  /** 同步当前曲目元数据（displayArtist 含来源标识，与安卓 MediaMetadata 一致）。 */
  async updateMetadata(song: Song): Promise<void> {
    const session: avSession.AVSession | undefined = this.session;
    if (session === undefined) {
      return;
    }
    try {
      const metadata: avSession.AVMetadata = {
        assetId: song.id,
        title: song.title,
        subtitle: song.album,
        artist: displayArtist(song),
        album: song.album,
        duration: song.durationMs,
        mediaImage: song.artworkUri.length > 0 ? { uri: song.artworkUri } : undefined
      };
      await session.setAVMetadata(metadata);
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.warn(DOMAIN, TAG, 'setAVMetadata failed: %{public}s', e.message);
    }
  }

  /** 同步播放状态（播放/暂停 + 进度）。 */
  async updatePlaybackState(isPlaying: boolean, positionMs: number, durationMs: number): Promise<void> {
    const session: avSession.AVSession | undefined = this.session;
    if (session === undefined) {
      return;
    }
    try {
      const state: avSession.AVPlaybackState = {
        state: isPlaying ? avSession.PlaybackState.PLAYBACK_STATE_PLAY
          : avSession.PlaybackState.PLAYBACK_STATE_PAUSE,
        position: { elapsedTime: positionMs, updateTime: Date.now() },
        speed: 1.0,
        duration: durationMs
      };
      await session.setAVPlaybackState(state);
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.warn(DOMAIN, TAG, 'setAVPlaybackState failed: %{public}s', e.message);
    }
  }

  /** 销毁会话（退出时）。 */
  async destroy(): Promise<void> {
    const session: avSession.AVSession | undefined = this.session;
    if (session !== undefined) {
      try {
        await session.destroy();
      } catch (error) {
        hilog.warn(DOMAIN, TAG, 'destroy failed');
      }
      this.session = undefined;
    }
    this.activated = false;
  }
}

/** 全局单例。 */
export const avSessionBridge: AvSessionBridge = new AvSessionBridge();
