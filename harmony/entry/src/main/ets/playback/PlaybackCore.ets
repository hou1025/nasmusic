// 职责：播放内核（PLAY-01/02/03/04/15/17/18）——AVPlayer 封装 + 音频焦点 + 耳机拔出暂停 +
// 后台保活 + timeUpdate 驱动 PlaybackStore。唯一写 PlaybackStore 的模块（architecture §1.3 硬要求）。
// 基于现有 services/PlaybackService.ets 的 AVPlayer 逻辑升级，改为写 Store 而非裸 state 单例。
// 音频焦点（PLAY-02）与设备变更（PLAY-03）按 API 12 可用接口封装，真机行为待验证。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import media from '@ohos.multimedia.media';
import audio from '@ohos.multimedia.audio';
import { common, wantAgent, WantAgent } from '@kit.AbilityKit';
import { BusinessError } from '@kit.BasicServicesKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import backgroundTaskManager from '@ohos.resourceschedule.backgroundTaskManager';
import { Song, toPlaybackUri } from '../model/Song';
import { PlaybackStore, playbackStore } from '../state/PlaybackStore';
import { messageFor, ErrorCodes } from '../services/ErrorMapper';
import { AudioEffectEngine, noopEffectEngine } from './AudioEffectEngine';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'PlaybackCore';

/** 播放内核就绪回调（供 Controller 命令缓冲 flush）。 */
export type CoreReadyListener = () => void;

/**
 * 内核状态观察者（第三批-D 接线）：AVSession 元数据/播放状态同步、歌词/封面编排、睡眠定时
 * 都经此处接收，避免 UI 轮询，也避免 Core 直接依赖 AVSession/Repository 造成循环依赖。
 */
export interface PlaybackObserver {
  onSongChanged(song: Song): void;
  onPlaybackStateChanged(isPlaying: boolean, positionMs: number, durationMs: number): void;
}

/**
 * 播放内核：持有 AVPlayer，所有状态变更写回 PlaybackStore 的 @Trace 字段。
 * UI 不直接访问本类，统一经 PlaybackStore.intent* → Controller → Core。
 */
export class PlaybackCore {
  private player: media.AVPlayer | undefined = undefined;
  private context: common.Context | undefined = undefined;
  private store: PlaybackStore = playbackStore;
  private effectEngine: AudioEffectEngine = noopEffectEngine;
  private backgroundStarted: boolean = false;
  private readyListener: CoreReadyListener | undefined = undefined;
  private audioFocusGranted: boolean = false;
  private audioManager: audio.AudioManager | undefined = undefined;
  private deviceChangeListenerRegistered: boolean = false;
  private observer: PlaybackObserver | undefined = undefined;
  /** 音效配置由设置仓注入（替代第二批硬编码 OFF/0）。 */
  private effectModeKey: string = 'OFF';
  private effectViperModules: number = 0;

  /** 注入状态观察者（EntryAbility.onCreate 调用）。 */
  setObserver(observer: PlaybackObserver): void {
    this.observer = observer;
  }

  /** 注入音效配置（设置变更后由 AppSettingsStore 侧调用）。 */
  setEffectConfig(modeKey: string, viperModules: number): void {
    this.effectModeKey = modeKey;
    this.effectViperModules = viperModules;
    this.effectEngine.apply(modeKey, viperModules);
  }

  /** 通知状态变更（AVSession / 歌词 / 睡眠定时共用）。 */
  private notifyState(): void {
    if (this.observer !== undefined) {
      this.observer.onPlaybackStateChanged(
        this.store.isPlaying, this.store.positionMs, this.store.durationMs
      );
    }
  }

  /** 绑定 Context（EntryAbility.onCreate 调用）。 */
  attachContext(context: common.Context): void {
    this.context = context;
  }

  /** 注入音效引擎（后续批次接入 ArktsDsp 档；默认 Noop 保底）。 */
  attachEffectEngine(engine: AudioEffectEngine): void {
    this.effectEngine = engine;
  }

  /** 注册内核就绪监听（Controller 收到后 flush 缓冲命令）。 */
  onReady(listener: CoreReadyListener): void {
    this.readyListener = listener;
  }

  private requireContext(): common.Context {
    if (this.context === undefined) {
      throw new Error('PlaybackCore 尚未绑定 Context');
    }
    return this.context;
  }

  /** 初始化播放器与系统监听。幂等。 */
  async init(): Promise<void> {
    if (this.player !== undefined) {
      return;
    }
    const player: media.AVPlayer = await media.createAVPlayer();
    this.bindPlayerCallbacks(player);
    this.player = player;
    await this.initAudioManager();
    this.store.markReady();
    if (this.readyListener !== undefined) {
      this.readyListener();
    }
  }

