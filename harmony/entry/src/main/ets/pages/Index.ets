// 主页面（V2）：发现 / 歌曲 / 音源 / 歌单 / 我的 五个 Tab，歌曲页内含 UI-03 五子 Tab
// （歌曲/专辑/歌手/文件夹/收藏），底部常驻播放控制条。
// 第三批改造要点：
//   1) 取消原 300ms setInterval 轮询，直接读 PlaybackStore 的 @Trace 字段（V2 观察驱动）；
//   2) UI 只调 Store.intent* / repository，不直接改服务对象（MVVM 单向流）；
//   3) 权限最小化：READ_MEDIA 运行时申请、拒绝后给引导不反复弹框（TC-SEC-04-A/B）；
//   4) 错误文案统一来自 ErrorMapper（XC-01），静默类不弹 Toast。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import router from '@ohos.router';
import promptAction from '@ohos.promptAction';
import { common, abilityAccessCtrl, bundleManager } from '@kit.AbilityKit';
import { BusinessError } from '@kit.BasicServicesKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { Song, SourceType, sourceLabel, emptySong } from '../model/Song';
import { NasSource, sourceSubtitle } from '../model/NasSource';
import { musicLibrary } from '../services/MusicLibrary';
import { playbackStore } from '../state/PlaybackStore';
import { libraryStore } from '../state/LibraryStore';
import { appSettingsStore } from '../state/SettingsStore';
import { searchStore } from '../state/SearchStore';
import { nasScanner } from '../repository/NasScanner';
import { playlistRepository } from '../repository/PlaylistRepository';
import { Playlist } from '../model/Playlist';
import { SongList } from '../components/SongList';
import { PlayerBar } from '../components/PlayerBar';
import { Routes } from '../common/Routes';
import { messageFor, ErrorCodes } from '../services/ErrorMapper';
import { compareByPinyin } from '../core/Pinyin';
import { networkMonitor } from '../services/NetworkMonitor';
import { PageState, PageStateView, stateView } from '../common/PageState';
import { StatePlaceholder } from '../components/StatePlaceholder';
import { openAppSettings } from '../services/AppSettingsNavigator';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'Index';

@Entry
@ComponentV2
struct Index {
  @Local currentTab: number = 1;
  @Local libraryTab: number = 0;
  @Local sources: NasSource[] = [];
  @Local playlists: Playlist[] = [];
  @Local loading: boolean = false;
  @Local permissionDenied: boolean = false;
  @Local permissionAsked: boolean = false;
  @Local pageError: string = '';
  @Local sourceFilter: string = 'ALL';
  private context: common.Context = getContext() as common.Context;

  aboutToAppear(): void {
    this.boot();
  }

  onPageShow(): void {
    // 从系统设置返回时重新检查权限，开启后自动扫描（不反复弹框）。
    networkMonitor.refresh();
    if (this.permissionDenied && hasReadMediaPermission(this.context)) {
      this.permissionDenied = false;
      this.scanLocal();
    }
  }

  /** PRD 6.2 返回键态：主 Tab 页返回键退出应用需二次确认。 */
  onBackPress(): boolean {
    try {
      promptAction.showDialog({
        title: '退出 NasMusic',
        message: '确定退出应用吗？后台播放会一并停止。',
        buttons: [
          { text: '继续播放', color: '#FF666666' },
          { text: '退出', color: '#FFFF4D4F' }
        ]
      }).then((result: promptAction.ShowDialogSuccessResponse): void => {
        if (result.index === 1) {
          const abilityContext: common.UIAbilityContext = this.context as common.UIAbilityContext;
          abilityContext.terminateSelf().catch((error: BusinessError): void => {
            hilog.warn(DOMAIN, TAG, 'terminateSelf failed: %{public}s', error.message);
          });
        }
      }).catch((error: BusinessError): void => {
        hilog.warn(DOMAIN, TAG, 'exit confirm failed: %{public}s', error.message);
      });
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.warn(DOMAIN, TAG, 'exit confirm exception: %{public}s', e.message);
    }
    return true;
  }

