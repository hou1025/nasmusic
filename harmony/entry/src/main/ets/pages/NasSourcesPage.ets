// 音源管理页（V2）：增删改、连通探测、单源扫描、连通状态展示（SRC-12/13/14/21/22、UI-01）。
// XC-03 六态逐页：空态引导去添加、加载态、失败中文文案+重试、
// 无网时保留已缓存的音源列表并禁用在线探测/扫描、权限被拒给"去设置"引导、返回键回上一级。
// DC-01（BUG-20261221-113）：本地目录授权入口，走 DocumentViewPicker + persistPermission。
// SEC-03（BUG-20261221-114）：移除音源前二次确认，不误触发删除。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import router from '@ohos.router';
import promptAction from '@ohos.promptAction';
import { common } from '@kit.AbilityKit';
import { BusinessError } from '@kit.BasicServicesKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { NasSource, sourceSubtitle } from '../model/NasSource';
import { Song, sourceLabel } from '../model/Song';
import { musicLibrary } from '../services/MusicLibrary';
import { libraryStore, Connectivity } from '../state/LibraryStore';
import { nasScanner } from '../repository/NasScanner';
import { Routes } from '../common/Routes';
import { messageFor, ErrorCodes } from '../services/ErrorMapper';
import { networkMonitor } from '../services/NetworkMonitor';
import { documentFolderPicker, FolderImportResult } from '../services/DocumentFolderPicker';
import { PageState, PageStateView, stateView, allowOnlineAction } from '../common/PageState';
import { StatePlaceholder } from '../components/StatePlaceholder';
import { openAppSettings } from '../services/AppSettingsNavigator';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'NasSourcesPage';

@Entry
@ComponentV2
struct NasSourcesPage {
  @Local sources: NasSource[] = [];
  @Local busyId: string = '';
  @Local loading: boolean = false;
  @Local pageError: string = '';
  @Local grantMessage: string = '';
  private context: common.Context = getContext() as common.Context;

  aboutToAppear(): void {
    this.reload();
  }

  onPageShow(): void {
    // 从系统设置返回时重检，开启删除/媒体权限后不反复弹框。
    networkMonitor.refresh();
  }

  /** 无网态不清空 sources（PRD 6.2「已缓存内容仍可展示」），失败也保留上次列表。 */
  private async reload(): Promise<void> {
    this.loading = true;
    try {
      const list: NasSource[] = await musicLibrary.listSources();
      this.sources = list;
      this.pageError = '';
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      this.pageError = ErrorCodes.SCAN_ABNORMAL;
      hilog.error(DOMAIN, TAG, 'reload failed: %{public}s', e.message);
    } finally {
      this.loading = false;
    }
  }

  private stateViewOf(): PageStateView {
    if (this.pageError.length > 0) {
      return stateView(PageState.FAILED, this.pageError, this.sources.length);
    }
    if (networkMonitor.isOffline()) {
      return stateView(PageState.OFFLINE, '', this.sources.length);
    }
    if (this.loading) {
      return stateView(PageState.LOADING, '', this.sources.length);
    }
    if (this.sources.length === 0) {
      return stateView(PageState.EMPTY, '', 0, '暂无音源，点击右上角"添加"，或直接授权本地目录');
    }
    return stateView(PageState.CONTENT, '', this.sources.length);
  }

  private onlineAllowed(): boolean {
    return allowOnlineAction(networkMonitor.isOffline() ? PageState.OFFLINE : PageState.CONTENT);
  }

  private statusOf(id: string): string {
    const state: Connectivity | undefined = libraryStore.connectivity.get(id);
    if (state === Connectivity.ONLINE) {
      return '在线';
    }
    if (state === Connectivity.OFFLINE) {
      return '离线';
    }
    return '未探测';
  }

  /** SEC-03：移除音源二次确认，取消不执行。 */
  private async confirmRemove(source: NasSource): Promise<void> {
    try {
      const result: promptAction.ShowDialogSuccessResponse = await promptAction.showDialog({
        title: '移除音源',
        message: `确定移除「${source.name}」吗？该音源的曲目引用会被清理，源文件不会被删除。`,
        buttons: [
          { text: '取消', color: '#FF666666' },
          { text: '移除', color: '#FFFF4D4F' }
        ]
      });
      if (result.index !== 1) {
        return;
      }
      await musicLibrary.deleteSource(source.id);
      await this.reload();
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.error(DOMAIN, TAG, 'confirmRemove failed: %{public}s', e.message);
    }
  }

