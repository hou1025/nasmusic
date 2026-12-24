// 职责：权限被拒后的「去设置」引导（PRD 6.2 权限被拒态、SEC-04、DC-12 / BUG-20261221-114）。
// 口径：只在用户显式点击"去设置"时拉起系统设置的应用详情页；不自动弹系统权限框，
// 不反复调用 requestPermissionsFromUser（与 TC-SEC-04-B「被拒不反复弹框」一致）。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查；设置应用包名/Ability 名需真机核对）。

import { Want, common } from '@kit.AbilityKit';
import { BusinessError } from '@kit.BasicServicesKit';
import { hilog } from '@kit.PerformanceAnalysisKit';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'AppSettingsNavigator';

/** 与 04-团长裁决变更单.md 第 2 条一致：正式采用的 bundleName。 */
export const APP_BUNDLE_NAME: string = 'com.nasmusic.harmony';

/** 系统设置应用详情页的拉起参数（真机待验：不同 ROM 的 abilityName 可能不同）。 */
const SETTINGS_BUNDLE: string = 'com.huawei.hmos.settings';
const SETTINGS_ABILITY: string = 'com.huawei.hmos.settings.MainAbility';
const SETTINGS_URI: string = 'application_info_entry';

/**
 * 打开本应用的系统设置详情页，供用户在被拒后手动授予权限。
 * 失败只写诊断日志，不静默吞掉也不弹系统权限框；调用方保留被拒引导文案。
 */
export function openAppSettings(context: common.Context): void {
  try {
    const want: Want = {
      bundleName: SETTINGS_BUNDLE,
      abilityName: SETTINGS_ABILITY,
      uri: SETTINGS_URI,
      parameters: { pushParams: APP_BUNDLE_NAME }
    };
    const abilityContext: common.UIAbilityContext = context as common.UIAbilityContext;
    abilityContext.startAbility(want).catch((error: BusinessError): void => {
      hilog.error(DOMAIN, TAG, 'openAppSettings failed: %{public}s', error.message);
    });
  } catch (error) {
    const e: BusinessError = error as BusinessError;
    hilog.error(DOMAIN, TAG, 'openAppSettings exception: %{public}s', e.message);
  }
}

/*
 * 自测示例（静态推演 / 真机 RT-15 复核）：
 * 1) DC-12 删除源文件被拒 → 页面展示 messageFor(E-PERM-002) + "去设置"按钮
 *    → openAppSettings(context) → 系统设置应用详情页 → 用户开启后返回，onPageShow 重检。
 * 2) TC-SEC-04-A/B READ_MEDIA 被拒 → Index 展示 PERMISSION_DENIED 态 + "去设置"，
 *    permissionAsked 守卫保证不反复弹系统权限框；从设置返回后 onPageShow 重新检查。
 */
