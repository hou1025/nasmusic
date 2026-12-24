// 职责：本地关系型持久化（FAV-01~06、LYRIC-13、DL-04、PLAY-10/11）。
// 按 architecture §2.4 建 songs / playlists / playlist_songs / play_history / favorites /
// downloads / lyric_tokens 表；表字段对齐 Android data/db/Entities.kt。
// 关键：批量 id 查询分批执行（每批 <= 400），规避 SQLite 变量上限（FAV-06）。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查；relationalStore 接口按 API 12 标准写法）。

import { common } from '@kit.AbilityKit';
import { relationalStore } from '@kit.ArkData';
import { BusinessError } from '@kit.BasicServicesKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { Song, SourceType, emptySong } from '../../model/Song';
import { Playlist } from '../../model/Playlist';
import { PlayHistory } from '../../model/PlayHistory';
import { DownloadTask, DownloadStatus } from '../../model/DownloadTask';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'RdbDatabase';
const DB_NAME: string = 'nasmusic.db';
/** SQLite 变量上限常见为 999；这里留安全余量，每批最多 400 个 id。 */
const ID_CHUNK: number = 400;

/** 建表语句：全部 IF NOT EXISTS，幂等升级不丢已有数据。 */
const CREATE_TABLES: string[] = [
  `CREATE TABLE IF NOT EXISTS songs (
    id TEXT PRIMARY KEY,
    title TEXT NOT NULL,
    uri TEXT NOT NULL,
    artist TEXT DEFAULT '',
    album TEXT DEFAULT '',
    durationMs INTEGER DEFAULT 0,
    sourceType TEXT DEFAULT 'LOCAL',
    sourceId TEXT DEFAULT '',
    folder TEXT DEFAULT '',
    artworkUri TEXT DEFAULT '',
    lyricsUri TEXT DEFAULT '',
    sizeBytes INTEGER DEFAULT 0,
    lastModified INTEGER DEFAULT 0,
    mimeType TEXT DEFAULT '',
    sampleRate INTEGER DEFAULT 0,
    bitrate INTEGER DEFAULT 0,
    channels INTEGER DEFAULT 0,
    isFavorite INTEGER DEFAULT 0,
    addedAt INTEGER DEFAULT 0
  )`,
  `CREATE INDEX IF NOT EXISTS idx_songs_sourceType ON songs(sourceType)`,
  `CREATE INDEX IF NOT EXISTS idx_songs_sourceId ON songs(sourceId)`,
  `CREATE INDEX IF NOT EXISTS idx_songs_album ON songs(album)`,
  `CREATE INDEX IF NOT EXISTS idx_songs_artist ON songs(artist)`,
  `CREATE TABLE IF NOT EXISTS playlists (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    createdAt INTEGER DEFAULT 0
  )`,
  `CREATE TABLE IF NOT EXISTS playlist_songs (
    playlistId TEXT NOT NULL,
    songId TEXT NOT NULL,
    position INTEGER DEFAULT 0,
    PRIMARY KEY (playlistId, songId)
  )`,
  `CREATE INDEX IF NOT EXISTS idx_ps_playlistId ON playlist_songs(playlistId)`,
  `CREATE TABLE IF NOT EXISTS play_history (
    id TEXT PRIMARY KEY,
    songId TEXT NOT NULL,
    playedAt INTEGER DEFAULT 0,
    positionMs INTEGER DEFAULT 0
  )`,
  `CREATE INDEX IF NOT EXISTS idx_ph_playedAt ON play_history(playedAt)`,
  `CREATE TABLE IF NOT EXISTS favorites (
    songId TEXT PRIMARY KEY,
    addedAt INTEGER DEFAULT 0
  )`,
  `CREATE TABLE IF NOT EXISTS downloads (
    id TEXT PRIMARY KEY,
    songId TEXT NOT NULL,
    title TEXT DEFAULT '',
    targetPath TEXT DEFAULT '',
    status TEXT DEFAULT 'PENDING',
    totalBytes INTEGER DEFAULT 0,
    downloadedBytes INTEGER DEFAULT 0,
    progress INTEGER DEFAULT 0,
    errorCode TEXT DEFAULT '',
    createdAt INTEGER DEFAULT 0,
    updatedAt INTEGER DEFAULT 0
  )`,
  `CREATE INDEX IF NOT EXISTS idx_dl_status ON downloads(status)`,
  `CREATE TABLE IF NOT EXISTS lyric_tokens (
    songId TEXT PRIMARY KEY,
    title TEXT DEFAULT '',
    artist TEXT DEFAULT '',
    token TEXT DEFAULT '',
    source TEXT DEFAULT '',
    updatedAt INTEGER DEFAULT 0
  )`
];