  /** XC-03：无网时保留已缓存曲库（不清空 libraryStore.songs），只挂提示条。 */
  private globalStateView(): PageStateView {
    if (networkMonitor.isOffline()) {
      return stateView(PageState.OFFLINE, '', libraryStore.songs.length);
    }
    return stateView(PageState.CONTENT, '', libraryStore.songs.length);
  }

  private toast(message: string): void {
    if (message.length > 0) {
      promptAction.showToast({ message: message, duration: 2500 });
    }
  }

  private async boot(): Promise<void> {
    this.loading = true;
    try {
      await appSettingsStore.intentLoad();
      await libraryStore.intentLoad();
      await searchStore.loadHistory();
      searchStore.attachContext(this.context);
      this.sources = await musicLibrary.listSources();
      this.playlists = await playlistRepository.all();
      this.permissionDenied = !hasReadMediaPermission(this.context);
      if (!this.permissionDenied) {
        await this.scanLocal();
      } else {
        this.requestMediaPermission();
      }
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      this.pageError = ErrorCodes.SCAN_ABNORMAL;
      hilog.error(DOMAIN, TAG, 'boot failed: %{public}s', e.message);
    } finally {
      this.loading = false;
    }
  }

  private async scanLocal(): Promise<void> {
    if (appSettingsStore.settings.autoScanOnStart) {
      await nasScanner.scanAll(this.sources);
    }
    this.sources = await musicLibrary.listSources();
  }

  /** 运行时申请：只在首次进入且未授权时弹一次，拒绝后走引导文案（TC-SEC-04-A/B）。 */
  private requestMediaPermission(): void {
    if (this.permissionAsked) {
      return;
    }
    this.permissionAsked = true;
    try {
      const manager: abilityAccessCtrl.AtManager = abilityAccessCtrl.createAtManager();
      manager.requestPermissionsFromUser(this.context, ['ohos.permission.READ_MEDIA'])
        .then((result): void => {
          const granted: boolean = result.authResults.length > 0 && result.authResults[0] === 0;
          this.permissionDenied = !granted;
          if (granted) {
            this.scanLocal();
          } else {
            this.toast(messageFor(ErrorCodes.PERM_READ_MEDIA));
          }
        })
        .catch((error: BusinessError): void => {
          hilog.error(DOMAIN, TAG, 'requestPermissionsFromUser failed: %{public}s', error.message);
        });
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.error(DOMAIN, TAG, 'requestMediaPermission exception: %{public}s', e.message);
    }
  }

  // ===== 播放意图 =====

  private playSongs(songs: Song[], index: number): void {
    playbackStore.intentSetQueue(songs, index, 0);
  }

  private toggleFavorite(song: Song): void {
    libraryStore.intentToggleFavorite(song.id).catch((): void => {
      this.toast(messageFor(ErrorCodes.UNKNOWN));
    });
  }

  private visibleSongs(): Song[] {
    const base: Song[] = libraryStore.visibleSongs();
    if (this.sourceFilter === 'ALL') {
      return base;
    }
    return base.filter((song: Song): boolean => song.sourceType === this.sourceFilter);
  }

  private favoriteIds(): string[] {
    return libraryStore.songs.filter((song: Song): boolean => song.isFavorite)
      .map((song: Song): string => song.id);
  }

  private filteredByLibraryTab(): Song[] {
    const all: Song[] = this.visibleSongs();
    switch (this.libraryTab) {
      case 1: // 专辑
        return all.slice().sort((a: Song, b: Song): number => compareByPinyin(a.album, b.album));
      case 2: // 歌手
        return all.slice().sort((a: Song, b: Song): number => compareByPinyin(a.artist, b.artist));
      case 3: // 文件夹
        return all.slice().sort((a: Song, b: Song): number => compareByPinyin(a.folder, b.folder));
      case 4: // 收藏
        return all.filter((song: Song): boolean => song.isFavorite);
      default:
        return all;
    }
  }

  // ===== 视图 =====

