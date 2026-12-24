// 关于页（V2）：版本基线说明、契约/变更单、迁移标记、能力边界与待验证项。
// 不写死版本号：版本以 docs/00-versions.md 为准；本机无 DevEco，不声称已编译/真机验证。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import router from '@ohos.router';
import { MigrationFlags } from '../model/SettingsState';
import { settingsStore as settingsPersistence } from '../services/store/SettingsStore';
import { noopEffectEngine, V4A_NOT_SUPPORTED_TEXT } from '../playback/AudioEffectEngine';
import { GlobalStateBanner } from '../components/GlobalStateBanner';

@Entry
@ComponentV2
struct AboutPage {
  @Local flagsText: string = '未读取';

  aboutToAppear(): void {
    settingsPersistence.loadMigrationFlags().then((flags: MigrationFlags): void => {
      this.flagsText = `effectEnhancedV348=${flags.effectEnhancedV348} / ` +
        `fixedThemeV349=${flags.fixedThemeV349} / lyricSourceSearchV387=${flags.lyricSourceSearchV387}`;
    }).catch((): void => {});
  }

  build() {
    Scroll() {
      Column() {
        // XC-03：关于页为静态内容，只挂无网/失败/权限被拒提示条。
        GlobalStateBanner({ cachedCount: 1 })
        Row() {
          Text('关于 NasMusic 鸿蒙端').fontSize(18).fontWeight(FontWeight.Bold).layoutWeight(1)
          Text('返回').fontSize(13).fontColor('#FF0A59F7').onClick(() => { router.back(); })
        }.width('100%')

        Text('基线：安卓最终版 + 三事实源 + CC-01 + CC-02').fontSize(13)
          .width('100%').margin({ top: 14 })
        Text('技术栈：ArkTS 严格静态类型 / ArkUI 声明式 / Stage 模型 / V2 状态管理 / 一多部署')
          .fontSize(12).fontColor('#FF666666').width('100%').margin({ top: 8 })
        Text(`一次性迁移标记：${this.flagsText}`).fontSize(12)
          .fontColor('#FF666666').width('100%').margin({ top: 8 })
        Text(`音效档位：${noopEffectEngine.availability().equalizer ? 'DSP' : 'Noop 保底（配置层全量可用）'}`)
          .fontSize(12).fontColor('#FF666666').width('100%').margin({ top: 8 })
        Text(V4A_NOT_SUPPORTED_TEXT).fontSize(12).fontColor('#FF666666').width('100%').margin({ top: 8 })

        Text('能力边界与待验证项').fontSize(14).fontWeight(FontWeight.Medium)
          .width('100%').margin({ top: 18 })
        Text('· 本机无 DevEco SDK / 真机 / 真实 NAS，全部代码仅静态自查，未编译、未真机验证。')
          .fontSize(12).fontColor('#FF888888').width('100%').margin({ top: 6 })
        Text('· HAP 构建、p7b Profile 签名、AppGallery 上架材料需由用户环境完成。')
          .fontSize(12).fontColor('#FF888888').width('100%').margin({ top: 4 })
        Text('· SMB2 纯 ArkTS 最小子集、WebDAV method override、DSP 还原度、媒体库登记等列真机待验。')
          .fontSize(12).fontColor('#FF888888').width('100%').margin({ top: 4 })
        Text('· 版本与 SDK 基线详见 docs/00-versions.md；契约见 docs/prd.md 与差异对照表。')
          .fontSize(12).fontColor('#FF888888').width('100%').margin({ top: 4 })
      }.width('100%').padding(16).alignItems(HorizontalAlign.Start)
    }.width('100%').height('100%').backgroundColor('#FFFFFFFF')
  }
}
