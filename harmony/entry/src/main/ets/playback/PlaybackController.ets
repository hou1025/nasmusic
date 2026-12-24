// 职责：播放控制编排（PLAY-05/06/07/08/10/11/14/21、SET-05）——队列操作、轮转、
// 断点恢复、节流写盘。落盘经 PlaybackStateStore（preferences + await flush），真正完成后才返回。
// 绝不重蹈安卓 BUG-01：本实现所有 save 均为 await 到 flush 的 Promise；release 前先 await flushPendingSave()。
// 唯一写 PlaybackStore 的是 PlaybackCore（状态字段）；本类写 Store 的命令意图与队列/模式字段。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import { common } from '@kit.AbilityKit';
import { preferences } from '@kit.ArkData';
import { BusinessError } from '@kit.BasicServicesKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { Song, SourceType, toPlaybackUri } from '../model/Song';
import {
  SavedPlayback, emptySavedPlayback, encodeIds, decodeIds
} from '../model/SavedPlayback';
import { PlayMode, playModeFromInt, playModeToInt, IntentHandler } from '../state/PlaybackStore';
import { playbackStore } from '../state/PlaybackStore';
import { playbackCore } from './PlaybackCore';
import { prefString, prefNumber, prefBoolean } from '../services/store/PrefsValue';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'PlaybackController';
const STORE_NAME: string = 'playback_state';
const K_IDS: string = 'ids';
const K_INDEX: string = 'index';
const K_POSITION: string = 'position';
const K_REPEAT: string = 'repeat';
const K_SHUFFLE: string = 'shuffle';
const K_CURRENT_ID: string = 'currentId';
/** 节流写盘延迟（毫秒），对齐安卓 SAVE_DEBOUNCE_MS=1000。 */
const SAVE_DEBOUNCE_MS: number = 1000;

/** 播放记忆持久化：所有写操作 await flush 后才 resolve（避免 BUG-01）。 */
export class PlaybackStateStore {
  private store: preferences.Preferences | undefined = undefined;

  async init(context: common.Context): Promise<void> {
    if (this.store === undefined) {
      this.store = await preferences.getPreferences(context, STORE_NAME);
    }
  }

  private requireStore(): preferences.Preferences {
    if (this.store === undefined) {
      throw new Error('PlaybackStateStore 尚未初始化');
    }
    return this.store;
  }

  /** 真正落盘：写完后 await flush，返回时数据已在磁盘。 */
  async save(state: SavedPlayback): Promise<void> {
    const store: preferences.Preferences = this.requireStore();
    await store.put(K_IDS, encodeIds(state.ids));
    await store.put(K_INDEX, state.index);
    await store.put(K_POSITION, state.positionMs);
    await store.put(K_REPEAT, state.repeatMode);
    await store.put(K_SHUFFLE, state.shuffle);
    await store.put(K_CURRENT_ID, state.currentId);
    await store.flush();
  }

  /** 恢复：无数据返回 undefined；index 钳制到合法范围；currentId 缺省回退按 index 取。 */
  async restore(): Promise<SavedPlayback | undefined> {
    const store: preferences.Preferences = this.requireStore();
    const raw: string = await prefString(store, K_IDS, '');
    if (raw.length === 0) {
      return undefined;
    }
    const ids: string[] = decodeIds(raw);
    if (ids.length === 0) {
      return undefined;
    }
    const rawIndex: number = await prefNumber(store, K_INDEX, 0);
    const index: number = Math.max(0, Math.min(rawIndex, ids.length - 1));
    const currentId: string = await prefString(store, K_CURRENT_ID, '');
    const state: SavedPlayback = {
      ids: ids,
      index: index,
      positionMs: await prefNumber(store, K_POSITION, 0),
      repeatMode: await prefNumber(store, K_REPEAT, 0),
      shuffle: await prefBoolean(store, K_SHUFFLE, false),
      currentId: currentId.length > 0 ? currentId : ids[index]
    };
    return state;
  }

  async clear(): Promise<void> {
    const store: preferences.Preferences = this.requireStore();
    await store.clear();
    await store.flush();
  }
}

