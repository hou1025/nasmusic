// 职责：播放页 UI 状态仓（V2）——歌词滚动/封面/水波纹/菜单等播放页专属状态。
// 与 PlaybackStore 分离：后者管播放内核状态，本仓管播放页视图状态（MVVM 单向数据流）。
// V2 装饰器：@ObservedV2 类 + @Trace 字段；歌词/封面编排的具体加载在后续批次接入。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import { Lyrics, indexAt } from '../core/LrcParser';

/** 播放页色源：跟随封面 / 跟随主题（SET-02）。 */
export enum PlayerColorSource {
  ARTWORK = 'ARTWORK',
  THEME = 'THEME'
}

@ObservedV2
export class PlayerUiStore {
  /** 当前歌词（null 表示无歌词）。 */
  @Trace lyrics: Lyrics | null = null;
  /** 当前高亮行下标（-1 表示未到第一行）。 */
  @Trace currentLyricIndex: number = -1;
  /** 用户歌词偏移（毫秒），叠加到 LRC 自带 offset。 */
  @Trace lyricOffsetMs: number = 0;
  /** 播放页是否显示歌词视图（与封面视图切换）。 */
  @Trace showLyrics: boolean = false;
  /** 封面主色（ARGB int），0 表示未取色。 */
  @Trace artworkColor: number = 0;
  /** 色源设置。 */
  @Trace colorSource: string = PlayerColorSource.ARTWORK;

  /** 顶栏/更多菜单展开状态。 */
  @Trace topMenuOpen: boolean = false;
  @Trace moreMenuOpen: boolean = false;

  /** 起播准备动画（PLAY-20 startingTrackId 对应曲目 id）。 */
  @Trace startingTrackId: string = '';

  /** 根据播放位置更新歌词高亮行（PLAY-15：由 @Monitor positionMs 驱动调用）。 */
  intentUpdatePosition(positionMs: number): void {
    if (this.lyrics === null) {
      this.currentLyricIndex = -1;
      return;
    }
    const adjusted: Lyrics = {
      lines: this.lyrics.lines,
      offsetMs: this.lyrics.offsetMs + this.lyricOffsetMs,
      synced: this.lyrics.synced,
      approximate: this.lyrics.approximate
    };
    this.currentLyricIndex = indexAt(adjusted, positionMs);
  }

  /** 设置歌词（后续批次 LyricsRepository 加载完成后调用）。 */
  intentSetLyrics(lyrics: Lyrics | null): void {
    this.lyrics = lyrics;
    this.currentLyricIndex = -1;
  }

  /** 歌词偏移调节（SET-06），实时影响高亮计算。 */
  intentSetLyricOffset(offsetMs: number): void {
    this.lyricOffsetMs = offsetMs;
  }

  /** 切换歌词/封面视图。 */
  intentToggleLyricsView(): void {
    this.showLyrics = !this.showLyrics;
  }

  /** 菜单开合。 */
  intentSetTopMenu(open: boolean): void {
    this.topMenuOpen = open;
  }

  intentSetMoreMenu(open: boolean): void {
    this.moreMenuOpen = open;
  }

  /** 设置封面主色（取色算法结果，后续批次接入）。 */
  intentSetArtworkColor(argb: number): void {
    this.artworkColor = argb;
  }

  /** 应用色源设置（SET-02）。 */
  intentSetColorSource(source: string): void {
    this.colorSource = source === PlayerColorSource.THEME ? PlayerColorSource.THEME : PlayerColorSource.ARTWORK;
  }

  /** 切歌时重置瞬时状态（LYRIC-16：切歌取消上一首附加信息）。 */
  intentOnSongChanged(trackId: string): void {
    this.startingTrackId = trackId;
    this.lyrics = null;
    this.currentLyricIndex = -1;
    this.artworkColor = 0;
    this.moreMenuOpen = false;
    this.topMenuOpen = false;
  }
}

/** 全局单例。 */
export const playerUiStore: PlayerUiStore = new PlayerUiStore();
