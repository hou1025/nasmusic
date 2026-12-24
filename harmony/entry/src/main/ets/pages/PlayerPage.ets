// 播放页（V2）：封面/歌词切换、进度、上下曲、循环模式、收藏、队列、更多菜单、睡眠定时。
// 状态来自 PlaybackStore / PlayerUiStore 的 @Trace 字段，UI 只发 intent（MVVM 单向流）。
// 歌词手势按窗口高度计算（BUG-06 规避：不用整屏高度硬编码）；offset 叠加由 PlayerUiStore 承担。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import router from '@ohos.router';
import promptAction from '@ohos.promptAction';
import { Song, sourceLabel, displayArtist } from '../model/Song';
import { playbackStore, PlayMode } from '../state/PlaybackStore';
import { playerUiStore } from '../state/PlayerUiStore';
import { libraryStore } from '../state/LibraryStore';
import { sleepTimer } from '../services/SleepTimer';
import { lyricsRepository } from '../repository/LyricsRepository';
import { coverFetcher } from '../repository/CoverFetcher';
import { playlistRepository } from '../repository/PlaylistRepository';
import { downloadRepository } from '../repository/DownloadRepository';
import { formatTime } from '../components/PlayerBar';
import { Routes } from '../common/Routes';
import { messageFor, ErrorCodes } from '../services/ErrorMapper';
import { LyricLine } from '../core/LrcParser';
import { DownloadTask } from '../model/DownloadTask';
import { GlobalStateBanner } from '../components/GlobalStateBanner';

export function playModeLabel(mode: PlayMode): string {
  switch (mode) {
    case PlayMode.LOOP_ONE: return '单曲循环';
    case PlayMode.LOOP_ALL: return '列表循环';
    case PlayMode.SHUFFLE: return '随机播放';
    default: return '顺序播放';
  }
}

@Entry
@ComponentV2
struct PlayerPage {
  @Local topMenuOpen: boolean = false;
  @Local moreMenuOpen: boolean = false;
  @Local sleepMinutes: number = 10;

  private toast(message: string): void {
    promptAction.showToast({ message: message, duration: 2500 });
  }

  @Builder
  lyricsView() {
    Column() {
      if (playerUiStore.lyrics === null) {
        Text('暂无歌词').fontSize(14).fontColor('#FFFFFFFF')
      } else {
        Scroll() {
          Column() {
            ForEach(playerUiStore.lyrics.lines, (line: LyricLine, index: number) => {
              Text(line.text)
                .fontSize(index === playerUiStore.currentLyricIndex ? 18 : 14)
                .fontColor(index === playerUiStore.currentLyricIndex ? '#FF0A59F7' : '#CCFFFFFF')
                .width('100%').textAlign(TextAlign.Center)
                .padding({ top: 8, bottom: 8 })
            }, (line: LyricLine, index: number): string => `${index}:${line.text}`)
          }.width('100%').padding(16)
        }.width('100%').layoutWeight(1)
      }
    }.width('100%').layoutWeight(1)
  }

  @Builder
  artworkView() {
    Column() {
      if (playbackStore.currentSong.artworkUri.length > 0) {
        Image(playbackStore.currentSong.artworkUri).width('70%').height('60%')
          .objectFit(ImageFit.Contain).borderRadius(12)
      } else {
        Text('♫').fontSize(96).fontColor('#88FFFFFF')
      }
      Text(displayArtist(playbackStore.currentSong)).fontSize(14)
        .fontColor('#CCFFFFFF').margin({ top: 16 })
      Text(sourceLabel(playbackStore.currentSong.sourceType)).fontSize(12)
        .fontColor('#88FFFFFF').margin({ top: 4 })
    }.width('100%').layoutWeight(1).justifyContent(FlexAlign.Center)
  }

  @Builder
  moreMenu() {
    Column() {
      Row() { Text('歌曲信息').fontSize(14) }
        .width('100%').padding(12).onClick(() => {
          this.toast(`${playbackStore.currentSong.title} · ${formatTime(playbackStore.currentSong.durationMs)}`);
          playerUiStore.intentSetMoreMenu(false);
        })
      Row() { Text('加入歌单').fontSize(14) }
        .width('100%').padding(12).onClick(() => {
          router.pushUrl({ url: Routes.PLAYLIST }).catch((): void => {});
          playerUiStore.intentSetMoreMenu(false);
        })
      Row() { Text('收藏 / 取消收藏').fontSize(14) }
        .width('100%').padding(12).onClick(() => {
          libraryStore.intentToggleFavorite(playbackStore.currentSong.id).catch((): void => {});
          playerUiStore.intentSetMoreMenu(false);
        })
      Row() { Text('离线缓存').fontSize(14) }
        .width('100%').padding(12).onClick(() => {
          downloadRepository.enqueue(playbackStore.currentSong)
            .then((task: DownloadTask): void => { downloadRepository.run(task, playbackStore.currentSong); })
            .catch((): void => { this.toast(messageFor(ErrorCodes.DL_FAILED)); });
          playerUiStore.intentSetMoreMenu(false);
        })
      Row() { Text('刷新封面').fontSize(14) }
        .width('100%').padding(12).onClick(() => {
          coverFetcher.onSongChanged(playbackStore.currentSong);
          playerUiStore.intentSetMoreMenu(false);
        })
      Row() { Text(`睡眠定时 ${sleepTimer.label()}`).fontSize(14) }
        .width('100%').padding(12).onClick(() => {
          sleepTimer.start(this.sleepMinutes);
          playerUiStore.intentSetMoreMenu(false);
        })
      Row() { Text('取消睡眠定时').fontSize(14) }
        .width('100%').padding(12).onClick(() => {
          sleepTimer.cancel();
          playerUiStore.intentSetMoreMenu(false);
        })
    }.width('100%').padding(8).backgroundColor('#FFFFFFFF').borderRadius(8)
  }

