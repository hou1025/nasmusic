// 设置页（V2）：主题/定时时段/缓存/播放记忆/自动扫描/歌词偏移/最短时长/排除文件夹/
// 下载目录/色源/在线音源 key 与本机服务地址（SET-01~11、SRC-09/10）。
// 每次写经 appSettingsStore.intent* → SettingsStore.await flush()，避免安卓 BUG-01。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import router from '@ohos.router';
import promptAction from '@ohos.promptAction';
import { appSettingsStore } from '../state/SettingsStore';
import { onlineKeyStore } from '../services/online/OnlineKeyStore';
import { coverFetcher } from '../repository/CoverFetcher';
import { playbackStore } from '../state/PlaybackStore';
import { sleepTimer } from '../services/SleepTimer';
import { WebSourceKey, sourceDisplayName } from '../model/OnlineTrack';
import { searchStore } from '../state/SearchStore';
import { clampScheduleHours } from '../model/SettingsState';
import { GlobalStateBanner } from '../components/GlobalStateBanner';

const WHITELIST_KEYS: WebSourceKey[] = [
  WebSourceKey.NETEASE, WebSourceKey.KUWO, WebSourceKey.QQ, WebSourceKey.MUSICDL
];

@Entry
@ComponentV2
struct SettingsPage {
  @Local enabledKeys: WebSourceKey[] = [];
  @Local serviceUrl: string = '';
  @Local newFolderRule: string = '';
  @Local sleepMinutes: string = '10';

  aboutToAppear(): void {
    this.reloadKeys();
  }

  private async reloadKeys(): Promise<void> {
    this.enabledKeys = await onlineKeyStore.enabledKeys();
    this.serviceUrl = await onlineKeyStore.serviceUrl();
  }

  private toast(message: string): void {
    promptAction.showToast({ message: message, duration: 2200 });
  }

  @Builder
  switchRow(label: string, value: boolean, key: string) {
    Row() {
      Text(label).fontSize(14).layoutWeight(1)
      Toggle({ type: ToggleType.Switch, isOn: value })
        .onChange((isOn: boolean) => { appSettingsStore.intentSetBoolean(key, isOn); })
    }.width('100%').padding({ left: 12, right: 12, top: 8, bottom: 8 })
  }

