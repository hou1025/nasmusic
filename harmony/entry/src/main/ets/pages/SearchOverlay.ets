// 搜索浮层（V2）：历史 / 本地 / 曲库 / 在线三类结果 + 在线音源胶囊（UI-05、AC-UI-05）。
// 250ms 防抖与 30s 复用在 SearchStore 内实现（TC-UI-13-A/B），UI 只调 onInput / search。
// XC-03 六态（BUG-20261221-112）：加载态、失败中文文案+重试、空态引导、
// 无网时保留已缓存的本地/曲库/上次在线结果并禁用在线搜索与点播、返回键回上一级。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import router from '@ohos.router';
import promptAction from '@ohos.promptAction';
import { Song, sourceLabel } from '../model/Song';
import { OnlineTrack, artistText, sourceShortName, maxQuality } from '../model/OnlineTrack';
import { searchStore } from '../state/SearchStore';
import { playbackStore } from '../state/PlaybackStore';
import { onlinePlaybackResolver } from '../repository/OnlinePlaybackResolver';
import { networkMonitor } from '../services/NetworkMonitor';
import { PageState, PageStateView, stateView, allowOnlineAction } from '../common/PageState';
import { StatePlaceholder } from '../components/StatePlaceholder';
import { messageFor, ErrorCodes } from '../services/ErrorMapper';

@Entry
@ComponentV2
struct SearchOverlay {
  @Local capsules: string[] = ['ALL'];

  aboutToAppear(): void {
    this.loadCapsules();
  }

  onPageHide(): void {
    searchStore.dispose();
  }

  private async loadCapsules(): Promise<void> {
    this.capsules = await searchStore.sourceCapsules();
  }

  /** 在线操作是否被禁用（无网/被拒），不发请求、不弹权限框，只给中文提示。 */
  private onlineAllowed(): boolean {
    return allowOnlineAction(networkMonitor.isOffline() ? PageState.OFFLINE : PageState.CONTENT);
  }

  private cachedCount(): number {
    return searchStore.localResults.length + searchStore.libraryResults.length +
      searchStore.onlineResults.length;
  }

  private stateViewOf(): PageStateView {
    if (searchStore.message.length > 0 && this.cachedCount() === 0) {
      return stateView(PageState.FAILED, ErrorCodes.NET_UNREACHABLE, 0);
    }
    if (networkMonitor.isOffline()) {
      // 无网保留已缓存：不清空任何结果数组，只挂提示条 + 禁用在线操作。
      return stateView(PageState.OFFLINE, '', this.cachedCount());
    }
    if (searchStore.loading) {
      return stateView(PageState.LOADING, '', this.cachedCount());
    }
    if (this.cachedCount() === 0 && searchStore.keyword.length > 0) {
      return stateView(PageState.EMPTY, '', 0, '暂无匹配结果，换个关键词试试');
    }
    return stateView(PageState.CONTENT, '', this.cachedCount());
  }

  private playLocal(song: Song, list: Song[]): void {
    const index: number = list.findIndex((item: Song): boolean => item.id === song.id);
    playbackStore.intentSetQueue(list, index >= 0 ? index : 0, 0);
  }

  private playOnline(track: OnlineTrack): void {
    if (!this.onlineAllowed()) {
      promptAction.showToast({ message: messageFor(ErrorCodes.NET_OFFLINE), duration: 2200 });
      return;
    }
    onlinePlaybackResolver.play(track);
  }

  private onKeyword(value: string): void {
    if (!this.onlineAllowed()) {
      // 本地/曲库结果仍可查看，仅拦截会触发在线请求的搜索。
      promptAction.showToast({ message: messageFor(ErrorCodes.NET_OFFLINE), duration: 2200 });
      return;
    }
    searchStore.onInput(value);
  }