  /** 绑定 AVPlayer 回调：stateChange / timeUpdate / durationUpdate / error。 */
  private bindPlayerCallbacks(player: media.AVPlayer): void {
    player.on('stateChange', (state: media.AVPlayerState): void => {
      if (state === media.AVPlayerState.INITIALIZED) {
        player.prepare()
          .catch((error: BusinessError): void => this.onPlayerError(error));
      } else if (state === media.AVPlayerState.PREPARED) {
        player.play()
          .then((): void => {
            this.store.isPlaying = true;
            this.store.errorMessage = '';
            this.onPlayStarted();
          })
          .catch((error: BusinessError): void => this.onPlayerError(error));
      } else if (state === media.AVPlayerState.COMPLETED) {
        this.store.isPlaying = false;
        // COMPLETED → next 由 Controller 订阅（通过完成回调），这里仅落状态并通知。
        this.notifyCompleted();
      } else if (state === media.AVPlayerState.RELEASED) {
        this.store.isPlaying = false;
      } else if (state === media.AVPlayerState.ERROR) {
        this.store.isPlaying = false;
      }
    });
    // PLAY-15：100ms 位置流由 AVPlayer timeUpdate 推送，取消 Index.ets 的 300ms 轮询。
    player.on('timeUpdate', (time: number): void => {
      this.store.intentUpdatePosition(time);
      this.notifyState();
    });
    player.on('durationUpdate', (duration: number): void => {
      this.store.durationMs = duration;
      this.notifyState();
    });
    player.on('error', (error: BusinessError): void => this.onPlayerError(error));
  }

  /** 播放错误统一经 ErrorMapper 映射中文文案（PLAY-17）。 */
  private onPlayerError(error: BusinessError): void {
    this.store.isPlaying = false;
    this.notifyState();
    const reason: string = error.message ?? '';
    // Source error / DataSource → E-PLAY-001（与安卓逐字一致）；其余按兜底。
    const code: string = (reason.includes('Source error') || reason.includes('DataSource'))
      ? ErrorCodes.PLAY_SOURCE
      : ErrorCodes.PLAY_FALLBACK;
    this.store.errorMessage = messageFor(code);
    hilog.error(DOMAIN, TAG, 'AVPlayer error: %{public}d %{public}s', error.code, reason);
  }

  /** 完成回调钩子：由 Controller 注入“下一首”逻辑（COMPLETED → next）。 */
  private completedHandler: (() => void) | undefined = undefined;
  setCompletedHandler(handler: () => void): void {
    this.completedHandler = handler;
  }
  private notifyCompleted(): void {
    if (this.completedHandler !== undefined) {
      this.completedHandler();
    }
  }

  /** 起播钩子：申请音频焦点 + 后台任务。 */
  private onPlayStarted(): void {
    this.notifyState();
    this.requestAudioFocus();
    this.startBackgroundTask().catch((error: BusinessError): void => {
      hilog.warn(DOMAIN, TAG, 'start background failed: %{public}s', error.message);
    });
  }

  // ===== 播放控制 =====

  /** 播放指定 URL（由 Controller 传入已完成代理/URI 转换的地址）。 */
  async play(url: string, song: Song): Promise<void> {
    try {
      const player: media.AVPlayer = await this.ensurePlayer();
      await player.reset();
      this.store.currentSong = song;
      this.store.positionMs = 0;
      this.store.durationMs = 0;
      player.url = url;
      // 音效引擎 attach：配置由 EntryAbility 从 AppSettingsStore.soundMode/viperModules 注入
      // （setEffectConfig），默认 Noop 保底不处理音频，播放不受影响。
      this.effectEngine.attach(0, song, this.effectModeKey, this.effectViperModules);
      if (this.observer !== undefined) {
        this.observer.onSongChanged(song);
      }
      this.notifyState();
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      this.onPlayerError(e);
      throw new Error(messageFor(ErrorCodes.PLAY_FALLBACK));
    }
  }

  /** 供 Controller 直接播放已解析 URI 的曲目（toPlaybackUri 兜底）。 */
  async playSong(song: Song): Promise<void> {
    await this.play(toPlaybackUri(song), song);
  }

  async pause(): Promise<void> {
    const player: media.AVPlayer | undefined = this.player;
    if (player === undefined) return;
    await player.pause();
    this.store.isPlaying = false;
    this.notifyState();
  }

  async togglePlayPause(): Promise<boolean> {
    const player: media.AVPlayer = await this.ensurePlayer();
    if (this.store.isPlaying) {
      await player.pause();
      this.store.isPlaying = false;
    } else {
      await player.play();
      this.store.isPlaying = true;
    }
    this.notifyState();
    return this.store.isPlaying;
  }

  async seek(positionMs: number): Promise<void> {
    const player: media.AVPlayer = await this.ensurePlayer();
    const target: number = Math.max(0, Math.min(positionMs, this.store.durationMs));
    await player.seek(target);
    this.store.positionMs = target;
    this.notifyState();
  }

