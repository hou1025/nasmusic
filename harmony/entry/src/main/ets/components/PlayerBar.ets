// 底部播放控制条（V2）：曲目、播放/暂停、上下曲、进度与打开播放页。
// 第三批改造：@ComponentV2 + @Param/@Event；状态由 PlaybackStore 的 @Trace 字段驱动，
// 取消 Index.ets 原 300ms setInterval 轮询。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。
import { Song, emptySong, displayArtist } from '../model/Song';

export function formatTime(ms: number): string {
  const total: number = Math.max(0, Math.floor(ms / 1000));
  const minutes: number = Math.floor(total / 60);
  const seconds: number = total % 60;
  return `${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}`;
}

@ComponentV2
export struct PlayerBar {
  @Param song: Song = emptySong();
  @Param isPlaying: boolean = false;
  @Param positionMs: number = 0;
  @Param durationMs: number = 0;
  @Event onTogglePlay: () => void = () => {};
  @Event onNext: () => void = () => {};
  @Event onPrev: () => void = () => {};
  @Event onSeek: (value: number) => void = () => {};
  @Event onOpenPlayer: () => void = () => {};

  build() {
    Column() {
      Row() {
        Column() {
          Text(this.song.title)
            .fontSize(15)
            .fontWeight(FontWeight.Medium)
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
          Text(displayArtist(this.song))
            .fontSize(12)
            .fontColor('#99000000')
            .margin({ top: 2 })
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
        }
        .layoutWeight(1)
        .alignItems(HorizontalAlign.Start)
        .onClick(() => this.onOpenPlayer())

        Row({ space: 12 }) {
          Text('上一首')
            .fontSize(12)
            .fontColor('#FF4A4A4A')
            .onClick(() => this.onPrev())
          Text(this.isPlaying ? '暂停' : '播放')
            .fontSize(12)
            .fontColor('#FF0A59F7')
            .onClick(() => this.onTogglePlay())
          Text('下一首')
            .fontSize(12)
            .fontColor('#FF4A4A4A')
            .onClick(() => this.onNext())
        }
      }
      .width('100%')
      .padding({ left: 12, right: 12, top: 8 })

      Row() {
        Text(formatTime(this.positionMs)).fontSize(10).fontColor('#99000000')
        Slider({
          value: this.positionMs,
          min: 0,
          max: Math.max(this.durationMs, 1),
          step: 1,
          style: SliderStyle.OutSet
        })
          .layoutWeight(1)
          .margin({ left: 8, right: 8 })
          .onChange((value: number, mode: SliderChangeMode) => {
            if (mode === SliderChangeMode.End) {
              this.onSeek(value);
            }
          })
        Text(formatTime(this.durationMs)).fontSize(10).fontColor('#99000000')
      }
      .width('100%')
      .padding({ left: 12, right: 12, bottom: 8 })
    }
    .width('100%')
    .backgroundColor('#FFFFFFFF')
    .borderTop({ width: 1, color: '#FFE5E5E5' })
  }
}
