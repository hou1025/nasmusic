// 职责：音源扫描与连通翻转编排（SRC-04/05/06/07/08/12/21/22、安卓 BUG-02 规避）。
// 整源替换语义：只在「扫描成功且非空」时删除该源旧记录再写入，避免首次失败/空结果误删曲库
// （安卓 BUG-02 的曲库腐化风险）；取消扫描不写回部分结果（SRC-12）。
// 连通翻转：首次探测只建基线不删库；OFFLINE→ 清库 + 清歌单引用 + 清播放队列，ONLINE→ 重扫。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import { hilog } from '@kit.PerformanceAnalysisKit';
import util from '@ohos.util';
import { Song, SourceType, emptySong , cloneSong } from '../model/Song';
import { NasSource } from '../model/NasSource';
import { musicLibrary } from '../services/MusicLibrary';
import { FnosApi, FnosTrack, TrackPage, FnosConnectionResult } from '../services/FnosApi';
import { OnlineMusicApi, ConnectionResult } from '../services/OnlineMusicApi';
import { WebDavClient, WebDavEntry } from '../services/net/WebDavClient';
import { Smb2Browser, SmbEntry, isAudioName, smbUri } from '../services/net/SmbClient';
import { rdbDatabase } from '../services/store/RdbDatabase';
import { libraryStore, ScanProgress, emptyScanProgress, Connectivity } from '../state/LibraryStore';
import { playbackStore } from '../state/PlaybackStore';
import { messageFor, ErrorCodes } from '../services/ErrorMapper';
import { filterAllowed } from '../core/LibraryFilter';
import { fnosApiFor } from './StreamUriResolver';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'NasScanner';
const FNOS_PAGE_SIZE: number = 200;
const MAX_SCAN_DEPTH: number = 12;

export type ShouldStop = () => boolean;
export type ScanProgressListener = (progress: ScanProgress) => void;

/** 生成稳定 id：同一音源同一路径多次扫描得到同一 id，避免收藏/歌单引用断裂。 */
export function stableSongId(source: NasSource | undefined, path: string): string {
  const sourceKey: string = source === undefined ? 'local' : source.id;
  return `s:${sourceKey}:${path}`;
}

/** 从文件名推导标题/歌手（无标签时的保守回退）。 */
export function titleFromName(name: string): string {
  const dot: number = name.lastIndexOf('.');
  const base: string = dot < 0 ? name : name.substring(0, dot);
  const split: number = base.indexOf(' - ');
  return split > 0 ? base.substring(split + 3).trim() : base.trim();
}

export function artistFromName(name: string): string {
  const dot: number = name.lastIndexOf('.');
  const base: string = dot < 0 ? name : name.substring(0, dot);
  const split: number = base.indexOf(' - ');
  return split > 0 ? base.substring(0, split).trim() : '';
}

function baseSong(source: NasSource | undefined, path: string): Song {
  const song: Song = emptySong();
  song.id = stableSongId(source, path);
  song.title = titleFromName(path.substring(path.lastIndexOf('/') + 1));
  song.artist = artistFromName(path.substring(path.lastIndexOf('/') + 1));
  song.uri = path;
  song.sourceId = source === undefined ? '' : source.id;
  song.sourceType = source === undefined ? SourceType.LOCAL : source.type;
  song.addedAt = Date.now();
  return song;
}

export class NasScanner {
  private cancelled: boolean = false;

  cancel(): void {
    this.cancelled = true;
    libraryStore.intentCancelScan();
  }

  private shouldStop(): boolean {
    return this.cancelled || !libraryStore.scan.running;
  }

  private report(sourceId: string, scanned: number, found: number, current: string,
    message: string, errorCode: string, listener: ScanProgressListener): void {
    const progress: ScanProgress = emptyScanProgress();
    progress.running = !this.shouldStop();
    progress.sourceId = sourceId;
    progress.scanned = scanned;
    progress.found = found;
    progress.current = current;
    progress.message = message;
    progress.errorCode = errorCode;
    libraryStore.intentUpdateScan(progress);
    listener(progress);
  }