  build() {
    Scroll() {
      Column() {
        // XC-03：设置项恒存在，只挂无网/失败/权限被拒不覆盖内容列表。
        GlobalStateBanner({ cachedCount: 1, onRetry: (): void => { this.reloadKeys(); } })
        Row() {
          Text('设置').fontSize(18).fontWeight(FontWeight.Bold).layoutWeight(1)
          Text('返回').fontSize(13).fontColor('#FF0A59F7').onClick(() => { router.back(); })
        }.width('100%')

        this.switchRow('深色模式', appSettingsStore.settings.darkMode, 'dark_mode')
        this.switchRow('播放记忆（恢复播放）', appSettingsStore.settings.restorePlayback, 'restore_playback')
        this.switchRow('启动时自动扫描', appSettingsStore.settings.autoScanOnStart, 'auto_scan')
        this.switchRow('自动下载歌词', appSettingsStore.settings.autoDownloadLyrics, 'auto_download_lyrics')
        this.switchRow('自动下载封面', appSettingsStore.settings.autoDownloadCover, 'auto_download_cover')
        this.switchRow('封面取色', appSettingsStore.settings.artworkTint, 'artwork_tint')
        this.switchRow('水波纹', appSettingsStore.settings.waterRipple, 'water_ripple')

        Text('定时时段（0~24 时）').fontSize(13).fontColor('#FF666666')
          .width('100%').margin({ top: 12 }).padding({ left: 12 })
        Row() {
          Text(`${appSettingsStore.settings.scheduleStartHour}:00 - ${appSettingsStore.settings.scheduleEndHour}:00`)
            .fontSize(13).layoutWeight(1)
          Button('轮转').onClick(() => {
            const hours: number[] = clampScheduleHours(
              appSettingsStore.settings.scheduleStartHour + 1,
              appSettingsStore.settings.scheduleEndHour
            );
            appSettingsStore.intentSetScheduleHours(hours[0], hours[1]);
          })
        }.width('100%').padding(12)

        Text('缓存上限（MB）').fontSize(13).fontColor('#FF666666').width('100%').padding({ left: 12 })
        Slider({ value: appSettingsStore.settings.cacheLimitMb, min: 64, max: 2048, step: 64 })
          .width('100%')
          .onChange((value: number): void => { appSettingsStore.intentSetNumber('cache_limit_mb', value); })
        Button('清理封面缓存（保留当前播放）').width('100%').margin({ top: 6 })
          .onClick(async (): Promise<void> => {
            const removed: number = await coverFetcher.clearCache(playbackStore.currentSong);
            this.toast(`已清理 ${removed} 个缓存文件`);
          })

        Text('歌词偏移 / 最短时长').fontSize(13).fontColor('#FF666666')
          .width('100%').margin({ top: 12 }).padding({ left: 12 })
        Row() {
          Text(`offset ${appSettingsStore.settings.lyricsOffsetMs}ms`).fontSize(13).layoutWeight(1)
          Text(`≥${appSettingsStore.settings.minDurationSec}s`).fontSize(13)
        }.width('100%').padding(12)

        Text('排除文件夹规则').fontSize(13).fontColor('#FF666666')
          .width('100%').margin({ top: 12 }).padding({ left: 12 })
        Flex({ wrap: FlexWrap.Wrap }) {
          ForEach(appSettingsStore.settings.excludedFolders, (rule: string) => {
            Text(`${rule} ×`).fontSize(12).padding(8).backgroundColor('#FFF2F2F2')
              .borderRadius(12).margin({ right: 6, bottom: 6 })
              .onClick(() => { appSettingsStore.intentRemoveExcludedFolder(rule); })
          }, (rule: string): string => rule)
        }.width('100%').padding({ left: 12, right: 12 })
        Row() {
          TextInput({ placeholder: '新增排除规则', text: this.newFolderRule }).layoutWeight(1).height(38)
            .onChange((value: string): void => { this.newFolderRule = value; })
          Text('添加').fontSize(13).fontColor('#FF0A59F7').margin({ left: 8 })
            .onClick(() => {
              appSettingsStore.intentAddExcludedFolder(this.newFolderRule);
              this.newFolderRule = '';
            })
        }.width('100%').padding(12)

        Text('下载目录').fontSize(13).fontColor('#FF666666').width('100%').padding({ left: 12 })
        Text(appSettingsStore.settings.downloadFolder).fontSize(13).width('100%').padding(12)

        Text('睡眠定时（分钟）').fontSize(13).fontColor('#FF666666')
          .width('100%').margin({ top: 12 }).padding({ left: 12 })
        Row() {
          TextInput({ placeholder: '分钟', text: this.sleepMinutes }).layoutWeight(1).height(38)
            .onChange((value: string): void => { this.sleepMinutes = value; })
          Text('启动').fontSize(13).fontColor('#FF0A59F7').margin({ left: 8 })
            .onClick(() => {
              const minutes: number = Number.parseInt(this.sleepMinutes, 10);
              sleepTimer.start(Number.isNaN(minutes) ? 0 : minutes);
            })
          Text('取消').fontSize(13).fontColor('#FF666666').margin({ left: 8 })
            .onClick(() => { sleepTimer.cancel(); })
        }.width('100%').padding(12)
        Text(`当前：${sleepTimer.label()}`).fontSize(12).fontColor('#FF999999').width('100%').padding({ left: 12 })

        Text('在线音源 key（白名单过滤、至少保留一个）').fontSize(13)
          .fontColor('#FF666666').width('100%').margin({ top: 12 }).padding({ left: 12 })
        Flex({ wrap: FlexWrap.Wrap }) {
          ForEach(WHITELIST_KEYS, (key: WebSourceKey) => {
            Text(`${this.enabledKeys.indexOf(key) >= 0 ? '✓ ' : ''}${sourceDisplayName(key)}`)
              .fontSize(12).padding({ left: 10, right: 10, top: 6, bottom: 6 })
              .backgroundColor('#FFF2F2F2').borderRadius(14).margin({ right: 6, bottom: 6 })
              .onClick(async (): Promise<void> => {
                this.enabledKeys = await onlineKeyStore.toggle(key, this.enabledKeys.indexOf(key) < 0);
                searchStore.clearResults();
              })
          }, (key: WebSourceKey): string => key)
        }.width('100%').padding({ left: 12, right: 12 })

        Text('本机音源服务地址').fontSize(13).fontColor('#FF666666')
          .width('100%').margin({ top: 12 }).padding({ left: 12 })
        Row() {
          TextInput({ placeholder: 'http://127.0.0.1:5000', text: this.serviceUrl }).layoutWeight(1).height(38)
            .onChange((value: string): void => { this.serviceUrl = value; })
          Text('保存').fontSize(13).fontColor('#FF0A59F7').margin({ left: 8 })
            .onClick(async (): Promise<void> => {
              await onlineKeyStore.setServiceUrl(this.serviceUrl);
              this.toast('服务地址已保存，将触发重搜');
            })
          Text('默认').fontSize(13).fontColor('#FF666666').margin({ left: 8 })
            .onClick(async (): Promise<void> => {
              await onlineKeyStore.resetServiceUrl();
              this.serviceUrl = await onlineKeyStore.serviceUrl();
            })
        }.width('100%').padding(12)
      }.width('100%').padding({ left: 4, right: 4 }).alignItems(HorizontalAlign.Start)
    }.width('100%').height('100%').backgroundColor('#FFFFFFFF')
  }
}
