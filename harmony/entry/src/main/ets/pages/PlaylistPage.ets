// 歌单页（V2）：新建/重命名/删除歌单、增删曲目、播放/下一首播放、当前曲目加入歌单（FAV-01/02/05/06）。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import router from '@ohos.router';
import promptAction from '@ohos.promptAction';
import { Playlist } from '../model/Playlist';
import { Song } from '../model/Song';
import { playlistRepository } from '../repository/PlaylistRepository';
import { playbackStore } from '../state/PlaybackStore';
import { GlobalStateBanner } from '../components/GlobalStateBanner';

@Entry
@ComponentV2
struct PlaylistPage {
  @Local playlists: Playlist[] = [];
  @Local selectedId: string = '';
  @Local items: Song[] = [];
  @Local newName: string = '';

  aboutToAppear(): void {
    this.reload();
  }

  private async reload(): Promise<void> {
    this.playlists = await playlistRepository.all();
    if (this.selectedId.length > 0) {
      this.items = await playlistRepository.songs(this.selectedId);
    }
  }

  private async select(id: string): Promise<void> {
    this.selectedId = id;
    this.items = await playlistRepository.songs(id);
  }

  build() {
    Column() {
      // XC-03：无网保留已缓存歌单、失败重试、空态引导、权限被拒去设置。
      GlobalStateBanner({
        cachedCount: this.playlists.length,
        emptyGuide: '暂无歌单，输入名称新建',
        onRetry: (): void => { this.reload(); }
      })
      Row() {
        Text('歌单管理').fontSize(18).fontWeight(FontWeight.Bold).layoutWeight(1)
        Text('返回').fontSize(13).fontColor('#FF0A59F7').onClick(() => { router.back(); })
      }.width('100%').padding(12)

      Row() {
        TextInput({ placeholder: '新歌单名称', text: this.newName }).layoutWeight(1).height(38)
          .onChange((value: string): void => { this.newName = value; })
        Text('新建').fontSize(13).fontColor('#FF0A59F7').margin({ left: 8 })
          .onClick(async (): Promise<void> => {
            if (this.newName.trim().length === 0) {
              promptAction.showToast({ message: '请输入歌单名称', duration: 2000 });
              return;
            }
            const created: Playlist = await playlistRepository.create(this.newName.trim());
            this.newName = '';
            await this.reload();
            await this.select(created.id);
          })
      }.width('100%').padding({ left: 12, right: 12 })

      Row({ space: 8 }) {
        Button('播放').layoutWeight(1).enabled(this.items.length > 0)
          .onClick(() => { playlistRepository.play(this.selectedId); })
        Button('下一首播放').layoutWeight(1).enabled(this.items.length > 0)
          .onClick(() => { playlistRepository.playNext(this.selectedId); })
        Button('加入当前曲目').layoutWeight(1)
          .onClick(async (): Promise<void> => {
            if (this.selectedId.length === 0) {
              return;
            }
            await playlistRepository.addCurrent(this.selectedId);
            await this.reload();
          })
      }.width('100%').padding(12)

      Scroll() {
        Column() {
          Text('歌单').fontSize(13).fontColor('#FF666666').width('100%')
          ForEach(this.playlists, (playlist: Playlist) => {
            Row() {
              Text(playlist.name).fontSize(14).layoutWeight(1)
                .fontColor(this.selectedId === playlist.id ? '#FF0A59F7' : '#FF222222')
                .onClick(() => { this.select(playlist.id); })
              Text('改名').fontSize(11).fontColor('#FF666666').margin({ left: 8 })
                .onClick(async (): Promise<void> => {
                  await playlistRepository.rename(playlist.id, `${playlist.name} · 新`);
                  await this.reload();
                })
              Text('删除').fontSize(11).fontColor('#FFFF4D4F').margin({ left: 8 })
                .onClick(async (): Promise<void> => {
                  await playlistRepository.remove(playlist.id);
                  if (this.selectedId === playlist.id) {
                    this.selectedId = '';
                    this.items = [];
                  }
                  await this.reload();
                })
            }.width('100%').padding(10)
          }, (playlist: Playlist): string => playlist.id)

          Text(`曲目 (${this.items.length})`).fontSize(13).fontColor('#FF666666')
            .width('100%').margin({ top: 12 })
          ForEach(this.items, (song: Song) => {
            Row() {
              Text(song.title).fontSize(14).layoutWeight(1)
              Text('移除').fontSize(11).fontColor('#FFFF4D4F')
                .onClick(async (): Promise<void> => {
                  await playlistRepository.removeSong(this.selectedId, song.id);
                  await this.reload();
                })
            }.width('100%').padding(10)
              .onClick(() => {
                const index: number = this.items.findIndex((item: Song): boolean => item.id === song.id);
                playbackStore.intentSetQueue(this.items, index, 0);
              })
          }, (song: Song): string => song.id)
        }.width('100%').alignItems(HorizontalAlign.Start)
      }.width('100%').layoutWeight(1).padding({ left: 12, right: 12 })
    }.width('100%').height('100%').backgroundColor('#FFFFFFFF')
  }
}
