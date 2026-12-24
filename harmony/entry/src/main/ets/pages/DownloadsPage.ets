// 下载页（V2）：任务列表、进度 0→100、重试续传、取消；状态机在 DownloadRepository（DL-01~08）。
// XC-03 六态：空态引导去搜索、加载态、失败中文文案+重试、
// 无网时保留已缓存任务列表与已下载文件并禁用新下载/重试、返回键回上一级。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import router from '@ohos.router';
import promptAction from '@ohos.promptAction';
import { DownloadTask, DownloadStatus, isTerminal } from '../model/DownloadTask';
import { Song } from '../model/Song';
import { downloadRepository } from '../repository/DownloadRepository';
import { rdbDatabase } from '../services/store/RdbDatabase';
import { appSettingsStore } from '../state/SettingsStore';
import { messageFor, ErrorCodes } from '../services/ErrorMapper';
import { networkMonitor } from '../services/NetworkMonitor';
import { PageState, PageStateView, stateView, allowOnlineAction } from '../common/PageState';
import { StatePlaceholder } from '../components/StatePlaceholder';
import { Routes } from '../common/Routes';

@Entry
@ComponentV2
struct DownloadsPage {
  @Local tasks: DownloadTask[] = [];
  @Local loading: boolean = false;
  @Local pageError: string = '';

  aboutToAppear(): void {
    this.reload();
  }

  /** 失败/无网都保留上次 tasks（PRD 6.2「已缓存内容仍可展示」），不清空列表。 */
  private async reload(): Promise<void> {
    this.loading = true;
    try {
      this.tasks = await downloadRepository.all();
      this.pageError = '';
    } catch (error) {
      this.pageError = ErrorCodes.DL_FAILED;
    } finally {
      this.loading = false;
    }
  }

  private stateViewOf(): PageStateView {
    if (this.pageError.length > 0) {
      return stateView(PageState.FAILED, this.pageError, this.tasks.length);
    }
    if (networkMonitor.isOffline()) {
      return stateView(PageState.OFFLINE, '', this.tasks.length);
    }
    if (this.loading) {
      return stateView(PageState.LOADING, '', this.tasks.length);
    }
    if (this.tasks.length === 0) {
      return stateView(PageState.EMPTY, '', 0, '暂无下载任务，去搜索并下载喜欢的曲目');
    }
    return stateView(PageState.CONTENT, '', this.tasks.length);
  }

  private onlineAllowed(): boolean {
    return allowOnlineAction(networkMonitor.isOffline() ? PageState.OFFLINE : PageState.CONTENT);
  }

  private async retry(task: DownloadTask): Promise<void> {
    if (!this.onlineAllowed()) {
      promptAction.showToast({ message: messageFor(ErrorCodes.NET_OFFLINE), duration: 2200 });
      return;
    }
    try {
      const songs: Song[] = await rdbDatabase.songsByIds([task.songId]);
      if (songs.length === 0) {
        return;
      }
      await downloadRepository.run(task, songs[0]);
      this.pageError = '';
      await this.reload();
    } catch (error) {
      this.pageError = ErrorCodes.DL_FAILED;
      promptAction.showToast({ message: messageFor(ErrorCodes.DL_FAILED), duration: 2200 });
    }
  }

  build() {
    Column() {
      Row() {
        Text('下载管理').fontSize(18).fontWeight(FontWeight.Bold).layoutWeight(1)
        Text('返回').fontSize(13).fontColor('#FF0A59F7').onClick(() => { router.back(); })
      }.width('100%').padding(12)
      Text(`目录：${appSettingsStore.settings.downloadFolder}（应用沙箱内）`)
        .fontSize(12).fontColor('#FF999999').width('100%').padding({ left: 12 })

      StatePlaceholder({
        view: this.stateViewOf(),
        guideLabel: '去搜索',
        onRetry: (): void => {
          this.pageError = '';
          networkMonitor.refresh();
          this.reload();
        },
        onAction: (): void => {
          router.pushUrl({ url: Routes.SEARCH }).catch((): void => {});
        }
      })

      List() {
        ForEach(this.tasks, (task: DownloadTask) => {
          ListItem() {
            Column() {
              Row() {
                Text(task.title).fontSize(14).layoutWeight(1)
                Text(task.status).fontSize(11).fontColor('#FF999999')
              }.width('100%')
              Progress({ value: task.progress, total: 100, type: ProgressType.Linear })
                .width('100%').margin({ top: 6 })
              Row() {
                Text(task.errorCode.length > 0 ? messageFor(task.errorCode) : `${task.progress}%`)
                  .fontSize(11).fontColor('#FF999999').layoutWeight(1)
                if (!isTerminal(task)) {
                  Text('取消').fontSize(12).fontColor('#FFFF4D4F').margin({ left: 8 })
                    .onClick(async (): Promise<void> => {
                      await downloadRepository.cancel(task.id);
                      await this.reload();
                    })
                } else if (task.status !== DownloadStatus.COMPLETED) {
                  Text('重试').fontSize(12).fontColor('#FF0A59F7').margin({ left: 8 })
                    .onClick(() => { this.retry(task); })
                }
              }.width('100%').margin({ top: 6 })
            }.width('100%').padding(12)
          }
        }, (task: DownloadTask): string => task.id)
      }.width('100%').layoutWeight(1)
    }.width('100%').height('100%').backgroundColor('#FFFFFFFF')
  }
}