  /** DC-01：目录授权入口（与 SourceSettings 本地音源表单共用同一实现）。 */
  private async grantFolder(): Promise<void> {
    try {
      documentFolderPicker.attachContext(this.context);
      const result: FolderImportResult = await documentFolderPicker.grantAndScan();
      this.grantMessage = result.message;
      if (result.message.length > 0) {
        promptAction.showToast({ message: result.message, duration: 2500 });
      }
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      this.pageError = ErrorCodes.PERM_READ_MEDIA;
      hilog.error(DOMAIN, TAG, 'grantFolder failed: %{public}s', e.message);
    }
  }

  build() {
    Column() {
      Row() {
        Text('音源管理').fontSize(18).fontWeight(FontWeight.Bold).layoutWeight(1)
        Text('+ 添加').fontSize(13).fontColor('#FF0A59F7')
          .onClick(() => { router.pushUrl({ url: Routes.SOURCE_SETTINGS }).catch((): void => {}); })
        Text('本地目录授权').fontSize(12).fontColor('#FF0A59F7').margin({ left: 12 })
          .onClick(() => { this.grantFolder(); })
        Text('返回').fontSize(13).fontColor('#FF666666').margin({ left: 12 })
          .onClick(() => { router.back(); })
      }.width('100%').padding(12)

      StatePlaceholder({
        view: this.stateViewOf(),
        guideLabel: '去添加音源',
        onRetry: (): void => {
          this.pageError = '';
          networkMonitor.refresh();
          this.reload();
        },
        onAction: (): void => {
          if (this.stateViewOf().state === PageState.PERMISSION_DENIED) {
            openAppSettings(this.context);
          } else {
            router.pushUrl({ url: Routes.SOURCE_SETTINGS }).catch((): void => {});
          }
        }
      })
      if (this.grantMessage.length > 0) {
        Text(this.grantMessage).fontSize(11).fontColor('#FF0A59F7')
          .width('100%').padding({ left: 12 })
      }

      Text(`扫描：${libraryStore.scan.message}（${libraryStore.scan.found} 首）`)
        .fontSize(12).fontColor('#FF999999').width('100%').padding({ left: 12 })

      List() {
        ForEach(this.sources, (source: NasSource) => {
          ListItem() {
            Column() {
              Row() {
                Column() {
                  Text(source.name).fontSize(15).width('100%')
                  Text(`${sourceLabel(source.type)} · ${sourceSubtitle(source)}`)
                    .fontSize(11).fontColor('#FF999999').margin({ top: 3 })
                }.layoutWeight(1).alignItems(HorizontalAlign.Start)
                Text(this.statusOf(source.id)).fontSize(11).fontColor('#FF0A59F7')
              }.width('100%')
              Row({ space: 12 }) {
                Text('探测').fontSize(12)
                  .fontColor(this.onlineAllowed() ? '#FF0A59F7' : '#FFBBBBBB')
                  .onClick(async (): Promise<void> => {
                    if (!this.onlineAllowed()) {
                      promptAction.showToast({ message: messageFor(ErrorCodes.NET_OFFLINE), duration: 2200 });
                      return;
                    }
                    this.busyId = source.id;
                    const online: boolean = await nasScanner.probe(source);
                    this.busyId = '';
                    promptAction.showToast({ message: online ? '音源在线' : '音源离线（已静默清库）', duration: 2200 });
                  })
                Text('扫描').fontSize(12)
                  .fontColor(this.onlineAllowed() ? '#FF0A59F7' : '#FFBBBBBB')
                  .onClick(async (): Promise<void> => {
                    if (!this.onlineAllowed()) {
                      promptAction.showToast({ message: messageFor(ErrorCodes.NET_OFFLINE), duration: 2200 });
                      return;
                    }
                    try {
                      const songs: Song[] = await nasScanner.scanSource(source);
                      await nasScanner.applyScanResults(source.id, songs);
                      promptAction.showToast({ message: `扫描完成 ${songs.length} 首`, duration: 2200 });
                    } catch (error) {
                      this.pageError = ErrorCodes.SCAN_PARTIAL;
                      promptAction.showToast({ message: messageFor(ErrorCodes.SCAN_PARTIAL), duration: 2200 });
                    }
                  })
                Text('移除').fontSize(12).fontColor('#FFFF4D4F')
                  .onClick(() => { this.confirmRemove(source); })
              }.width('100%').margin({ top: 8 })
            }.width('100%').padding(12)
          }
        }, (source: NasSource): string => source.id)
      }.width('100%').layoutWeight(1)
      if (this.pageError.length > 0 && !this.onlineAllowed()) {
        Text('如需修改权限，请前往系统设置').fontSize(11).fontColor('#FF999999')
          .width('100%').padding({ left: 12 })
          .onClick(() => { openAppSettings(this.context); })
      }
    }.width('100%').height('100%').backgroundColor('#FFFFFFFF')
  }
}
