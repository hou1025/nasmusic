// 职责：设置状态仓（V2）——UI 读写设置的唯一入口（SET-01~10）。
// 文件名按派工单为 SettingsStore.ets，但导出类名用 AppSettingsStore 以避免与
// services/store/SettingsStore.ets 的持久化类 SettingsStore 同名冲突。
// MVVM 单向数据流：UI 读 @Trace 状态、调 intent；intent 内部调用持久化并 await flush 后再更新状态。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import { SettingsState, defaultSettingsState } from '../model/SettingsState';
import { settingsStore as settingsPersistence } from '../services/store/SettingsStore';

@ObservedV2
export class AppSettingsStore {
  @Trace settings: SettingsState = defaultSettingsState();
  @Trace loading: boolean = false;

  /** 冷启动加载设置（含一次性迁移，迁移在持久化层 await flush 完成）。 */
  async intentLoad(): Promise<void> {
    this.loading = true;
    try {
      this.settings = await settingsPersistence.load();
    } finally {
      this.loading = false;
    }
  }

  /** 应用一份完整设置快照：先持久化落盘，再整体替换 @Trace 状态。 */
  async intentApplyAll(next: SettingsState): Promise<void> {
    await settingsPersistence.saveAll(next);
    this.settings = next;
  }

  /** 更新单个字段并落盘（泛型 intent，调用方传入完整新值）。 */
  async intentSetBoolean(key: string, value: boolean): Promise<void> {
    await settingsPersistence.setBoolean(key, value);
    this.settings = await settingsPersistence.load();
  }

  async intentSetNumber(key: string, value: number): Promise<void> {
    await settingsPersistence.setNumber(key, value);
    this.settings = await settingsPersistence.load();
  }

  async intentSetString(key: string, value: string): Promise<void> {
    await settingsPersistence.setString(key, value);
    this.settings = await settingsPersistence.load();
  }

  /** 定时时段（SET-01）。 */
  async intentSetScheduleHours(start: number, end: number): Promise<void> {
    await settingsPersistence.setScheduleHours(start, end);
    this.settings = await settingsPersistence.load();
  }

  /** 排除文件夹增删（SRC-10）。 */
  async intentAddExcludedFolder(rule: string): Promise<void> {
    await settingsPersistence.addExcludedFolder(rule);
    this.settings = await settingsPersistence.load();
  }

  async intentRemoveExcludedFolder(rule: string): Promise<void> {
    await settingsPersistence.removeExcludedFolder(rule);
    this.settings = await settingsPersistence.load();
  }

  /** 恢复音效默认（FX-10）。 */
  async intentResetSoundEffect(): Promise<void> {
    await settingsPersistence.resetSoundEffect();
    this.settings = await settingsPersistence.load();
  }
}

/** 全局单例。 */
export const appSettingsStore: AppSettingsStore = new AppSettingsStore();