/** 安全读取列：列不存在时返回默认值，避免 getXxx(-1) 抛异常。 */
function getStringSafe(rs: relationalStore.ResultSet, column: string): string {
  const idx: number = rs.getColumnIndex(column);
  return idx < 0 ? '' : rs.getString(idx);
}

function getLongSafe(rs: relationalStore.ResultSet, column: string): number {
  const idx: number = rs.getColumnIndex(column);
  return idx < 0 ? 0 : rs.getLong(idx);
}

function sourceTypeFrom(value: string): SourceType {
  if (value === SourceType.SMB) return SourceType.SMB;
  if (value === SourceType.WEBDAV) return SourceType.WEBDAV;
  if (value === SourceType.FNOS) return SourceType.FNOS;
  if (value === SourceType.ONLINE) return SourceType.ONLINE;
  return SourceType.LOCAL;
}

function downloadStatusFrom(value: string): DownloadStatus {
  if (value === DownloadStatus.RUNNING) return DownloadStatus.RUNNING;
  if (value === DownloadStatus.PAUSED) return DownloadStatus.PAUSED;
  if (value === DownloadStatus.COMPLETED) return DownloadStatus.COMPLETED;
  if (value === DownloadStatus.FAILED) return DownloadStatus.FAILED;
  if (value === DownloadStatus.CANCELED) return DownloadStatus.CANCELED;
  return DownloadStatus.PENDING;
}

/** 从 ResultSet 当前行构造 Song。 */
function songFromRow(rs: relationalStore.ResultSet): Song {
  const song: Song = emptySong();
  song.id = getStringSafe(rs, 'id');
  song.title = getStringSafe(rs, 'title');
  song.uri = getStringSafe(rs, 'uri');
  song.sourceType = sourceTypeFrom(getStringSafe(rs, 'sourceType'));
  song.artist = getStringSafe(rs, 'artist');
  song.album = getStringSafe(rs, 'album');
  song.durationMs = getLongSafe(rs, 'durationMs');
  song.sourceId = getStringSafe(rs, 'sourceId');
  song.folder = getStringSafe(rs, 'folder');
  song.artworkUri = getStringSafe(rs, 'artworkUri');
  song.lyricsUri = getStringSafe(rs, 'lyricsUri');
  song.sizeBytes = getLongSafe(rs, 'sizeBytes');
  song.lastModified = getLongSafe(rs, 'lastModified');
  song.mimeType = getStringSafe(rs, 'mimeType');
  song.sampleRate = getLongSafe(rs, 'sampleRate');
  song.bitrate = getLongSafe(rs, 'bitrate');
  song.channels = getLongSafe(rs, 'channels');
  song.isFavorite = getLongSafe(rs, 'isFavorite') !== 0;
  song.addedAt = getLongSafe(rs, 'addedAt');
  return song;
}

/** Song → ValuesBucket（boolean 转 0/1，对齐 SQLite 存储）。 */
function songToBucket(song: Song): relationalStore.ValuesBucket {
  const bucket: relationalStore.ValuesBucket = {
    'id': song.id,
    'title': song.title,
    'uri': song.uri,
    'artist': song.artist,
    'album': song.album,
    'durationMs': song.durationMs,
    'sourceType': song.sourceType,
    'sourceId': song.sourceId,
    'folder': song.folder,
    'artworkUri': song.artworkUri,
    'lyricsUri': song.lyricsUri,
    'sizeBytes': song.sizeBytes,
    'lastModified': song.lastModified,
    'mimeType': song.mimeType,
    'sampleRate': song.sampleRate,
    'bitrate': song.bitrate,
    'channels': song.channels,
    'isFavorite': song.isFavorite ? 1 : 0,
    'addedAt': song.addedAt
  };
  return bucket;
}

