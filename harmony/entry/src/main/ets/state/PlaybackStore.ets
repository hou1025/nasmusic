// 职责：播放状态仓（V2）——MVVM 单向数据流的唯一播放状态源（PLAY-05/08/14/15/17/21）。
// UI 只读 @Trace 状态、只调 intent 方法，禁止直接改任何服务对象（architecture §1.3 硬要求）。
// 命令缓冲（PLAY-14）：内核未就绪时 intent 入队，ready 后按序 flush，未就绪操作不丢。
// 循环依赖解法：Store 不 import Controller/Core，而是由 Controller 注入 intent handler。
// V2 装饰器：@ObservedV2 类 + @Trace 字段。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import { Song, emptySong } from '../model/Song';
import { SettingsState } from '../model/SettingsState';
import { messageFor, isSilent, ErrorCodes } from '../services/ErrorMapper';

/** 播放模式：竖屏四态（顺序→单曲→列表→随机），横屏三态（去掉单曲）由 UI 按断点裁剪。 */
export enum PlayMode {
  SEQUENCE = 'SEQUENCE',
  LOOP_ONE = 'LOOP_ONE',
  LOOP_ALL = 'LOOP_ALL',
  SHUFFLE = 'SHUFFLE'
}

export function playModeToInt(mode: PlayMode): number {
  switch (mode) {
    case PlayMode.LOOP_ONE: return 1;
    case PlayMode.LOOP_ALL: return 2;
    case PlayMode.SHUFFLE: return 3;
    default: return 0;
  }
}

export function playModeFromInt(value: number): PlayMode {
  if (value === 1) return PlayMode.LOOP_ONE;
  if (value === 2) return PlayMode.LOOP_ALL;
  if (value === 3) return PlayMode.SHUFFLE;
  return PlayMode.SEQUENCE;
}

/** 缓冲的命令：方法名 + 参数（Song 引用直接持有，避免序列化丢失）。 */
interface PendingIntent {
  kind: string;
  songs: Song[];
  /** 主数值参数（startIndex / positionMs / volume）。 */
  numberValue: number;
  /** 第二数值参数（setQueue 的 positionMs / cycleMode 的 landscape）。 */
  secondValue: number;
  booleanValue: boolean;
}

/** Controller 注入的 intent 执行器：Store 只负责调度，不含播放器实现。 */
export interface IntentHandler {
  setQueue(songs: Song[], startIndex: number, positionMs: number): Promise<void>;
  togglePlayPause(): Promise<void>;
  /** 幂等暂停（目标状态 = paused），供睡眠定时等"只暂停不反播"语义使用。 */
  pause(): Promise<void>;
  next(): Promise<void>;
  prev(): Promise<void>;
  seek(positionMs: number): Promise<void>;
  setVolume(volume: number): Promise<void>;
  playNext(songs: Song[]): Promise<void>;
  removeBySourceId(sourceId: string): Promise<void>;
  cycleMode(landscape: boolean): void;
}

@ObservedV2
export class PlaybackStore {
  /** 当前曲目：整体替换引用触发 V2 观察（Song 为 interface，内部字段变更不可观察）。 */
  @Trace currentSong: Song = emptySong();
  @Trace isPlaying: boolean = false;
  @Trace positionMs: number = 0;
  @Trace durationMs: number = 0;
  @Trace queue: Song[] = [];
  @Trace currentIndex: number = -1;

  @Trace mode: PlayMode = PlayMode.SEQUENCE;
  @Trace volume: number = 1.0;
  /** 用户可感知的中文错误文案；静默类不写此字段。 */
  @Trace errorMessage: string = '';
  /** 起播准备动画标记（PLAY-20 startingTrackId）。 */
  @Trace startingTrackId: string = '';
  /** 控制器/内核就绪标志（PLAY-14）。 */
  @Trace ready: boolean = false;

  private pending: PendingIntent[] = [];
  private handler: IntentHandler | undefined = undefined;
  private settings: SettingsState | undefined = undefined;

  /** 由 Controller 注入执行器（解除循环依赖）。 */
  bindHandler(handler: IntentHandler): void {
    this.handler = handler;
  }

  /** 绑定设置快照（断点恢复开关等）。 */
  bindSettings(settings: SettingsState): void {
    this.settings = settings;
  }

  /** 是否启用播放记忆（供 Controller 恢复时读取）。 */
  restoreEnabled(): boolean {
    return this.settings === undefined ? true : this.settings.restorePlayback;
  }

  /** 标记内核就绪并按序 flush 缓冲命令（PLAY-14）。 */
  markReady(): void {
    if (this.ready) {
      return;
    }
    this.ready = true;
    const queued: PendingIntent[] = this.pending.slice();
    this.pending = [];
    for (const item of queued) {
      this.execute(item);
    }
  }

  /** 未就绪时入队，就绪时直接执行。 */
  private dispatch(item: PendingIntent): void {
    if (!this.ready || this.handler === undefined) {
      this.pending.push(item);
      return;
    }
    this.execute(item);
  }