/** 播放控制编排器：实现 IntentHandler 供 Store 注入，形成单向数据流闭环。 */
export class PlaybackController implements IntentHandler {
  private stateStore: PlaybackStateStore = new PlaybackStateStore();
  private queue: Song[] = [];
  private currentIndex: number = -1;
  private mode: PlayMode = PlayMode.SEQUENCE;
  private saveTimer: number = -1;
  /** 待落盘快照：节流窗口内只保留最新一份。 */
  private pendingSnapshot: SavedPlayback | undefined = undefined;
  /**
   * 播放 URI 解析器（可选注入）：FNOS 签名流由应用层注入“启动本地代理→返回 127.0.0.1 URL”。
   * 未注入时回退 toPlaybackUri（本地/普通网络直链可播）。FNOS token 来源属后续批次，
   * 本批只留 hook，不静默失败：FNOS 未注入代理时写警告日志。
   */
  private uriResolver: ((song: Song) => Promise<string>) | undefined = undefined;

  bindUriResolver(resolver: (song: Song) => Promise<string>): void {
    this.uriResolver = resolver;
  }

  /** 解析实际播放地址：注入优先，否则按源类型回退。 */
  private async resolveUri(song: Song): Promise<string> {
    if (this.uriResolver !== undefined) {
      return this.uriResolver(song);
    }
    if (song.sourceType === SourceType.FNOS) {
      hilog.warn(DOMAIN, TAG, 'FNOS song without proxy resolver: %{public}s', song.id);
    }
    return toPlaybackUri(song);
  }

  async init(context: common.Context): Promise<void> {
    await this.stateStore.init(context);
    // 注入 intent 执行器：Store 的 intent 委托到本类，解除 import 循环依赖。
    playbackStore.bindHandler(this);
    // 内核就绪后 flush 命令缓冲。
    playbackCore.onReady((): void => {
      playbackStore.markReady();
    });
    // COMPLETED → next（按 mode 轮转）。
    playbackCore.setCompletedHandler((): void => {
      this.onTrackCompleted();
    });
    await playbackCore.init();
  }

  /** 冷启动恢复播放记忆（PLAY-10/SET-05）。restorePlayback=false 时跳过。 */
  async restorePlayback(restoreEnabled: boolean, resolveByIds: (ids: string[]) => Promise<Song[]>): Promise<boolean> {
    if (!restoreEnabled) {
      return false;
    }
    const saved: SavedPlayback | undefined = await this.stateStore.restore();
    if (saved === undefined || saved.ids.length === 0) {
      return false;
    }
    const songs: Song[] = await resolveByIds(saved.ids);
    if (songs.length === 0) {
      return false;
    }
    // 用户已在恢复完成前点歌（队列非空）则跳过恢复，尊重用户操作。
    if (this.queue.length > 0) {
      return false;
    }
    // 用 currentId 反查真实位置（过滤规则删减后 index 不可靠）。
    let index: number = songs.findIndex((s: Song): boolean => s.id === saved.currentId);
    if (index < 0) {
      const survivedBefore: number = saved.ids.slice(0, saved.index)
        .filter((id: string): boolean => songs.some((s: Song): boolean => s.id === id)).length;
      index = Math.max(0, Math.min(survivedBefore, songs.length - 1));
    }
    this.queue = songs;
    this.currentIndex = index;
    this.mode = playModeFromInt(saved.repeatMode);
    playbackStore.mode = this.mode;
    playbackStore.queue = songs.slice();
    playbackStore.currentIndex = index;
    await playbackCore.play(await this.resolveUri(songs[index]), songs[index]);
    if (saved.positionMs > 0) {
      await playbackCore.seek(saved.positionMs);
    }
    return true;
  }

  // ===== 队列操作 =====

  /** IntentHandler 实现：设置队列（PLAY-05）。 */
  async setQueue(songs: Song[], startIndex: number, positionMs: number): Promise<void> {
    await this.playSongs(songs, startIndex, positionMs);
  }