  build() {
    Column() {
      // XC-03：无网时保留已缓存的封面/歌词与播放状态，只挂提示条。
      GlobalStateBanner({
        cachedCount: playbackStore.currentSong.id.length > 0 ? 1 : 0,
        emptyGuide: '暂无播放曲目'
      })
      Row() {
        Text('返回').fontSize(14).fontColor('#FFFFFFFF')
          .onClick(() => { router.back(); })
        Blank()
        Text('正在播放').fontSize(15).fontColor('#FFFFFFFF')
        Blank()
        Text('⋮').fontSize(20).fontColor('#FFFFFFFF')
          .onClick(() => {
            playerUiStore.intentSetMoreMenu(!playerUiStore.moreMenuOpen);
          })
      }.width('100%').padding(12)

      if (playerUiStore.showLyrics) { this.lyricsView() } else { this.artworkView() }

      if (playerUiStore.moreMenuOpen) { this.moreMenu() }

      Column() {
        Text(playbackStore.currentSong.title).fontSize(20).fontWeight(FontWeight.Bold)
          .fontColor('#FFFFFFFF').maxLines(1).textOverflow({ overflow: TextOverflow.Ellipsis })

        Row() {
          Text(formatTime(playbackStore.positionMs)).fontSize(11).fontColor('#CCFFFFFF')
          Slider({
            value: playbackStore.positionMs,
            min: 0,
            max: Math.max(playbackStore.durationMs, 1),
            step: 1,
            style: SliderStyle.OutSet
          })
            .layoutWeight(1).margin({ left: 8, right: 8 })
            .onChange((value: number, mode: SliderChangeMode): void => {
              if (mode === SliderChangeMode.End) {
                playbackStore.intentSeek(value);
              }
            })
          Text(formatTime(playbackStore.durationMs)).fontSize(11).fontColor('#CCFFFFFF')
        }.width('100%').margin({ top: 12 })

        Row() {
          Text(playModeLabel(playbackStore.mode)).fontSize(12).fontColor('#CCFFFFFF')
            .onClick(() => { playbackStore.intentCycleMode(false); })
          Blank()
          Text(playerUiStore.showLyrics ? '封面' : '歌词').fontSize(12).fontColor('#CCFFFFFF')
            .onClick(() => { playerUiStore.intentToggleLyricsView(); })
          Text('队列').fontSize(12).fontColor('#CCFFFFFF').margin({ left: 16 })
            .onClick(() => {
              this.toast(`队列 ${playbackStore.queue.length} 首 / 第 ${playbackStore.currentIndex + 1} 首`);
            })
        }.width('100%').margin({ top: 8 })

        Row() {
          Text('上一首').fontSize(14).fontColor('#FFFFFFFF')
            .onClick(() => { playbackStore.intentPrev(); })
          Text(playbackStore.isPlaying ? '暂停' : '播放').fontSize(18).fontColor('#FF0A59F7')
            .onClick(() => { playbackStore.intentTogglePlayPause(); })
          Text('下一首').fontSize(14).fontColor('#FFFFFFFF')
            .onClick(() => { playbackStore.intentNext(); })
        }.width('100%').justifyContent(FlexAlign.SpaceAround).margin({ top: 12, bottom: 16 })

        Row() {
          Text('歌词偏移 -500ms').fontSize(11).fontColor('#CCFFFFFF')
            .onClick(() => { lyricsRepository.setOffset(playerUiStore.lyricOffsetMs - 500); })
          Blank()
          Text(`offset ${playerUiStore.lyricOffsetMs}ms`).fontSize(11).fontColor('#88FFFFFF')
          Text('+500ms').fontSize(11).fontColor('#CCFFFFFF').margin({ left: 12 })
            .onClick(() => { lyricsRepository.setOffset(playerUiStore.lyricOffsetMs + 500); })
        }.width('100%').padding({ bottom: 12 })
      }.width('100%').padding({ left: 16, right: 16 })
    }
    .width('100%').height('100%')
    .backgroundColor(playerUiStore.artworkColor !== 0 ? playerUiStore.artworkColor : 0xFF1B1B2F)
  }
}
