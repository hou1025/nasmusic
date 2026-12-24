// 应用入口 Ability（第三批-D 收尾）：注入 Context、装配内核/状态仓/服务、闭合所有接线点。
// BUG-20261221-101 修复：onBackground → playbackLifecycle.flushOnBackground()（第一道落盘闸门）；
// onDestroy → playbackLifecycle.beginShutdown(this.context)（模块级单例强持有 Promise +
// AUDIO 持续任务保活，await flushPendingSave() 完成后再 await playbackCore.release()），
// 不再调用旧 PlaybackService 的同步 fire-and-forget release。
// 权限：READ_MEDIA 已在 module.json5 最小声明，运行时申请放到 Index 页面首次进入时（不绕过系统弹窗）。
// AVSession：setCommandTarget + activate + 由 AppPlaybackObserver 同步元数据/状态。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import { AbilityConstant, UIAbility, Want, common } from '@kit.AbilityKit';
import { window } from '@kit.ArkUI';
import { BusinessError } from '@kit.BasicServicesKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { musicLibrary } from '../services/MusicLibrary';
import { settingsStore as settingsPersistence } from '../services/store/SettingsStore';
import { rdbDatabase } from '../services/store/RdbDatabase';
import { appSettingsStore } from '../state/SettingsStore';
import { playbackStore } from '../state/PlaybackStore';
import { libraryStore } from '../state/LibraryStore';
import { searchStore } from '../state/SearchStore';
import { playbackCore } from '../playback/PlaybackCore';
import { playbackController } from '../playback/PlaybackController';
import { playbackLifecycle } from '../playback/PlaybackLifecycle';
import { avSessionBridge } from '../playback/AvSessionBridge';
import { noopEffectEngine } from '../playback/AudioEffectEngine';
import { appPlaybackObserver, appAvCommandTarget } from '../playback/AppPlaybackObserver';
import { streamUriResolver } from '../repository/StreamUriResolver';
import { coverFetcher } from '../repository/CoverFetcher';
import { downloadRepository } from '../repository/DownloadRepository';
import { onlineKeyStore } from '../services/online/OnlineKeyStore';
import { networkMonitor } from '../services/NetworkMonitor';
import { documentFolderPicker } from '../services/DocumentFolderPicker';
import { sourceFileDeleter } from '../services/SourceFileDeleter';
import { Song } from '../model/Song';
import { Routes } from '../common/Routes';
import { messageFor, ErrorCodes } from '../services/ErrorMapper';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'EntryAbility';

export default class EntryAbility extends UIAbility {
  onCreate(want: Want, launchParam: AbilityConstant.LaunchParam): void {
    hilog.info(DOMAIN, TAG, 'onCreate');
    this.bootstrap().catch((error: BusinessError): void => {
      hilog.error(DOMAIN, TAG, 'bootstrap failed: %{public}s', error.message);
    });
  }

  /** 装配顺序：Context → 持久化 → 设置 → 内核 → 状态仓/编排 → AVSession/代理 → 恢复播放。 */
  private async bootstrap(): Promise<void> {
    const context: common.Context = this.context;
    musicLibrary.attachContext(context);
    settingsPersistence.attachContext(context);
    // BUG-20261221-110：init 纳入 await 链，保证 getRdbStore/建表完成后才进入
    // libraryStore.intentLoad 与 restorePlayback 的 songsByIds，杜绝 requireStore() 竞态。
    try {
      await rdbDatabase.init(context);
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.error(DOMAIN, TAG, 'rdb init failed: %{public}s', e.message);
      // 初始化失败时给出可感知的中文文案，不静默继续到必然抛错的查询。
      playbackStore.setErrorMessage(messageFor(ErrorCodes.SCAN_ABNORMAL));
    }
    onlineKeyStore.attachContext(context);
    searchStore.attachContext(context);
    coverFetcher.attachContext(context);
    downloadRepository.attachContext(context);
    // XC-03 无网态 / DC-01 目录授权 / DC-12 删除授权：Context 注入（不改权限申请时机）。
    networkMonitor.attachContext();
    documentFolderPicker.attachContext(context);
    sourceFileDeleter.attachContext(context);
    await appSettingsStore.intentLoad();
    playbackStore.bindSettings(appSettingsStore.settings);
    await libraryStore.intentLoad();
    // DC-01：重启后复用已持久化授权，递归读授权目录音频（失败只记日志，不拖垮 bootstrap）。
    try {
      await documentFolderPicker.rescanPersisted();
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.warn(DOMAIN, TAG, 'rescanPersisted failed: %{public}s', e.message);
    }

    playbackCore.attachContext(context);
    playbackCore.attachEffectEngine(noopEffectEngine);
    playbackCore.setObserver(appPlaybackObserver);
    // 音效配置注入（替代第二批硬编码 OFF/0）。
    playbackCore.setEffectConfig(appSettingsStore.settings.soundMode,
      appSettingsStore.settings.viperModules);

    await playbackController.init(context);
    // FNOS token/sourceId → 启动本地代理 → 返回 127.0.0.1 URL（闭合 bindUriResolver 零调用点）。
    streamUriResolver.bindToController();

    avSessionBridge.attachContext(context);
    avSessionBridge.setCommandTarget(appAvCommandTarget);
    await avSessionBridge.activate();

    // BUG-20261221-110：恢复播放加 try/catch 兜底，songsByIds 失败不拖垮整个 bootstrap。
    const restore: boolean = appSettingsStore.settings.restorePlayback;
    try {
      await playbackController.restorePlayback(restore, (ids: string[]): Promise<Song[]> => {
        return rdbDatabase.songsByIds(ids);
      });
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.error(DOMAIN, TAG, 'restorePlayback failed: %{public}s', e.message);
    }
    hilog.info(DOMAIN, TAG, 'bootstrap done');
  }

  onWindowStageCreate(windowStage: window.WindowStage): void {
    hilog.info(DOMAIN, TAG, 'onWindowStageCreate');
    windowStage.loadContent(Routes.INDEX, (err: BusinessError) => {
      if (err.code !== 0) {
        hilog.error(DOMAIN, TAG, 'loadContent failed: %{public}d %{public}s', err.code, err.message);
      }
    });
  }

  onForeground(): void {
    hilog.info(DOMAIN, TAG, 'onForeground');
  }

  onBackground(): void {
    hilog.info(DOMAIN, TAG, 'onBackground');
    // 第一道落盘闸门：退后台即 await flushPendingSave()，不依赖退出时机与 1s 节流 timer。
    playbackLifecycle.flushOnBackground().catch((): void => {
      hilog.warn(DOMAIN, TAG, 'flushOnBackground rejected');
    });
  }

  onWindowStageDestroy(): void {
    hilog.info(DOMAIN, TAG, 'onWindowStageDestroy');
  }

  onDestroy(): void {
    hilog.info(DOMAIN, TAG, 'onDestroy');
    networkMonitor.dispose();
    // 第二道闸门：同步触发，真正 await 链由模块级单例持有 + 持续任务保活，
    // 顺序为 await flushPendingSave() → await playbackCore.release()（绝不重蹈安卓 BUG-01）。
    playbackLifecycle.beginShutdown(this.context);
  }
}
