// 职责：睡眠定时器（PLAY-19-A/B、SET-07、安卓 BUG-08 规避）。
// 到点行为严格按 AC-PLAY-19：正在播放 → 暂停 + 提示"已暂停播放"；已暂停 → 仅提示，绝不开始播放。
// 守卫实现：到期回调只读一次 playbackStore.isPlaying，且仅在 true 分支发出"暂停"意图，
// 代码中没有任何"未播放则开始播放"的反向分支，避免 TOCTOU 误反播。
// 倒计时逐秒更新剩余时间，可被取消；取消不触发任何播放状态变更。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import promptAction from '@ohos.promptAction';
import { playbackStore } from '../state/PlaybackStore';

@ObservedV2
export class SleepTimerStore {
  @Trace active: boolean = false;
  @Trace remainingMs: number = 0;
  @Trace message: string = '';
  private timer: number = -1;

  /** 启动/重设定时器（分钟）；<=0 视为取消。 */
  start(minutes: number): void {
    this.clearTimer();
    if (minutes <= 0) {
      this.cancel();
      return;
    }
    this.remainingMs = minutes * 60 * 1000;
    this.active = true;
    this.message = '';
    this.timer = setInterval((): void => { this.tick(); }, 1000);
  }

  private tick(): void {
    if (!this.active) {
      return;
    }
    this.remainingMs = Math.max(0, this.remainingMs - 1000);
    if (this.remainingMs > 0) {
      return;
    }
    this.clearTimer();
    this.active = false;
    // BUG-20261221-109：发"目标状态=paused"的幂等显式暂停意图，不走未就绪缓冲队列；
    // 绝不发 toggle（翻转动作在缓冲窗口内被异步消费可能反向起播）。
    if (playbackStore.isPlaying) {
      playbackStore.intentPause();
      this.message = '已暂停播放';
      promptAction.showToast({ message: '已暂停播放', duration: 2500 });
    } else {
      this.message = '睡眠定时结束';
      promptAction.showToast({ message: '睡眠定时结束', duration: 2500 });
    }
  }

  /** 取消：只停表，不改播放状态。 */
  cancel(): void {
    this.clearTimer();
    this.active = false;
    this.remainingMs = 0;
    this.message = '已取消睡眠定时';
  }

  private clearTimer(): void {
    if (this.timer >= 0) {
      clearInterval(this.timer);
      this.timer = -1;
    }
  }

  /** 剩余时间文案（UI 逐秒展示）。 */
  label(): string {
    if (!this.active) {
      return '未设置';
    }
    const totalSec: number = Math.ceil(this.remainingMs / 1000);
    const min: number = Math.floor(totalSec / 60);
    const sec: number = totalSec % 60;
    return `${min.toString().padStart(2, '0')}:${sec.toString().padStart(2, '0')}`;
  }
}

/** 全局单例。 */
export const sleepTimer: SleepTimerStore = new SleepTimerStore();