  /** 冷启动/手动全量扫描；返回写库后的可见曲库。 */
  async scanAll(sources: NasSource[], listener: ScanProgressListener = (): void => {}): Promise<Song[]> {
    this.cancelled = false;
    const start: ScanProgress = emptyScanProgress();
    start.running = true;
    start.message = '正在扫描音源';
    libraryStore.intentUpdateScan(start);

    let collected: Song[] = await this.scanLocal(listener);
    for (const source of sources) {
      if (this.shouldStop()) {
        break;
      }
      try {
        const songs: Song[] = await this.scanSource(source, listener);
        await this.applyScanResults(source.id, songs);
      } catch (error) {
        const e: Error = error as Error;
        hilog.error(DOMAIN, TAG, 'scan source %{public}s failed: %{public}s', source.id, e.message);
        // 部分目录失败：保留上次曲库（E-SCAN-001），不删库不写部分结果。
        this.report(source.id, 0, 0, '', messageFor(ErrorCodes.SCAN_PARTIAL),
          ErrorCodes.SCAN_PARTIAL, listener);
      }
    }
    if (this.cancelled) {
      return libraryStore.songs;
    }
    const all: Song[] = await rdbDatabase.allSongs();
    collected = filterAllowed(all, libraryStore.filter);
    libraryStore.songs = collected;
    this.report('', collected.length, collected.length, '', '扫描完成', '', listener);
    return collected;
  }

  private async scanLocal(listener: ScanProgressListener): Promise<Song[]> {
    const songs: Song[] = await musicLibrary.scanLocalSongs();
    for (const song of songs) {
      song.sourceId = '';
      if (song.id.length === 0) {
        song.id = stableSongId(undefined, song.uri);
      }
      song.addedAt = song.addedAt > 0 ? song.addedAt : Date.now();
    }
    this.report('', songs.length, songs.length, '', `本地 ${songs.length} 首`, '', listener);
    if (songs.length > 0) {
      await rdbDatabase.putSongs(songs);
    }
    return songs;
  }

  /** 按音源类型分派扫描（SRC-04~08）。 */
  async scanSource(source: NasSource, listener: ScanProgressListener = (): void => {}): Promise<Song[]> {
    switch (source.type) {
      case SourceType.SMB:
        return await this.scanSmb(source, listener);
      case SourceType.WEBDAV:
        return await this.scanWebDav(source, listener);
      case SourceType.FNOS:
        return await this.scanFnos(source, listener);
      case SourceType.ONLINE:
        return await this.scanOnline(source, listener);
      default:
        return await this.scanLocal(listener);
    }
  }

  // ===== SMB（CC-01-Q03 纯 ArkTS SMB2）=====

  private async scanSmb(source: NasSource, listener: ScanProgressListener): Promise<Song[]> {
    let password: string = '';
    if (!source.anonymous && source.passwordEncrypted.length > 0) {
      password = await musicLibrary.decryptPassword(source.passwordEncrypted);
    }
    const browser: Smb2Browser = new Smb2Browser();
    const out: Song[] = [];
    const queue: string[] = [source.rootPath.replace(/^\/+/, '')];
    let depthLeft: number = MAX_SCAN_DEPTH;
    await browser.connect(source, password);
    try {
      while (queue.length > 0 && depthLeft > 0 && !this.shouldStop() && out.length < 20000) {
        const path: string = queue.shift() ?? '';
        const entries: SmbEntry[] = await browser.list(path);
        depthLeft--;
        for (const entry of entries) {
          if (entry.isDirectory) {
            queue.push(entry.path);
          } else if (isAudioName(entry.name)) {
            const song: Song = baseSong(source, entry.path);
            song.title = titleFromName(entry.name);
            song.artist = artistFromName(entry.name);
            song.uri = smbUri(source, entry.path);
            song.sizeBytes = entry.sizeBytes;
            song.lastModified = entry.lastModified;
            song.folder = path;
            out.push(song);
            this.report(source.id, out.length, out.length, song.title, '', '', listener);
          }
        }
      }
    } finally {
      await browser.close();
    }
    return out;
  }

  // ===== WebDAV =====

  private async scanWebDav(source: NasSource, listener: ScanProgressListener): Promise<Song[]> {
    let password: string = '';
    if (!source.anonymous && source.passwordEncrypted.length > 0) {
      password = await musicLibrary.decryptPassword(source.passwordEncrypted);
    }
    const client: WebDavClient = new WebDavClient(webDavBaseUrl(source), source.username, password);
    const out: Song[] = [];
    await client.scanAudio(source.rootPath, MAX_SCAN_DEPTH,
      (entry: WebDavEntry, url: string): void => {
        const song: Song = baseSong(source, url);
        song.title = titleFromName(entry.href);
        song.artist = artistFromName(entry.href);
        song.uri = url;
        song.sizeBytes = entry.contentLength;
        song.lastModified = entry.lastModified;
        song.mimeType = entry.contentType;
        song.folder = entry.href.substring(0, entry.href.lastIndexOf('/'));
        out.push(song);
        this.report(source.id, out.length, out.length, song.title, '', '', listener);
      },
      (): boolean => this.shouldStop());
    return out;
  }