export class RdbDatabase {
  private store: relationalStore.RdbStore | undefined = undefined;

  /** 绑定 Context 并初始化表结构（幂等）。 */
  async init(context: common.Context): Promise<void> {
    if (this.store !== undefined) {
      return;
    }
    const config: relationalStore.StoreConfig = {
      name: DB_NAME,
      securityLevel: relationalStore.SecurityLevel.S1
    };
    this.store = await relationalStore.getRdbStore(context, config);
    for (const sql of CREATE_TABLES) {
      await this.store.executeSql(sql);
    }
  }

  private requireStore(): relationalStore.RdbStore {
    if (this.store === undefined) {
      throw new Error('RdbDatabase 尚未初始化');
    }
    return this.store;
  }

  // ===== 歌曲表 =====

  /** 写入/替换单首歌（upsert）。 */
  async putSong(song: Song): Promise<void> {
    const values: relationalStore.ValuesBucket = songToBucket(song);
    await this.requireStore().insert(
      'songs', values, relationalStore.ConflictResolution.ON_CONFLICT_REPLACE
    );
  }

  /** 批量写歌（事务），用于扫描结果一次性落库。 */
  async putSongs(songs: Song[]): Promise<void> {
    const store: relationalStore.RdbStore = this.requireStore();
    store.beginTransaction();
    try {
      for (const song of songs) {
        await store.insert(
          'songs', songToBucket(song), relationalStore.ConflictResolution.ON_CONFLICT_REPLACE
        );
      }
      store.commit();
    } catch (error) {
      store.rollBack();
      const e: BusinessError = error as BusinessError;
      throw new Error(`数据库事务失败：${e.message}`);
    }
  }

  /** 查询全部歌曲。 */
  async allSongs(): Promise<Song[]> {
    const rs: relationalStore.ResultSet = await this.requireStore().querySql('SELECT * FROM songs');
    const out: Song[] = [];
    try {
      while (rs.goToNextRow()) {
        out.push(songFromRow(rs));
      }
    } finally {
      rs.close();
    }
    return out;
  }

  /**
   * 按 id 批量查询（FAV-06）：分批每批 <= ID_CHUNK，规避 SQLite 变量上限。
   * 空洞 id 自动忽略；返回顺序不承诺与入参一致（调用方按需重排）。
   */
  async songsByIds(ids: string[]): Promise<Song[]> {
    if (ids.length === 0) {
      return [];
    }
    const out: Song[] = [];
    for (let start: number = 0; start < ids.length; start += ID_CHUNK) {
      const chunk: string[] = ids.slice(start, start + ID_CHUNK);
      const placeholders: string = chunk.map((): string => '?').join(',');
      const sql: string = `SELECT * FROM songs WHERE id IN (${placeholders})`;
      const bindArgs: relationalStore.ValueType[] = chunk.slice();
      const rs: relationalStore.ResultSet = await this.requireStore().querySql(sql, bindArgs);
      try {
        while (rs.goToNextRow()) {
          out.push(songFromRow(rs));
        }
      } finally {
        rs.close();
      }
    }
    return out;
  }

  /** 按 sourceId 批量删除该源所有曲目（SRC-21 连通翻转清库）。 */
  async deleteSongsBySourceId(sourceId: string): Promise<void> {
    await this.requireStore().executeSql('DELETE FROM songs WHERE sourceId = ?', [sourceId]);
  }

  /** 取某音源当前全部曲目 id（整源替换前的旧 id 快照，BUG-20261221-105/106/107）。 */
  async songIdsBySourceId(sourceId: string): Promise<string[]> {
    const rs: relationalStore.ResultSet = await this.requireStore().querySql(
      'SELECT id FROM songs WHERE sourceId = ?', [sourceId]
    );
    const out: string[] = [];
    try {
      while (rs.goToNextRow()) {
        out.push(getStringSafe(rs, 'id'));
      }
    } finally {
      rs.close();
    }
    return out;
  }