  @Builder
  section(title: string, songs: Song[]) {
    Column() {
      Text(`${title} (${songs.length})`).fontSize(13).fontWeight(FontWeight.Medium)
        .width('100%').padding({ left: 12, top: 10, bottom: 4 })
      ForEach(songs, (song: Song) => {
        Row() {
          Column() {
            Text(song.title).fontSize(14).maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
            Text(`${song.artist} · ${sourceLabel(song.sourceType)}`)
              .fontSize(11).fontColor('#FF999999')
          }.layoutWeight(1).alignItems(HorizontalAlign.Start)
        }.width('100%').padding(10)
          .onClick(() => { this.playLocal(song, songs); })
      }, (song: Song): string => song.id)
    }.width('100%').alignItems(HorizontalAlign.Start)
  }

  build() {
    Column() {
      Row() {
        TextInput({ placeholder: '搜索歌曲 / 歌手 / 专辑', text: searchStore.keyword })
          .layoutWeight(1).height(40)
          .onChange((value: string): void => { this.onKeyword(value); })
          .onSubmit((value: string): void => { this.onKeyword(value); })
        Text('返回').fontSize(13).fontColor('#FF0A59F7').margin({ left: 8 })
          .onClick(() => { router.back(); })
      }.width('100%').padding(12)

      // XC-03：无网保留已缓存内容、失败中文文案+重试、加载/空态引导。
      StatePlaceholder({
        view: this.stateViewOf(),
        onRetry: (): void => {
          networkMonitor.refresh();
          if (this.onlineAllowed()) {
            searchStore.search(searchStore.keyword);
          }
        }
      })

      if (searchStore.history.length > 0) {
        Row() {
          ForEach(searchStore.history, (item: string) => {
            Text(item).fontSize(11).fontColor('#FF555555')
              .padding({ left: 8, right: 8, top: 4, bottom: 4 })
              .backgroundColor('#FFF2F2F2').borderRadius(12).margin({ right: 6 })
              .onClick(() => { this.onKeyword(item); })
          }, (item: string): string => item)
        }.width('100%').padding({ left: 12, right: 12 })
      }

      Row() {
        ForEach(this.capsules, (capsule: string) => {
          Text(capsule === 'ALL' ? '全部音源' : capsule).fontSize(11)
            .fontColor(searchStore.activeSource === capsule ? '#FFFFFFFF' : '#FF666666')
            .padding({ left: 10, right: 10, top: 5, bottom: 5 })
            .backgroundColor(searchStore.activeSource === capsule ? '#FF0A59F7' : '#FFF2F2F2')
            .borderRadius(14).margin({ right: 6 })
            .onClick(() => { searchStore.setActiveSource(capsule); })
        }, (capsule: string): string => capsule)
      }.width('100%').padding(12)

      Scroll() {
        Column() {
          this.section('本地', searchStore.localResults)
          this.section('曲库', searchStore.libraryResults)

          Text(`在线 (${searchStore.onlineResults.length})`).fontSize(13)
            .fontWeight(FontWeight.Medium).width('100%').padding({ left: 12, top: 10, bottom: 4 })
          ForEach(searchStore.onlineResults, (track: OnlineTrack) => {
            Row() {
              Column() {
                Text(track.title).fontSize(14).maxLines(1)
                  .textOverflow({ overflow: TextOverflow.Ellipsis })
                Text(`${artistText(track)} · ${sourceShortName(track.source)} · ${maxQuality(track)}`)
                  .fontSize(11).fontColor('#FF999999')
              }.layoutWeight(1).alignItems(HorizontalAlign.Start)
              Text(track.restricted ? '受限' : (this.onlineAllowed() ? '试听' : '离线'))
                .fontSize(11).fontColor(track.restricted ? '#FF999999' : '#FF0A59F7')
            }.width('100%').padding(10)
              .onClick(() => { this.playOnline(track); })
          }, (track: OnlineTrack): string => track.uid)
        }.width('100%').alignItems(HorizontalAlign.Start)
      }.width('100%').layoutWeight(1)
    }.width('100%').height('100%').backgroundColor('#FFFFFFFF')
  }
}
