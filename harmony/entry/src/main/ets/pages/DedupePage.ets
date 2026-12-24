// 去重页（V2）：分析进度/中断、阈值即时重分组（不重扫）、按组"仅移出曲库 / 移库并删源"
// 两种选择（DUP-01~05、DUP-08、DC-12 / BUG-20261221-114、SEC-03）。
// XC-03 六态：空态引导、加载进度、失败中文文案+重试、无网保留已缓存分组、
// 权限被拒不反复弹框而是给"去设置"引导；返回键由页内"返回"回到上一级。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import router from '@ohos.router';
import promptAction from '@ohos.promptAction';
import { common } from '@kit.AbilityKit';
import { Song } from '../model/Song';
import { DuplicateGroup, DuplicateItem, DedupeProgress, dedupeLevelLabel } from '../model/DedupeResult';
import { dedupeRepository } from '../repository/DedupeRepository';
import { libraryStore } from '../state/LibraryStore';
import {
  sourceFileDeleter, DeleteScope, DeleteOutcome
} from '../services/SourceFileDeleter';
import { networkMonitor } from '../services/NetworkMonitor';
import { PageState, PageStateView, stateView } from '../common/PageState';
import { StatePlaceholder } from '../components/StatePlaceholder';
import { messageFor, ErrorCodes } from '../services/ErrorMapper';
import { openAppSettings } from '../services/AppSettingsNavigator';

@Entry
@ComponentV2
struct DedupePage {
  @Local groups: DuplicateGroup[] = [];
  @Local threshold: number = 0.56;
  @Local busy: boolean = false;
  @Local progressText: string = '';
  @Local pageError: string = '';
  @Local denied: boolean = false;
  private context: common.Context = getContext() as common.Context;

  private stateViewOf(): PageStateView {
    if (this.denied) {
      return stateView(PageState.PERMISSION_DENIED, '', this.groups.length);
    }
    if (this.pageError.length > 0) {
      return stateView(PageState.FAILED, this.pageError, this.groups.length);
    }
    if (networkMonitor.isOffline()) {
      // 无网保留已缓存：去重是本地算法，分组结果不清空，只提示并禁用在线类操作。
      return stateView(PageState.OFFLINE, '', this.groups.length);
    }
    if (this.busy) {
      return stateView(PageState.LOADING, '', this.groups.length);
    }
    if (this.groups.length === 0) {
      return stateView(PageState.EMPTY, '', 0, '暂无重复曲目，点击"开始分析"扫描曲库');
    }
    return stateView(PageState.CONTENT, '', this.groups.length);
  }

  private async analyze(): Promise<void> {
    this.busy = true;
    this.pageError = '';
    try {
      const songs: Song[] = libraryStore.songs;
      await dedupeRepository.run(songs, (p: DedupeProgress): void => {
        this.progressText = `${p.done}/${p.total} · 命中 ${p.pairsFound}`;
      });
      this.groups = dedupeRepository.setThreshold(this.threshold, songs);
    } catch (error) {
      this.pageError = ErrorCodes.SCAN_ABNORMAL;
      promptAction.showToast({ message: messageFor(ErrorCodes.SCAN_ABNORMAL), duration: 2500 });
    } finally {
      this.busy = false;
    }
  }

  private regroup(): void {
    this.groups = dedupeRepository.setThreshold(this.threshold, libraryStore.songs);
  }

  /**
   * DUP-08 两种选择（DC-12 / SEC-03）：
   * LIBRARY_ONLY 只移库不删源；DELETE_SOURCE 在二次确认 + 删除授权后才删源文件。
   */
  private async clean(group: DuplicateGroup, scope: DeleteScope): Promise<void> {
    const items: DuplicateItem[] = group.items
      .filter((item: DuplicateItem): boolean => !item.isKeeper);
    if (items.length === 0) {
      return;
    }
    const confirmed: boolean = await sourceFileDeleter.confirm(items.length, scope);
    if (!confirmed) {
      return;
    }
    const songs: Song[] = items.map((item: DuplicateItem): Song => item.song);
    const outcome: DeleteOutcome = await sourceFileDeleter.deleteSongs(songs, scope);
    this.denied = outcome.denied;
    this.pageError = '';
    promptAction.showToast({ message: outcome.message, duration: 2500 });
    this.regroup();
  }

  build() {
    Column() {
      Row() {
        Text('重复曲目清理').fontSize(18).fontWeight(FontWeight.Bold).layoutWeight(1)
        Text('返回').fontSize(13).fontColor('#FF0A59F7').onClick(() => { router.back(); })
      }.width('100%').padding(12)

      // XC-03：失败/加载/空态/无网保留已缓存/权限被拒去设置，统一占位视图。
      StatePlaceholder({
        view: this.stateViewOf(),
        onRetry: (): void => {
          this.pageError = '';
          this.denied = false;
          networkMonitor.refresh();
          this.analyze();
        },
        onAction: (): void => { openAppSettings(this.context); }
      })

      Row({ space: 8 }) {
        Button('开始分析').layoutWeight(1).enabled(!this.busy).onClick(() => { this.analyze(); })
        Button('中断').layoutWeight(1).onClick(() => { dedupeRepository.stop(); })
      }.width('100%').padding({ left: 12, right: 12 })

      Text(`进度 ${this.progressText}`).fontSize(12).fontColor('#FF999999')
        .width('100%').padding({ left: 12, top: 6 })
      Row() {
        Text(`阈值 ${this.threshold.toFixed(2)}`).fontSize(12)
        Slider({ value: this.threshold * 100, min: 35, max: 100, step: 1 }).layoutWeight(1)
          .onChange((value: number): void => {
            this.threshold = value / 100;
            this.regroup(); // 只重分组，不二次 analyze（AC-DUP-05）。
          })
      }.width('100%').padding(12)

      Scroll() {
        Column() {
          ForEach(this.groups, (group: DuplicateGroup) => {
            Column() {
              Row() {
                Text(`${group.items.length} 首 · 可释放 ${(group.wastedBytes / 1048576).toFixed(1)} MB`)
                  .fontSize(13).layoutWeight(1)
              }.width('100%')
              Row({ space: 12 }) {
                Text('仅移出曲库').fontSize(12).fontColor('#FF0A59F7')
                  .onClick(() => { this.clean(group, DeleteScope.LIBRARY_ONLY); })
                Text('移库并删除源文件').fontSize(12).fontColor('#FFFF4D4F')
                  .onClick(() => { this.clean(group, DeleteScope.DELETE_SOURCE); })
              }.width('100%').margin({ top: 6 })
              ForEach(group.items, (item: DuplicateItem) => {
                Row() {
                  Text(`${item.isKeeper ? '保留' : '重复'} · ${item.song.title}`)
                    .fontSize(12).layoutWeight(1)
                  Text(`${dedupeLevelLabel(item.level)} ${(item.similarity * 100).toFixed(0)}%`)
                    .fontSize(11).fontColor('#FF999999')
                }.width('100%').padding({ top: 4, bottom: 4 })
              }, (item: DuplicateItem): string => item.song.id)
            }.width('100%').padding(12).backgroundColor('#FFF7F8FA')
              .borderRadius(8).margin({ bottom: 8 })
          }, (group: DuplicateGroup): string => group.id)
        }.width('100%').alignItems(HorizontalAlign.Start)
      }.width('100%').layoutWeight(1).padding({ left: 12, right: 12 })
    }.width('100%').height('100%').backgroundColor('#FFFFFFFF')
  }
}