  // ===== FNOS =====

  private async scanFnos(source: NasSource, listener: ScanProgressListener): Promise<Song[]> {
    const api: FnosApi = await fnosApiFor(source);
    const out: Song[] = [];
    let page: number = 1;
    while (!this.shouldStop()) {
      const result: TrackPage = await api.tracks(page, FNOS_PAGE_SIZE);
      for (const track of result.list) {
        const song: Song = fnosTrackToSong(source, api, track);
        out.push(song);
        this.report(source.id, out.length, out.length, song.title, '', '', listener);
      }
      if (result.list.length < FNOS_PAGE_SIZE || (result.total > 0 && out.length >= result.total)) {
        break;
      }
      page++;
    }
    return out;
  }

  // ===== Subsonic / ONLINE =====

  private async scanOnline(source: NasSource, listener: ScanProgressListener): Promise<Song[]> {
    let password: string = '';
    if (!source.anonymous && source.passwordEncrypted.length > 0) {
      password = await musicLibrary.decryptPassword(source.passwordEncrypted);
    }
    const api: OnlineMusicApi = new OnlineMusicApi(source.baseUrl, source.username, password);
    const songs: Song[] = await api.search3('', 500);
    const out: Song[] = [];
    for (const item of songs) {
      const song: Song = baseSong(source, item.uri);
      song.title = item.title;
      song.artist = item.artist;
      song.album = item.album;
      song.durationMs = item.durationMs;
      song.uri = item.uri;
      song.sizeBytes = item.sizeBytes;
      song.mimeType = item.mimeType;
      out.push(song);
      this.report(source.id, out.length, out.length, song.title, '', '', listener);
    }
    return out;
  }

  /**
   * 整源替换（安卓 BUG-02 规避 + BUG-20261221-105/106 修复）：
   *   1) 仅当本次结果非空才写回；空结果/异常一律保留上次曲库，绝不误删；
   *   2) 按 id upsert，合并旧 isFavorite（不再先删后插导致收藏清零，AC-FAV-03）；
   *   3) 只清理「旧 id 快照 − 本次新 id」差集对应的曲目与歌单引用，
   *      绝不清理仍在曲库里的曲目引用（AC-SRC-21 / FAV-02）。
   */
  async applyScanResults(sourceId: string, songs: Song[]): Promise<void> {
    if (this.shouldStop()) {
      return; // 取消扫描不写回部分结果（SRC-12）。
    }
    if (songs.length === 0) {
      hilog.warn(DOMAIN, TAG, 'empty scan result for %{public}s; keep previous library', sourceId);
      return;
    }
    const oldIds: string[] = await rdbDatabase.songIdsBySourceId(sourceId);
    const newIds: Set<string> = new Set<string>();
    for (const song of songs) {
      newIds.add(song.id);
    }
    // 收藏状态合并：旧行 isFavorite 优先于扫描构造出的默认值 false。
    const existing: Song[] = await rdbDatabase.songsByIds(Array.from(newIds));
    const favorites: Map<string, boolean> = new Map<string, boolean>();
    for (const item of existing) {
      favorites.set(item.id, item.isFavorite);
    }
    const merged: Song[] = songs.map((song: Song): Song => {
      const copy: Song = cloneSong(song);
      copy.isFavorite = favorites.get(song.id) === true;
      return copy;
    });
    await rdbDatabase.putSongs(merged);
    const stale: string[] = oldIds.filter((id: string): boolean => !newIds.has(id));
    if (stale.length > 0) {
      await rdbDatabase.purgePlaylistSongsByIds(stale);
      await rdbDatabase.deleteSongsByIds(stale);
    }
    const all: Song[] = await rdbDatabase.allSongs();
    libraryStore.songs = filterAllowed(all, libraryStore.filter);
  }