  @Builder
  discoverView() {
    Scroll() {
      Column() {
        Text('NasMusic · 鸿蒙端').fontSize(22).fontWeight(FontWeight.Bold).width('100%')
        Text('与安卓最终版功能对齐的统一曲库与音源协议。')
          .fontSize(13).fontColor('#FF666666').width('100%').margin({ top: 6, bottom: 16 })

        ForEach(
          [SourceType.LOCAL, SourceType.SMB, SourceType.WEBDAV, SourceType.FNOS, SourceType.ONLINE],
          (type: SourceType) => {
            Row() {
              Text(sourceLabel(type)).fontSize(14).layoutWeight(1)
              Text(libraryStore.countByType(type).toString()).fontSize(14).fontColor('#FF0A59F7')
            }
            .width('100%').padding(12).backgroundColor('#FFF7F8FA').borderRadius(8)
            .margin({ bottom: 8 })
            .onClick(() => {
              libraryStore.intentSetSourceFilter(type);
              this.currentTab = 1;
            })
          },
          (type: SourceType) => type
        )

        Row({ space: 8 }) {
          Button('搜索').layoutWeight(1).onClick(() => { this.push(Routes.SEARCH); })
          Button('音效').layoutWeight(1).onClick(() => { this.push(Routes.SOUND_EFFECT); })
          Button('去重').layoutWeight(1).onClick(() => { this.push(Routes.DEDUPE); })
        }.width('100%').margin({ top: 10 })

        Row({ space: 8 }) {
          Button('设置').layoutWeight(1).onClick(() => { this.push(Routes.SETTINGS); })
          Button('下载').layoutWeight(1).onClick(() => { this.push(Routes.DOWNLOADS); })
          Button('关于').layoutWeight(1).onClick(() => { this.push(Routes.ABOUT); })
        }.width('100%').margin({ top: 8 })
      }
      .width('100%').padding(16).alignItems(HorizontalAlign.Start)
    }.width('100%').height('100%')
  }

  @Builder
  libraryView() {
    Column() {
      Row() {
        Text(`本机歌曲 ${libraryStore.songs.length}`).fontSize(14).fontWeight(FontWeight.Medium)
        Text(this.loading ? '扫描中…' : libraryStore.scan.message).fontSize(11)
          .fontColor('#FF999999').margin({ left: 8 })
        Blank()
        Text('筛选').fontSize(12).fontColor('#FF0A59F7')
          .onClick(() => {
            this.sourceFilter = this.sourceFilter === 'ALL' ? SourceType.LOCAL : 'ALL';
            libraryStore.intentSetSourceFilter(this.sourceFilter);
          })
        Text('重扫').fontSize(12).fontColor('#FF0A59F7').margin({ left: 12 })
          .onClick(() => { this.scanLocal(); })
      }.width('100%').padding({ left: 12, right: 12, top: 10, bottom: 6 })

      Row() {
        ForEach(['歌曲', '专辑', '歌手', '文件夹', '收藏'], (label: string, index: number) => {
          Text(label).fontSize(12)
            .fontColor(this.libraryTab === index ? '#FF0A59F7' : '#FF888888')
            .layoutWeight(1).textAlign(TextAlign.Center)
            .onClick(() => { this.libraryTab = index; })
        }, (label: string) => label)
      }.width('100%').padding({ bottom: 6 })

      if (this.permissionDenied) {
        // XC-03 权限被拒态：中文原因 + "去设置"引导，不反复弹系统权限框。
        StatePlaceholder({
          view: stateView(PageState.PERMISSION_DENIED, '', libraryStore.songs.length),
          onAction: (): void => { openAppSettings(this.context); }
        })
        Text('请到系统设置中开启媒体读取权限后返回，将自动扫描本机歌曲。')
          .fontSize(12).fontColor('#FF999999').width('100%').padding({ left: 16, right: 16 })
        Button('重新检查权限').width('100%').margin({ top: 10 })
          .onClick(() => {
            this.permissionAsked = false;
            this.requestMediaPermission();
          })
      } else if (this.filteredByLibraryTab().length === 0) {
        // XC-03 空态：文案 + 引导按钮，不展示骨架残留。
        StatePlaceholder({
          view: stateView(PageState.EMPTY, '', 0, '暂无本机歌曲，去添加音源或授权本地目录'),
          guideLabel: '去添加音源',
          onAction: (): void => { this.push(Routes.SOURCE_SETTINGS); }
        })
      } else {
        SongList({
          songs: this.filteredByLibraryTab(),
          selectedId: playbackStore.currentSong.id,
          favoriteIds: this.favoriteIds(),
          onSelect: (song: Song): void => {
            const list: Song[] = this.filteredByLibraryTab();
            const index: number = list.findIndex((item: Song): boolean => item.id === song.id);
            this.playSongs(list, index >= 0 ? index : 0);
          },
          onToggleFavorite: (song: Song): void => { this.toggleFavorite(song); }
        })
      }
    }.width('100%').height('100%')
  }