  /** 按 id 批量删除曲目（只删曲库记录；不删源文件）。分批规避 SQLite 变量上限。 */
  async deleteSongsByIds(ids: string[]): Promise<void> {
    const store: relationalStore.RdbStore = this.requireStore();
    for (let start: number = 0; start < ids.length; start += ID_CHUNK) {
      const chunk: string[] = ids.slice(start, start + ID_CHUNK);
      const placeholders: string = chunk.map((): string => '?').join(',');
      store.beginTransaction();
      try {
        await store.executeSql(`DELETE FROM songs WHERE id IN (${placeholders})`, chunk);
        await store.executeSql(`DELETE FROM favorites WHERE songId IN (${placeholders})`, chunk);
        store.commit();
      } catch (error) {
        store.rollBack();
        const e: BusinessError = error as BusinessError;
      throw new Error(`数据库事务失败：${e.message}`);
      }
    }
  }

  /** 按显式 id 快照清理歌单引用（断连/过期差集专用，BUG-20261221-106/107）。 */
  async purgePlaylistSongsByIds(ids: string[]): Promise<void> {
    for (let start: number = 0; start < ids.length; start += ID_CHUNK) {
      const chunk: string[] = ids.slice(start, start + ID_CHUNK);
      const placeholders: string = chunk.map((): string => '?').join(',');
      await this.requireStore().executeSql(
        `DELETE FROM playlist_songs WHERE songId IN (${placeholders})`, chunk
      );
    }
  }

  /** 去重清理：仅从曲库表移除记录，绝不删源文件（DUP-08 / DL-08）。 */
  async deleteSongById(songId: string): Promise<void> {
    const store: relationalStore.RdbStore = this.requireStore();
    store.beginTransaction();
    try {
      await store.executeSql('DELETE FROM songs WHERE id = ?', [songId]);
      await store.executeSql('DELETE FROM playlist_songs WHERE songId = ?', [songId]);
      await store.executeSql('DELETE FROM favorites WHERE songId = ?', [songId]);
      store.commit();
    } catch (error) {
      store.rollBack();
      const e: BusinessError = error as BusinessError;
      throw new Error(`数据库事务失败：${e.message}`);
    }
  }

  /** 收藏取反并持久化（FAV-03），返回取反后状态。同步确认写入完成后再返回。 */
  async toggleFavorite(songId: string): Promise<boolean> {
    const store: relationalStore.RdbStore = this.requireStore();
    const rs: relationalStore.ResultSet = await store.querySql(
      'SELECT isFavorite FROM songs WHERE id = ?', [songId]
    );
    let current: boolean = false;
    try {
      if (rs.goToNextRow()) {
        current = getLongSafe(rs, 'isFavorite') !== 0;
      }
    } finally {
      rs.close();
    }
    const nextValue: number = current ? 0 : 1;
    await store.executeSql('UPDATE songs SET isFavorite = ? WHERE id = ?', [nextValue, songId]);
    return !current;
  }

  /** 收藏列表（FAV-03）。 */
  async favoriteSongs(): Promise<Song[]> {
    const rs: relationalStore.ResultSet = await this.requireStore().querySql(
      'SELECT * FROM songs WHERE isFavorite = 1'
    );
    const out: Song[] = [];
    try {
      while (rs.goToNextRow()) {
        out.push(songFromRow(rs));
      }
    } finally {
      rs.close();
    }
    return out;
  }

  // ===== 歌单表 =====

  async createPlaylist(playlist: Playlist): Promise<void> {
    const values: relationalStore.ValuesBucket = {
      'id': playlist.id, 'name': playlist.name, 'createdAt': playlist.createdAt
    };
    await this.requireStore().insert('playlists', values);
  }

  async renamePlaylist(id: string, name: string): Promise<void> {
    await this.requireStore().executeSql('UPDATE playlists SET name = ? WHERE id = ?', [name, id]);
  }

  async deletePlaylist(id: string): Promise<void> {
    const store: relationalStore.RdbStore = this.requireStore();
    store.beginTransaction();
    try {
      await store.executeSql('DELETE FROM playlist_songs WHERE playlistId = ?', [id]);
      await store.executeSql('DELETE FROM playlists WHERE id = ?', [id]);
      store.commit();
    } catch (error) {
      store.rollBack();
      const e: BusinessError = error as BusinessError;
      throw new Error(`数据库事务失败：${e.message}`);
    }
  }