  /** 探测连通性（不删库）；首次探测只建基线。 */
  async probe(source: NasSource): Promise<boolean> {
    let online: boolean = false;
    try {
      online = await this.doProbe(source);
    } catch (error) {
      online = false;
    }
    const prev: Connectivity | undefined = libraryStore.connectivity.get(source.id);
    libraryStore.intentApplyConnectivity(source.id, online);
    if (prev !== undefined && prev !== (online ? Connectivity.ONLINE : Connectivity.OFFLINE)) {
      await this.onConnectivityFlip(source.id, online);
    }
    return online;
  }

  private async doProbe(source: NasSource): Promise<boolean> {
    let password: string = '';
    if (!source.anonymous && source.passwordEncrypted.length > 0) {
      password = await musicLibrary.decryptPassword(source.passwordEncrypted);
    }
    switch (source.type) {
      case SourceType.FNOS: {
        const api: FnosApi = new FnosApi(source.baseUrl, source.username, password, source.id);
        const result: FnosConnectionResult = await api.probe();
        return result.ok;
      }
      case SourceType.ONLINE: {
        const api: OnlineMusicApi = new OnlineMusicApi(source.baseUrl, source.username, password);
        const result: ConnectionResult = await api.testConnection();
        return result.ok;
      }
      case SourceType.WEBDAV: {
        const client: WebDavClient = new WebDavClient(webDavBaseUrl(source), source.username, password);
        const entries: WebDavEntry[] = await client.propfind(source.rootPath.length > 0 ? source.rootPath : '/');
        return entries.length > 0;
      }
      case SourceType.SMB: {
        const browser: Smb2Browser = new Smb2Browser();
        await browser.connect(source, password);
        await browser.close();
        return true;
      }
      default:
        return true;
    }
  }

  /** 状态翻转：断连清库且静默，恢复重扫；首次失败不误删（SRC-21/22）。 */
  async onConnectivityFlip(sourceId: string, online: boolean): Promise<void> {
    if (!online) {
      // BUG-20261221-107：先取旧 id 快照，再删 songs，再按快照清歌单引用；
      // 顺序反了会因反查 ids 为空导致清引用恒为空操作。
      const ids: string[] = await rdbDatabase.songIdsBySourceId(sourceId);
      await rdbDatabase.purgeSourceFromPlaylists(sourceId, ids);
      await rdbDatabase.deleteSongsBySourceId(sourceId);
      playbackStore.intentRemoveBySourceId(sourceId);
      const all: Song[] = await rdbDatabase.allSongs();
      libraryStore.songs = filterAllowed(all, libraryStore.filter);
      hilog.info(DOMAIN, TAG, 'source %{public}s offline: library purged silently', sourceId);
      return;
    }
    const sources: NasSource[] = await musicLibrary.listSources();
    const target: NasSource | undefined = sources.find((s: NasSource): boolean => s.id === sourceId);
    if (target !== undefined) {
      const songs: Song[] = await this.scanSource(target);
      await this.applyScanResults(sourceId, songs);
    }
  }
}

/** WebDAV 音源基址：优先 baseUrl，缺省由 host:port 组装（局域网默认 http，CC-02 显式协议保留）。 */
export function webDavBaseUrl(source: NasSource): string {
  if (source.baseUrl.trim().length > 0) {
    return source.baseUrl.trim();
  }
  const host: string = source.host.trim();
  const port: number = source.port > 0 ? source.port : 80;
  return `http://${host}:${port}`;
}

/** FNOS 曲目 → Song：uri 用带 guid 的 streamUrl，供 StreamUriResolver 还原 guid 启动代理。 */
export function fnosTrackToSong(source: NasSource, api: FnosApi, track: FnosTrack): Song {
  const song: Song = emptySong();
  song.id = stableSongId(source, track.guid);
  song.title = track.title;
  song.artist = track.artist;
  song.album = track.album;
  song.durationMs = track.durationMs;
  song.sizeBytes = track.sizeBytes;
  song.mimeType = track.mimeType;
  song.uri = api.streamUrl(track.guid);
  song.sourceType = SourceType.FNOS;
  song.sourceId = source.id;
  song.artworkUri = track.coverId.length > 0 ? `fnos-cover://${source.id}/${track.coverId}` : '';
  song.addedAt = Date.now();
  return song;
}

/** 生成随机 id（音源/歌单等使用），与现有 util.generateRandomUUID 口径一致。 */
export function newId(): string {
  return util.generateRandomUUID();
}

/** 全局单例。 */
export const nasScanner: NasScanner = new NasScanner();