  @Builder
  sourcesView() {
    Column() {
      Row() {
        Text('音源管理').fontSize(16).fontWeight(FontWeight.Medium)
        Blank()
        Text('+ 添加').fontSize(13).fontColor('#FF0A59F7')
          .onClick(() => { this.push(Routes.SOURCE_SETTINGS); })
        Text('管理').fontSize(13).fontColor('#FF0A59F7').margin({ left: 12 })
          .onClick(() => { this.push(Routes.NAS_SOURCES); })
      }.width('100%').padding({ left: 12, right: 12, top: 12, bottom: 8 })

      if (this.sources.length === 0) {
        Text('尚未配置音源。点击右上角添加，或直接使用本地音乐。')
          .fontSize(12).fontColor('#FF999999').width('100%').padding(16)
      } else {
        List() {
          ForEach(this.sources, (source: NasSource) => {
            ListItem() {
              Row() {
                Column() {
                  Text(source.name).fontSize(14).fontColor('#FF222222')
                  Text(`${sourceLabel(source.type)} · ${sourceSubtitle(source)}`)
                    .fontSize(11).fontColor('#FF999999').margin({ top: 3 })
                }.layoutWeight(1).alignItems(HorizontalAlign.Start)
                Text('扫描').fontSize(12).fontColor('#FF0A59F7').margin({ left: 8 })
                  .onClick(() => {
                    nasScanner.scanSource(source).then(async (songs: Song[]): Promise<void> => {
                      await nasScanner.applyScanResults(source.id, songs);
                      this.toast(`扫描完成：${songs.length} 首`);
                    }).catch((): void => { this.toast(messageFor(ErrorCodes.SCAN_PARTIAL)); });
                  })
                Text('移除').fontSize(12).fontColor('#FFFF4D4F').margin({ left: 8 })
                  .onClick(async (): Promise<void> => {
                    await musicLibrary.deleteSource(source.id);
                    this.sources = await musicLibrary.listSources();
                  })
              }.width('100%').padding({ left: 12, right: 12, top: 10, bottom: 10 })
            }
          }, (source: NasSource) => source.id)
        }.width('100%').layoutWeight(1)
      }
    }.width('100%').height('100%')
  }

  @Builder
  playlistView() {
    Column() {
      Row() {
        Text('歌单').fontSize(16).fontWeight(FontWeight.Medium)
        Blank()
        Text('+ 新建').fontSize(13).fontColor('#FF0A59F7')
          .onClick(() => { this.push(Routes.PLAYLIST); })
      }.width('100%').padding({ left: 12, right: 12, top: 12, bottom: 8 })
      List() {
        ForEach(this.playlists, (playlist: Playlist) => {
          ListItem() {
            Row() {
              Text(playlist.name).fontSize(14).layoutWeight(1)
              Text('播放').fontSize(12).fontColor('#FF0A59F7')
                .onClick(() => { playlistRepository.play(playlist.id); })
            }.width('100%').padding(12)
          }
        }, (playlist: Playlist) => playlist.id)
      }.width('100%').layoutWeight(1)
      Button('打开歌单管理页').width('100%').margin(12)
        .onClick(() => { this.push(Routes.PLAYLIST); })
    }.width('100%').height('100%')
  }