  async allPlaylists(): Promise<Playlist[]> {
    const rs: relationalStore.ResultSet = await this.requireStore().querySql(
      'SELECT * FROM playlists ORDER BY createdAt ASC'
    );
    const out: Playlist[] = [];
    try {
      while (rs.goToNextRow()) {
        out.push({
          id: getStringSafe(rs, 'id'),
          name: getStringSafe(rs, 'name'),
          createdAt: getLongSafe(rs, 'createdAt')
        });
      }
    } finally {
      rs.close();
    }
    return out;
  }

  /** 歌单加歌（FAV-02），返回歌单内歌曲数量。重复加歌忽略。 */
  async addPlaylistSong(playlistId: string, songId: string): Promise<number> {
    const values: relationalStore.ValuesBucket = {
      'playlistId': playlistId, 'songId': songId, 'position': 0
    };
    await this.requireStore().insert(
      'playlist_songs', values, relationalStore.ConflictResolution.ON_CONFLICT_IGNORE
    );
    return this.countPlaylistSongs(playlistId);
  }

  async removePlaylistSong(playlistId: string, songId: string): Promise<number> {
    await this.requireStore().executeSql(
      'DELETE FROM playlist_songs WHERE playlistId = ? AND songId = ?', [playlistId, songId]
    );
    return this.countPlaylistSongs(playlistId);
  }

  /** 取歌单内歌曲 id（有序）；批量查询实体由 songsByIds 承担。 */
  async playlistSongIds(playlistId: string): Promise<string[]> {
    const rs: relationalStore.ResultSet = await this.requireStore().querySql(
      'SELECT songId FROM playlist_songs WHERE playlistId = ? ORDER BY position ASC', [playlistId]
    );
    const out: string[] = [];
    try {
      while (rs.goToNextRow()) {
        out.push(getStringSafe(rs, 'songId'));
      }
    } finally {
      rs.close();
    }
    return out;
  }

  /**
   * 连通翻转：移除歌单引用中属于某源的所有歌曲（SRC-21）。
   * BUG-20261221-106/107：调用方必须在「删 songs 之前」取旧 id 快照并作为
   * explicitIds 传入；否则本方法反查 songs 表得到的只剩新曲目，会误删/漏删引用。
   */
  async purgeSourceFromPlaylists(sourceId: string, explicitIds?: string[]): Promise<void> {
    const ids: string[] = explicitIds ?? await this.songIdsBySourceId(sourceId);
    await this.purgePlaylistSongsByIds(ids);
  }

  private async countPlaylistSongs(playlistId: string): Promise<number> {
    const rs: relationalStore.ResultSet = await this.requireStore().querySql(
      'SELECT COUNT(*) AS c FROM playlist_songs WHERE playlistId = ?', [playlistId]
    );
    let count: number = 0;
    try {
      if (rs.goToNextRow()) {
        count = getLongSafe(rs, 'c');
      }
    } finally {
      rs.close();
    }
    return count;
  }

  // ===== 播放历史表 =====

  /** 记录/刷新播放历史（FAV-04）：同一首歌仅保留最新一条。 */
  async touchPlayHistory(history: PlayHistory): Promise<void> {
    const values: relationalStore.ValuesBucket = {
      'id': history.id.length > 0 ? history.id : history.songId,
      'songId': history.songId,
      'playedAt': history.playedAt,
      'positionMs': history.positionMs
    };
    await this.requireStore().insert(
      'play_history', values, relationalStore.ConflictResolution.ON_CONFLICT_REPLACE
    );
  }

  /** 最近播放：按 playedAt 降序，最多 limit 条。 */
  async recentHistory(limit: number): Promise<PlayHistory[]> {
    const rs: relationalStore.ResultSet = await this.requireStore().querySql(
      'SELECT * FROM play_history ORDER BY playedAt DESC LIMIT ?', [limit]
    );
    const out: PlayHistory[] = [];
    try {
      while (rs.goToNextRow()) {
        out.push({
          id: getStringSafe(rs, 'id'),
          songId: getStringSafe(rs, 'songId'),
          playedAt: getLongSafe(rs, 'playedAt'),
          positionMs: getLongSafe(rs, 'positionMs')
        });
      }
    } finally {
      rs.close();
    }
    return out;
  }