  /** 执行单条命令（fire-and-forget，错误在 report 内映射为 errorMessage）。 */
  private execute(item: PendingIntent): void {
    const handler: IntentHandler | undefined = this.handler;
    if (handler === undefined) {
      return;
    }
    switch (item.kind) {
      case 'setQueue':
        handler.setQueue(item.songs, item.numberValue, item.secondValue).catch((e: Error): void => this.report(e));
        break;
      case 'toggle':
        handler.togglePlayPause().catch((e: Error): void => this.report(e));
        break;
      case 'next':
        handler.next().catch((e: Error): void => this.report(e));
        break;
      case 'prev':
        handler.prev().catch((e: Error): void => this.report(e));
        break;
      case 'seek':
        handler.seek(item.numberValue).catch((e: Error): void => this.report(e));
        break;
      case 'volume':
        handler.setVolume(item.numberValue).catch((e: Error): void => this.report(e));
        break;
      case 'playNext':
        handler.playNext(item.songs).catch((e: Error): void => this.report(e));
        break;
      case 'removeBySource':
        // sourceId 存于 songs[0].sourceId 槽位，避免额外字段。
        if (item.songs.length > 0) {
          handler.removeBySourceId(item.songs[0].sourceId).catch((e: Error): void => this.report(e));
        }
        break;
      case 'cycleMode':
        handler.cycleMode(item.booleanValue);
        break;
      default:
        break;
    }
  }

  // ===== intent：UI 唯一入口 =====

  intentSetQueue(songs: Song[], startIndex: number, positionMs: number = 0): void {
    this.queue = songs.slice();
    this.currentIndex = startIndex >= 0 && startIndex < songs.length ? startIndex : 0;
    if (songs.length > 0 && this.ready) {
      this.startingTrackId = songs[this.currentIndex].id;
    }
    this.dispatch({
      kind: 'setQueue', songs: songs.slice(), numberValue: startIndex,
      secondValue: positionMs, booleanValue: positionMs > 0
    });
  }

  intentTogglePlayPause(): void {
    this.dispatch({ kind: 'toggle', songs: [], numberValue: 0, secondValue: 0, booleanValue: false });
  }

  /**
   * 幂等显式暂停（BUG-20261221-109 / AC-PLAY-19 / 安卓 BUG-08 TOCTOU 规避）：
   * 目标状态是 paused，不是"翻转"动作；且**不进入 pending 缓冲队列**（未就绪时直接 no-op），
   * 避免窗口内被用户/AVSession/音频焦点暂停后，缓冲 toggle 被异步消费成反向起播。
   */
  intentPause(): void {
    const handler: IntentHandler | undefined = this.handler;
    if (handler === undefined || !this.isPlaying) {
      return;
    }
    handler.pause().catch((e: Error): void => this.report(e));
  }

  intentNext(): void {
    this.dispatch({ kind: 'next', songs: [], numberValue: 0, secondValue: 0, booleanValue: false });
  }

  intentPrev(): void {
    this.dispatch({ kind: 'prev', songs: [], numberValue: 0, secondValue: 0, booleanValue: false });
  }

  intentSeek(positionMs: number): void {
    this.positionMs = positionMs;
    this.dispatch({ kind: 'seek', songs: [], numberValue: positionMs, secondValue: 0, booleanValue: false });
  }

  intentSetVolume(volume: number): void {
    this.volume = volume;
    this.dispatch({ kind: 'volume', songs: [], numberValue: volume, secondValue: 0, booleanValue: false });
  }

  intentPlayNext(songs: Song[]): void {
    this.dispatch({ kind: 'playNext', songs: songs.slice(), numberValue: 0, secondValue: 0, booleanValue: false });
  }

  intentRemoveBySourceId(sourceId: string): void {
    const carrier: Song = emptySong();
    carrier.sourceId = sourceId;
    this.dispatch({ kind: 'removeBySource', songs: [carrier], numberValue: 0, secondValue: 0, booleanValue: false });
  }

  intentCycleMode(landscape: boolean): void {
    this.dispatch({ kind: 'cycleMode', songs: [], numberValue: 0, secondValue: 0, booleanValue: landscape });
  }

  /** 位置流（PLAY-15）：由内核 timeUpdate 经 Core 写入，供歌词 @Monitor 驱动。 */
  intentUpdatePosition(positionMs: number): void {
    this.positionMs = positionMs;
  }

  /** 统一错误分发（PLAY-17）：静默类不写文案；其余映射中文文案。 */
  private report(error: Error): void {
    const code: string = ErrorCodes.PLAY_FALLBACK;
    if (isSilent(code)) {
      this.errorMessage = '';
      return;
    }
    this.errorMessage = messageFor(code);
  }

  /** 直接写入错误文案（供 Core 映射后调用）。 */
  setErrorMessage(message: string): void {
    this.errorMessage = message;
  }

  intentClearError(): void {
    this.errorMessage = '';
  }
}

/** 全局单例，UI 通过此实例调用 intent / 读取 @Trace 状态。 */
export const playbackStore: PlaybackStore = new PlaybackStore();
