// 职责：PRD 6.2 六态统一占位视图（XC-03 / BUG-20261221-112 的逐页呈现载体）。
// 逐页复用：空态给引导按钮、加载给指示、失败给中文文案+重试、
// 无网给"网络不可用"+保留缓存说明、权限被拒给"去设置"引导（不反复弹系统权限框）。
// 无网且已有缓存时本组件只渲染顶部提示条，不覆盖页面内容列表（shouldKeepCached 口径）。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import { PageState, PageStateView, stateView, shouldKeepCached } from '../common/PageState';

@ComponentV2
export struct StatePlaceholder {
  @Param view: PageStateView = stateView(PageState.CONTENT, '', 0);
  /** 空态引导按钮文案，例如"去添加音源"；为空则不显示按钮。 */
  @Param guideLabel: string = '';
  @Event onRetry: () => void = (): void => {};
  /** 引导按钮回调：去设置 / 去添加音源 / 去授权。 */
  @Event onAction: () => void = (): void => {};

  build() {
    Column() {
      if (this.view.state === PageState.LOADING) {
        Row() {
          LoadingProgress().width(20).height(20)
          Text(this.view.message).fontSize(12).fontColor('#FF999999').margin({ left: 8 })
        }.width('100%').padding(12)
      } else if (this.view.state === PageState.FAILED ||
        this.view.state === PageState.OFFLINE ||
        this.view.state === PageState.PERMISSION_DENIED ||
        this.view.state === PageState.EMPTY) {
        Column() {
          Text(this.view.message).fontSize(13).fontColor('#FF666666').width('100%')
          if (shouldKeepCached(this.view.state, this.view.cachedCount > 0)) {
            Text('已缓存内容仍可展示，在线操作已禁用').fontSize(11)
              .fontColor('#FF999999').width('100%').margin({ top: 4 })
          }
          Row({ space: 12 }) {
            if (this.view.retryLabel.length > 0) {
              Button(this.view.retryLabel).onClick(() => { this.onRetry(); })
            }
            if (this.view.actionLabel.length > 0 || this.guideLabel.length > 0) {
              // 权限被拒态优先展示"去设置"（view.actionLabel），空态用页面自定引导文案。
              Button(this.view.actionLabel.length > 0 ? this.view.actionLabel : this.guideLabel)
                .onClick(() => { this.onAction(); })
            }
          }.width('100%').margin({ top: 8 })
        }.width('100%').padding(12).alignItems(HorizontalAlign.Start)
      }
    }.width('100%')
  }
}

/*
 * 自测示例（静态推演，供 Q1 的 XC-03 逐页核查）：
 * 1) stateView(FAILED,'E-NET-003',0) → 中文"连接超时，请检查网络与服务器是否在线" + 重试按钮。
 * 2) stateView(OFFLINE,'',12) → "网络不可用，已展示缓存内容 12 项；在线操作已禁用" +
 *    "已缓存内容仍可展示"副文案；shouldKeepCached=true，页面列表不清空。
 * 3) stateView(PERMISSION_DENIED,'',0) → 权限中文文案 + "去设置"按钮 → openAppSettings。
 * 4) stateView(EMPTY,'',0,'去添加音源') → 空态文案 + 引导按钮，不展示骨架残留。
 */
