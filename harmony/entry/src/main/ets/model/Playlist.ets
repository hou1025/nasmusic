// 职责：歌单与歌单-歌曲关联领域模型（FAV-01/FAV-02/FAV-05）。
// 字段对齐 Android 端 core/Models.kt 的 Playlist 与 data/db/Entities.kt 的
// PlaylistEntity(id,name,createdAt)、PlaylistSongEntity(playlistId,songId,position)。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

/** 歌单：id 为主键，createdAt 为创建时间戳（毫秒）。 */
export interface Playlist {
  id: string;
  name: string;
  createdAt: number;
}

/** 构造空歌单，供表单/占位使用。createdAt 用 0 表示“未设置”。 */
export function emptyPlaylist(): Playlist {
  return { id: '', name: '', createdAt: 0 };
}

/** 新建歌单：createdAt 取当前时间；id 由调用方（RDB/UUID）分配，这里留空。 */
export function newPlaylist(name: string): Playlist {
  return { id: '', name: name, createdAt: Date.now() };
}

/** 歌单内的一首歌：复合主键 (playlistId, songId)，position 表示排序位。 */
export interface PlaylistSong {
  playlistId: string;
  songId: string;
  position: number;
}

export function newPlaylistSong(playlistId: string, songId: string, position: number): PlaylistSong {
  return { playlistId: playlistId, songId: songId, position: position };
}