  // ===== 下载表 =====

  /** 保存下载任务状态（DL-04）。 */
  async putDownload(task: DownloadTask): Promise<void> {
    const values: relationalStore.ValuesBucket = {
      'id': task.id,
      'songId': task.songId,
      'title': task.title,
      'targetPath': task.targetPath,
      'status': task.status,
      'totalBytes': task.totalBytes,
      'downloadedBytes': task.downloadedBytes,
      'progress': task.progress,
      'errorCode': task.errorCode,
      'createdAt': task.createdAt,
      'updatedAt': task.updatedAt
    };
    await this.requireStore().insert(
      'downloads', values, relationalStore.ConflictResolution.ON_CONFLICT_REPLACE
    );
  }

  async allDownloads(): Promise<DownloadTask[]> {
    const rs: relationalStore.ResultSet = await this.requireStore().querySql(
      'SELECT * FROM downloads ORDER BY createdAt DESC'
    );
    const out: DownloadTask[] = [];
    try {
      while (rs.goToNextRow()) {
        const task: DownloadTask = {
          id: getStringSafe(rs, 'id'),
          songId: getStringSafe(rs, 'songId'),
          title: getStringSafe(rs, 'title'),
          targetPath: getStringSafe(rs, 'targetPath'),
          status: downloadStatusFrom(getStringSafe(rs, 'status')),
          totalBytes: getLongSafe(rs, 'totalBytes'),
          downloadedBytes: getLongSafe(rs, 'downloadedBytes'),
          progress: getLongSafe(rs, 'progress'),
          errorCode: getStringSafe(rs, 'errorCode'),
          createdAt: getLongSafe(rs, 'createdAt'),
          updatedAt: getLongSafe(rs, 'updatedAt')
        };
        out.push(task);
      }
    } finally {
      rs.close();
    }
    return out;
  }

  // ===== 歌词 token 表（LYRIC-13）=====

  /**
   * 保存搜索源歌词 token：按 songId 与 标题|艺人 双键可查。
   * 这里以 songId 为主键，另存 title/artist 供标题回退查询。
   */
  async putLyricToken(songId: string, title: string, artist: string, token: string, source: string): Promise<void> {
    const values: relationalStore.ValuesBucket = {
      'songId': songId,
      'title': title,
      'artist': artist,
      'token': token,
      'source': source,
      'updatedAt': Date.now()
    };
    await this.requireStore().insert(
      'lyric_tokens', values, relationalStore.ConflictResolution.ON_CONFLICT_REPLACE
    );
  }

  /** 按 songId 取 token；无记录返回空串。 */
  async lyricTokenBySongId(songId: string): Promise<string> {
    const rs: relationalStore.ResultSet = await this.requireStore().querySql(
      'SELECT token FROM lyric_tokens WHERE songId = ?', [songId]
    );
    let token: string = '';
    try {
      if (rs.goToNextRow()) {
        token = getStringSafe(rs, 'token');
      }
    } finally {
      rs.close();
    }
    return token;
  }

  /** 批量取 token（按 songId），分批规避变量上限。返回 songId→token 映射。 */
  async lyricTokensBySongIds(songIds: string[]): Promise<Map<string, string>> {
    const out: Map<string, string> = new Map<string, string>();
    for (let start: number = 0; start < songIds.length; start += ID_CHUNK) {
      const chunk: string[] = songIds.slice(start, start + ID_CHUNK);
      const placeholders: string = chunk.map((): string => '?').join(',');
      const rs: relationalStore.ResultSet = await this.requireStore().querySql(
        `SELECT songId, token FROM lyric_tokens WHERE songId IN (${placeholders})`, chunk
      );
      try {
        while (rs.goToNextRow()) {
          out.set(getStringSafe(rs, 'songId'), getStringSafe(rs, 'token'));
        }
      } finally {
        rs.close();
      }
    }
    return out;
  }
}

/** 全局单例，由 EntryAbility.onCreate 注入 Context 并调用 init。 */
export const rdbDatabase: RdbDatabase = new RdbDatabase();
