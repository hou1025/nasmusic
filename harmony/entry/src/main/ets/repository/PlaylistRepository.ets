// 职责：歌单编排（FAV-01/02/05/06）——封装 RdbDatabase 歌单表 + 分批 id 反查实体。
// 批量查询统一走 rdbDatabase.songsByIds（每批 <=400，规避 SQLite 变量上限）。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import util from '@ohos.util';
import { Song } from '../model/Song';
import { Playlist, newPlaylist } from '../model/Playlist';
import { rdbDatabase } from '../services/store/RdbDatabase';
import { playbackStore } from '../state/PlaybackStore';

export class PlaylistRepository {
  async all(): Promise<Playlist[]> {
    return await rdbDatabase.allPlaylists();
  }

  async create(name: string): Promise<Playlist> {
    const playlist: Playlist = newPlaylist(name);
    playlist.id = util.generateRandomUUID();
    await rdbDatabase.createPlaylist(playlist);
    return playlist;
  }

  async rename(id: string, name: string): Promise<void> {
    await rdbDatabase.renamePlaylist(id, name);
  }

  async remove(id: string): Promise<void> {
    await rdbDatabase.deletePlaylist(id);
  }

  async addSong(playlistId: string, songId: string): Promise<number> {
    return await rdbDatabase.addPlaylistSong(playlistId, songId);
  }

  async removeSong(playlistId: string, songId: string): Promise<number> {
    return await rdbDatabase.removePlaylistSong(playlistId, songId);
  }

  /** 歌单曲目（按 position 有序；ids 反查后按 id 顺序还原）。 */
  async songs(playlistId: string): Promise<Song[]> {
    const ids: string[] = await rdbDatabase.playlistSongIds(playlistId);
    const songs: Song[] = await rdbDatabase.songsByIds(ids);
    const index: Map<string, number> = new Map<string, number>();
    for (let i: number = 0; i < ids.length; i++) {
      index.set(ids[i], i);
    }
    return songs.sort((a: Song, b: Song): number => (index.get(a.id) ?? 0) - (index.get(b.id) ?? 0));
  }

  /** 播放整张歌单（经 Store intent 保持单向流）。 */
  async play(playlistId: string, startIndex: number = 0): Promise<void> {
    const songs: Song[] = await this.songs(playlistId);
    playbackStore.intentSetQueue(songs, startIndex, 0);
  }

  /** 下一首播放整张歌单。 */
  async playNext(playlistId: string): Promise<void> {
    const songs: Song[] = await this.songs(playlistId);
    playbackStore.intentPlayNext(songs);
  }

  /** 当前曲目加入歌单（UI-09 更多菜单）。 */
  async addCurrent(playlistId: string): Promise<number> {
    const current: Song = playbackStore.currentSong;
    if (current.id.length === 0) {
      return 0;
    }
    await rdbDatabase.putSong(current);
    return await this.addSong(playlistId, current.id);
  }
}

/** 全局单例。 */
export const playlistRepository: PlaylistRepository = new PlaylistRepository();

/** 新 id（供 UI 新建歌单时预览，不产生副作用）。 */
export function previewPlaylistId(): string {
  return util.generateRandomUUID();
}