  /** 设置队列并从 index 起播（PLAY-05）。 */
  async playSongs(songs: Song[], startIndex: number, positionMs: number = 0): Promise<void> {
    if (songs.length === 0) {
      return;
    }
    this.queue = songs.slice();
    this.currentIndex = Math.max(0, Math.min(startIndex, songs.length - 1));
    playbackStore.queue = this.queue.slice();
    playbackStore.currentIndex = this.currentIndex;
    await playbackCore.play(await this.resolveUri(songs[this.currentIndex]), songs[this.currentIndex]);
    if (positionMs > 0) {
      await playbackCore.seek(positionMs);
    }
    this.scheduleSave();
  }

  /** 下一首播放：插到当前项之后，不改变当前播放（PLAY-06）。 */
  async playNext(songs: Song[]): Promise<void> {
    if (songs.length === 0) {
      return;
    }
    const insertAt: number = this.queue.length === 0 ? 0 : this.currentIndex + 1;
    const next: Song[] = this.queue.slice();
    next.splice(insertAt, 0, ...songs);
    this.queue = next;
    playbackStore.queue = next.slice();
    this.scheduleSave();
  }

  /** 追加到队尾。 */
  async addToQueue(songs: Song[]): Promise<void> {
    if (songs.length === 0) {
      return;
    }
    this.queue = this.queue.concat(songs);
    playbackStore.queue = this.queue.slice();
    this.scheduleSave();
  }

  /** 按 sourceId 移除队列曲目（PLAY-07 / SRC-21）。若移除当前项则停播。 */
  async removeBySourceId(sourceId: string): Promise<void> {
    const kept: Song[] = this.queue.filter((s: Song): boolean => s.sourceId !== sourceId);
    if (kept.length === this.queue.length) {
      return; // 该源不在队列，播放器不动。
    }
    const removedCurrent: boolean = this.currentIndex >= 0 &&
      this.currentIndex < this.queue.length && this.queue[this.currentIndex].sourceId === sourceId;
    this.queue = kept;
    playbackStore.queue = kept.slice();
    if (removedCurrent || kept.length === 0) {
      this.currentIndex = -1;
      playbackStore.currentIndex = -1;
      await playbackCore.pause();
    } else {
      this.currentIndex = Math.min(this.currentIndex, kept.length - 1);
      playbackStore.currentIndex = this.currentIndex;
    }
    this.scheduleSave();
  }

  /** 上一首/下一首：切歌后自动播放（PLAY-08）。 */
  async next(): Promise<void> {
    if (this.queue.length === 0) {
      return;
    }
    if (this.mode === PlayMode.SHUFFLE) {
      this.currentIndex = this.randomIndexExceptCurrent();
    } else if (this.currentIndex < this.queue.length - 1) {
      this.currentIndex++;
    } else if (this.mode === PlayMode.LOOP_ALL) {
      this.currentIndex = 0;
    } else if (this.mode === PlayMode.LOOP_ONE) {
      // 单曲循环：保持当前曲目，交给内核 seek 0 重播。
      await playbackCore.seek(0);
      return;
    } else {
      return; // SEQUENCE 到末尾停止。
    }
    playbackStore.currentIndex = this.currentIndex;
    await playbackCore.play(await this.resolveUri(this.queue[this.currentIndex]), this.queue[this.currentIndex]);
  }

  async prev(): Promise<void> {
    if (this.queue.length === 0) {
      return;
    }
    this.currentIndex = this.currentIndex > 0 ? this.currentIndex - 1 : this.queue.length - 1;
    playbackStore.currentIndex = this.currentIndex;
    await playbackCore.play(await this.resolveUri(this.queue[this.currentIndex]), this.queue[this.currentIndex]);
  }

  private randomIndexExceptCurrent(): number {
    if (this.queue.length <= 1) {
      return 0;
    }
    let idx: number = Math.floor(Math.random() * this.queue.length);
    if (idx === this.currentIndex) {
      idx = (idx + 1) % this.queue.length;
    }
    return idx;
  }

