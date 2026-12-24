// 职责：XC-03 六态的"逐页"统一挂载点（BUG-20261221-112）。
// 各页面只在内容列顶部挂一条 GlobalStateBanner，页面自身的内容列表始终保留：
// 无网/失败/权限被拒/加载/空态都只渲染提示条，不清空已缓存内容、不展示骨架残留。
// 状态优先级与文案统一由 common/PageState.ets 决定（单一事实源，XC-01 文案一致）。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import { common } from '@kit.AbilityKit';
import { networkMonitor } from '../services/NetworkMonitor';
import { PageState, PageStateView, stateView } from '../common/PageState';
import { StatePlaceholder } from './StatePlaceholder';
import { openAppSettings } from '../services/AppSettingsNavigator';

@ComponentV2
export struct GlobalStateBanner {
  /** 页面当前已缓存/已加载的内容条数（用于无网态"已缓存 N 项"与空态判定）。 */
  @Param cachedCount: number = 0;
  @Param emptyGuide: string = '';
  @Param errorCode: string = '';
  @Param permissionDenied: boolean = false;
  @Param loading: boolean = false;
  @Event onRetry: () => void = (): void => {};
  private context: common.Context = getContext() as common.Context;

  private viewOf(): PageStateView {
    if (this.permissionDenied) {
      return stateView(PageState.PERMISSION_DENIED, '', this.cachedCount);
    }
    if (this.errorCode.length > 0) {
      return stateView(PageState.FAILED, this.errorCode, this.cachedCount);
    }
    if (networkMonitor.isOffline()) {
      return stateView(PageState.OFFLINE, '', this.cachedCount);
    }
    if (this.loading) {
      return stateView(PageState.LOADING, '', this.cachedCount);
    }
    if (this.cachedCount === 0 && this.emptyGuide.length > 0) {
      return stateView(PageState.EMPTY, '', 0, this.emptyGuide);
    }
    return stateView(PageState.CONTENT, '', this.cachedCount);
  }

  build() {
    StatePlaceholder({
      view: this.viewOf(),
      onRetry: (): void => { this.onRetry(); },
      onAction: (): void => { openAppSettings(this.context); }
    })
  }
}

/*
 * 自测示例（静态推演，逐页核查用）：
 * 1) cachedCount=12, networkMonitor.online=false → OFFLINE 提示"已展示缓存内容 12 项"，
 *    页面列表不清空（Banner 只是内容列顶部的一条占位）。
 * 2) permissionDenied=true → PERMISSION_DENIED + "去设置" → openAppSettings（不弹系统框）。
 * 3) errorCode='E-SCAN-001' → FAILED 中文"部分目录读取失败，已保留上次曲库" + 重试。
 * 4) cachedCount=0, emptyGuide='暂无歌单' → EMPTY 文案 + 引导，无骨架残留。
 * 5) loading=true → LOADING 指示；超时由页面置 errorCode 转 FAILED（PRD 6.2 加载态口径）。
 */
