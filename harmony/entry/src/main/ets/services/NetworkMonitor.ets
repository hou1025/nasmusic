// 职责：网络可用性监听（PRD 6.2「无网」态、XC-03 / BUG-20261221-112）。
// 口径：无网时状态仓只翻 online=false，绝不触发任何清空列表 / 重新扫描 / 清缓存动作；
// 页面据此保留已缓存内容、禁用在线操作并展示"网络不可用"提示条。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查；netConnection 事件签名需真机核对）。

import { connection } from '@kit.NetworkKit';
import { BusinessError } from '@kit.BasicServicesKit';
import { hilog } from '@kit.PerformanceAnalysisKit';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'NetworkMonitor';

@ObservedV2
export class NetworkMonitor {
  /** 默认 true：未知时按在线处理，避免冷启动瞬间误判为无网而挡住本地内容。 */
  @Trace online: boolean = true;
  private netConnection: connection.NetConnection | undefined = undefined;
  private registered: boolean = false;

  /** 在 EntryAbility.bootstrap 中注入（只注册一次），并同步一次当前默认网络。 */
  attachContext(): void {
    this.refresh();
    if (this.registered) {
      return;
    }
    try {
      const net: connection.NetConnection = connection.createNetConnection();
      net.on('netAvailable', (): void => {
        this.online = true;
        hilog.info(DOMAIN, TAG, 'netAvailable → online');
      });
      net.on('netLost', (): void => {
        this.online = false;
        hilog.info(DOMAIN, TAG, 'netLost → offline, cached content kept');
      });
      net.register((error: BusinessError): void => {
        if (error.code !== 0) {
          hilog.warn(DOMAIN, TAG, 'netConnection register failed: %{public}d', error.code);
        } else {
          this.registered = true;
        }
      });
      this.netConnection = net;
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.warn(DOMAIN, TAG, 'createNetConnection failed: %{public}s', e.message);
    }
  }

  /** 立即同步一次默认网络状态；失败保持当前值，不误清缓存。 */
  refresh(): void {
    connection.hasDefaultNet().then((has: boolean): void => {
      this.online = has;
    }).catch((error: BusinessError): void => {
      hilog.warn(DOMAIN, TAG, 'hasDefaultNet failed: %{public}s', error.message);
    });
  }

  /** 是否无网（页面用它判定 OFFLINE 态与在线操作禁用）。 */
  isOffline(): boolean {
    return !this.online;
  }

  dispose(): void {
    if (this.netConnection !== undefined && this.registered) {
      try {
        this.netConnection.unregister((error: BusinessError): void => {
          if (error.code !== 0) {
            hilog.warn(DOMAIN, TAG, 'unregister failed: %{public}d', error.code);
          }
        });
      } catch (error) {
        const e: BusinessError = error as BusinessError;
        hilog.warn(DOMAIN, TAG, 'unregister exception: %{public}s', e.message);
      }
    }
    this.netConnection = undefined;
    this.registered = false;
  }
}

/** 应用级单例，供 @ComponentV2 页面直接读 @Trace 字段（V2 观察驱动，无需轮询）。 */
export const networkMonitor: NetworkMonitor = new NetworkMonitor();

/*
 * 自测示例（静态推演 / 真机 RT-01 复核）：
 * 1) 联网 → 在线搜索/音源扫描正常；netLost → networkMonitor.online=false，
 *    SearchOverlay 仍渲染 localResults/libraryResults/上次 onlineResults，顶部"网络不可用"，
 *    在线点播与音源胶囊点击走 allowOnlineAction() 守卫（不发起请求）。
 * 2) netAvailable → online=true，提示条消失，无需手动清空或重拉列表。
 * 3) hasDefaultNet 抛错 → 保留当前值，不清空任何缓存内容。
 */