  @Builder
  profileView() {
    Scroll() {
      Column() {
        Text('我的').fontSize(20).fontWeight(FontWeight.Bold).width('100%')
        Button('音效与均衡器').width('100%').margin({ top: 12 })
          .onClick(() => { this.push(Routes.SOUND_EFFECT); })
        Button('歌单管理').width('100%').margin({ top: 8 })
          .onClick(() => { this.push(Routes.PLAYLIST); })
        Button('重复曲目清理').width('100%').margin({ top: 8 })
          .onClick(() => { this.push(Routes.DEDUPE); })
        Button('下载管理').width('100%').margin({ top: 8 })
          .onClick(() => { this.push(Routes.DOWNLOADS); })
        Button('设置').width('100%').margin({ top: 8 })
          .onClick(() => { this.push(Routes.SETTINGS); })
        Button('关于').width('100%').margin({ top: 8 })
          .onClick(() => { this.push(Routes.ABOUT); })
        Text('本机无 DevEco SDK：编译、签名与真机验证需在 DevEco Studio 完成。')
          .fontSize(12).fontColor('#FF888888').width('100%').margin({ top: 16 })
      }.width('100%').padding(16).alignItems(HorizontalAlign.Start)
    }.width('100%').height('100%')
  }

  private push(url: string): void {
    router.pushUrl({ url: url }).catch((error: Error): void => {
      this.toast(`打开页面失败：${error.message}`);
    });
  }

  build() {
    Column() {
      // XC-03 无网态：保留已缓存曲库内容，只展示提示条并禁用在线类操作。
      StatePlaceholder({
        view: this.globalStateView(),
        onRetry: (): void => {
          this.pageError = '';
          networkMonitor.refresh();
        }
      })
      if (this.pageError.length > 0) {
        StatePlaceholder({
          view: stateView(PageState.FAILED, this.pageError, libraryStore.songs.length),
          onRetry: (): void => {
            this.pageError = '';
            this.boot();
          }
        })
      }
      Tabs({ barPosition: BarPosition.End, index: this.currentTab }) {
        TabContent() { this.discoverView() }.tabBar('发现')
        TabContent() { this.libraryView() }.tabBar('歌曲')
        TabContent() { this.sourcesView() }.tabBar('音源')
        TabContent() { this.playlistView() }.tabBar('歌单')
        TabContent() { this.profileView() }.tabBar('我的')
      }
      .onChange((index: number) => { this.currentTab = index; })
      .layoutWeight(1).barWidth('100%')

      if (playbackStore.errorMessage.length > 0) {
        Text(playbackStore.errorMessage).fontSize(12).fontColor('#FFFF4D4F')
          .width('100%').padding(8).backgroundColor('#FFFFF0F0')
          .onClick(() => { playbackStore.intentClearError(); })
      }

      PlayerBar({
        song: playbackStore.currentSong.id.length > 0 ? playbackStore.currentSong : emptySong(),
        isPlaying: playbackStore.isPlaying,
        positionMs: playbackStore.positionMs,
        durationMs: playbackStore.durationMs,
        onTogglePlay: (): void => { playbackStore.intentTogglePlayPause(); },
        onNext: (): void => { playbackStore.intentNext(); },
        onPrev: (): void => { playbackStore.intentPrev(); },
        onSeek: (value: number): void => { playbackStore.intentSeek(value); },
        onOpenPlayer: (): void => { this.push(Routes.PLAYER); }
      })
    }
    .width('100%').height('100%').backgroundColor('#FFFFFFFF')
  }
}

/** 检查 READ_MEDIA 授权状态；异常时返回 false 走引导，绝不绕过系统弹窗。 */
function hasReadMediaPermission(context: common.Context): boolean {
  try {
    const info: bundleManager.BundleInfo = bundleManager.getBundleInfoForSelfSync(
      bundleManager.BundleFlag.GET_BUNDLE_INFO_DEFAULT
    );
    const tokenId: number = info.appInfo.accessTokenId;
    const status: abilityAccessCtrl.GrantStatus = abilityAccessCtrl.createAtManager()
      .checkAccessTokenSync(tokenId, 'ohos.permission.READ_MEDIA');
    return status === abilityAccessCtrl.GrantStatus.PERMISSION_GRANTED;
  } catch (error) {
    hilog.warn(DOMAIN, TAG, 'check permission failed');
    return false;
  }
}
