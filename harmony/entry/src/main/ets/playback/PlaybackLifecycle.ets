// 职责：应用级退出编排（BUG-20261221-101 / CC-01 第二节 / 安卓 BUG-01 防护闭合）。
// 问题：UIAbility.onDestroy(): void 不接受 Promise，若在 Ability 作用域内投递异步落盘任务，
//   作用域销毁时任务会被取消（安卓 BUG-01 的成因）。最终落盘只能靠 1s 节流 timer，进程立即终止即丢失。
// 方案（"同步触发 + 落盘 Promise 不被取消"）：
//   1) 本类是模块级单例（export const），不挂在 UIAbility 实例上；pending Promise 由模块变量强持有，
//      Ability 销毁不会取消它；
//   2) onBackground 先行 await flushPendingSave()（第一道闸门，退后台即已落盘，不依赖退出时机）；
//   3) onDestroy 同步调用 beginShutdown()，内部先申请 AUDIO 持续任务（后台保活，阻止进程被立即终止），
//      再 await playbackController.shutdown(context)（其内先 await flushPendingSave() 再 await
//      playbackCore.release()，顺序不可颠倒），最后释放代理与 AVSession 并停止持续任务；
//   4) 全程 catch + hilog 留痕，绝不静默失败。
// 说明：onDestroy 是 void，无法 await；以上用"应用级单例强持有 Promise + 持续任务保活 +
//   退后台前置落盘"三重保证，使落盘 Promise 不被 Ability 作用域取消，且不把正确性寄托在 timer 上。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import { common, wantAgent, WantAgent } from '@kit.AbilityKit';
import backgroundTaskManager from '@ohos.resourceschedule.backgroundTaskManager';
import { BusinessError } from '@kit.BasicServicesKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { playbackController } from './PlaybackController';
import { avSessionBridge } from './AvSessionBridge';
import { streamUriResolver } from '../repository/StreamUriResolver';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'PlaybackLifecycle';

export class PlaybackLifecycle {
  /** 模块级持有：退出流程 Promise 不随 UIAbility 实例释放（关键）。 */
  private pendingShutdown: Promise<void> | undefined = undefined;
  private backgroundStarted: boolean = false;

  /** 退后台第一道闸门：立即把节流窗口内的快照真正落盘。 */
  async flushOnBackground(): Promise<void> {
    try {
      await playbackController.flushPendingSave();
      hilog.info(DOMAIN, TAG, 'flushOnBackground done');
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.error(DOMAIN, TAG, 'flushOnBackground failed: %{public}s', e.message);
    }
  }

  /** onDestroy 同步调用；真正的 await 链在模块级 Promise 中执行。 */
  beginShutdown(context: common.Context): void {
    if (this.pendingShutdown !== undefined) {
      return; // 幂等，避免重复释放。
    }
    this.pendingShutdown = this.runShutdown(context);
  }

  /** 当前退出 Promise（供诊断/测试等待，不在 UI 中使用）。 */
  shutdownPromise(): Promise<void> | undefined {
    return this.pendingShutdown;
  }

  private async runShutdown(context: common.Context): Promise<void> {
    await this.startKeepAlive(context);
    try {
      // 顺序红线：flushPendingSave → playbackCore.release（PlaybackController.shutdown 内已保证）。
      await playbackController.shutdown(context);
      hilog.info(DOMAIN, TAG, 'shutdown: flush completed before core release');
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.error(DOMAIN, TAG, 'shutdown failed: %{public}s', e.message);
    }
    try {
      await streamUriResolver.stop();
      await avSessionBridge.destroy();
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.error(DOMAIN, TAG, 'release resources failed: %{public}s', e.message);
    }
    await this.stopKeepAlive(context);
  }

  /** 持续任务保活：让异步落盘链有执行窗口，进程不被立即终止。 */
  private async startKeepAlive(context: common.Context): Promise<void> {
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
        context, backgroundTaskManager.BackgroundMode.AUDIO, agent
      );
      this.backgroundStarted = true;
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.warn(DOMAIN, TAG, 'startKeepAlive failed: %{public}s', e.message);
    }
  }

  private async stopKeepAlive(context: common.Context): Promise<void> {
    if (!this.backgroundStarted) {
      return;
    }
    try {
      await backgroundTaskManager.stopBackgroundRunning(context);
      this.backgroundStarted = false;
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.warn(DOMAIN, TAG, 'stopKeepAlive failed: %{public}s', e.message);
    }
  }
}

/** 应用级单例：生命周期独立于 UIAbility 实例，是"Promise 不被取消"方案的核心。 */
export const playbackLifecycle: PlaybackLifecycle = new PlaybackLifecycle();