  /** 一首播完：按 mode 决定 next 或重播（COMPLETED）。 */
  private onTrackCompleted(): void {
    if (this.mode === PlayMode.LOOP_ONE) {
      playbackCore.seek(0).catch((): void => {});
      return;
    }
    this.next().catch((error: BusinessError): void => {
      hilog.warn(DOMAIN, TAG, 'onTrackCompleted next failed: %{public}s', error.message);
    });
  }

  /** 循环模式四态轮换（PLAY-21）。 */
  cycleMode(landscape: boolean): void {
    if (landscape && this.mode === PlayMode.LOOP_ONE) {
      this.mode = PlayMode.LOOP_ALL; // 横屏三态：跳过单曲。
    } else {
      switch (this.mode) {
        case PlayMode.SEQUENCE: this.mode = PlayMode.LOOP_ONE; break;
        case PlayMode.LOOP_ONE: this.mode = PlayMode.LOOP_ALL; break;
        case PlayMode.LOOP_ALL: this.mode = PlayMode.SHUFFLE; break;
        default: this.mode = PlayMode.SEQUENCE; break;
      }
    }
    playbackStore.mode = this.mode;
    this.scheduleSave();
  }

  setMode(mode: PlayMode): void {
    this.mode = mode;
    playbackStore.mode = mode;
    this.scheduleSave();
  }

  /** 播放/暂停切换。 */
  async togglePlayPause(): Promise<void> {
    await playbackCore.togglePlayPause();
  }

  /** IntentHandler.pause：幂等暂停（仅在确实播放时发 pause，绝不反向起播）。 */
  async pause(): Promise<void> {
    if (!playbackStore.isPlaying) {
      return;
    }
    await playbackCore.pause();
  }

  async seek(positionMs: number): Promise<void> {
    await playbackCore.seek(positionMs);
  }

  async setVolume(volume: number): Promise<void> {
    await playbackCore.setVolume(volume);
  }

  // ===== 节流写盘（PLAY-09 / BUG-01 防护）=====

  /** 节流：1 秒内多次变化合并为一次真正落盘。 */
  private scheduleSave(): void {
    this.pendingSnapshot = this.captureSnapshot();
    if (this.saveTimer >= 0) {
      clearTimeout(this.saveTimer);
    }
    this.saveTimer = setTimeout((): void => {
      this.saveTimer = -1;
      this.flushPendingSave().catch((error: BusinessError): void => {
        hilog.warn(DOMAIN, TAG, 'flushPendingSave failed: %{public}s', error.message);
      });
    }, SAVE_DEBOUNCE_MS);
  }

  private captureSnapshot(): SavedPlayback {
    const snapshot: SavedPlayback = emptySavedPlayback();
    snapshot.ids = this.queue.map((s: Song): string => s.id);
    snapshot.index = this.currentIndex >= 0 ? this.currentIndex : 0;
    snapshot.positionMs = playbackStore.positionMs;
    snapshot.repeatMode = playModeToInt(this.mode);
    snapshot.shuffle = this.mode === PlayMode.SHUFFLE;
    snapshot.currentId = this.currentIndex >= 0 && this.currentIndex < this.queue.length
      ? this.queue[this.currentIndex].id : '';
    return snapshot;
  }

  /**
   * 真正落盘：取消节流窗口、await save（内部 flush）完成。
   * 应用退出/内核释放前必须调用本方法，确保最终状态已写入（BUG-01 红线）。
   */
  async flushPendingSave(): Promise<void> {
    if (this.saveTimer >= 0) {
      clearTimeout(this.saveTimer);
      this.saveTimer = -1;
    }
    const snapshot: SavedPlayback = this.pendingSnapshot ?? this.captureSnapshot();
    this.pendingSnapshot = undefined;
    if (snapshot.ids.length === 0) {
      return;
    }
    await this.stateStore.save(snapshot);
  }

  /** 应用退出：先落盘，再释放内核（顺序不可颠倒）。 */
  async shutdown(context: common.Context): Promise<void> {
    await this.flushPendingSave();
    await playbackCore.release();
  }

  /** 清空播放记忆。 */
  async clearSaved(): Promise<void> {
    await this.stateStore.clear();
  }
}

/** 全局单例。 */
export const playbackController: PlaybackController = new PlaybackController();