  async setVolume(volume: number): Promise<void> {
    const player: media.AVPlayer = await this.ensurePlayer();
    const value: number = Math.max(0, Math.min(1, volume));
    await player.setVolume(value);
    this.store.volume = value;
  }

  private async ensurePlayer(): Promise<media.AVPlayer> {
    if (this.player === undefined) {
      await this.init();
    }
    return this.player as media.AVPlayer;
  }

  // ===== 音频焦点 / 设备变更（PLAY-02/03）=====

  private async initAudioManager(): Promise<void> {
    try {
      this.audioManager = audio.getAudioManager();
      if (!this.deviceChangeListenerRegistered) {
        // 设备变更监听：耳机拔出/蓝牙断开 → 暂停（PLAY-03）。
        // API 12 的 audioManager.on('deviceChange', ...) 回调语义待真机验证。
        this.audioManager.on('deviceChange', (): void => {
          if (this.store.isPlaying) {
            this.queryOutputDevice();
          }
        });
        this.deviceChangeListenerRegistered = true;
      }
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.warn(DOMAIN, TAG, 'initAudioManager failed: %{public}s', e.message);
    }
  }

  /** 查询当前输出设备；无可用输出（耳机拔出且无外放）时暂停。 */
  private queryOutputDevice(): void {
    const manager: audio.AudioManager | undefined = this.audioManager;
    if (manager === undefined) {
      return;
    }
    try {
      const devices: audio.AudioDeviceDescriptor[] = manager.getDevices(audio.DeviceFlag.OUTPUT_DEVICES_FLAG);
      // 仅有蓝牙 A2DP/有线耳机且被移除时 devices 为空；为空视为无可输出设备 → 暂停。
      if (devices.length === 0 && this.store.isPlaying) {
        this.pause().catch((): void => {});
      }
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.warn(DOMAIN, TAG, 'queryOutputDevice failed: %{public}s', e.message);
    }
  }

  /** 申请音频焦点（PLAY-02）：被抢占时暂停。 */
  private requestAudioFocus(): void {
    const manager: audio.AudioManager | undefined = this.audioManager;
    if (manager === undefined || this.audioFocusGranted) {
      return;
    }
    try {
      const strategy: audio.AudioFocusStrategy = audio.AudioFocusStrategy.RELEASE;
      manager.setAudioFocusStrategy(strategy);
      this.audioFocusGranted = true;
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.warn(DOMAIN, TAG, 'requestAudioFocus failed: %{public}s', e.message);
    }
  }

  /** 释放音频焦点。 */
  private abandonAudioFocus(): void {
    if (!this.audioFocusGranted) {
      return;
    }
    this.audioFocusGranted = false;
  }

  // ===== 后台保活（PLAY-04）=====

  private async startBackgroundTask(): Promise<void> {
    if (this.backgroundStarted) {
      return;
    }
    try {
      const info: wantAgent.WantAgentInfo = {
        wants: [{ bundleName: 'com.nasmusic.harmony', abilityName: 'EntryAbility' }],
        operationType: wantAgent.OperationType.START_ABILITY,
        requestCode: 0
      };
      const agent: WantAgent = await wantAgent.getWantAgent(info);
      await backgroundTaskManager.startBackgroundRunning(
        this.requireContext(), backgroundTaskManager.BackgroundMode.AUDIO, agent
      );
      this.backgroundStarted = true;
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.warn(DOMAIN, TAG, 'startBackgroundRunning failed: %{public}s', e.message);
    }
  }

  private async stopBackgroundTask(): Promise<void> {
    if (!this.backgroundStarted) {
      return;
    }
    try {
      await backgroundTaskManager.stopBackgroundRunning(this.requireContext());
      this.backgroundStarted = false;
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.warn(DOMAIN, TAG, 'stopBackgroundRunning failed: %{public}s', e.message);
    }
  }

  /** 释放资源：停止后台任务、释放焦点、注销设备监听、release AVPlayer。 */
  async release(): Promise<void> {
    await this.stopBackgroundTask();
    this.abandonAudioFocus();
    const manager: audio.AudioManager | undefined = this.audioManager;
    if (manager !== undefined && this.deviceChangeListenerRegistered) {
      try {
        manager.off('deviceChange', (): void => {});
      } catch (error) {
        hilog.warn(DOMAIN, TAG, 'off deviceChange failed');
      }
      this.deviceChangeListenerRegistered = false;
    }
    this.effectEngine.release();
    const player: media.AVPlayer | undefined = this.player;
    if (player !== undefined) {
      try {
        await player.release();
      } catch (error) {
        hilog.warn(DOMAIN, TAG, 'release player failed');
      }
      this.player = undefined;
    }
    this.store.isPlaying = false;
  }
}

/** 全局单例，由 Controller 使用。 */
export const playbackCore: PlaybackCore = new PlaybackCore();
