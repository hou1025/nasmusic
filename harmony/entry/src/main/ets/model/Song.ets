// 统一歌曲模型与音源枚举，字段与 Android 端 core/Models.kt 对齐。
// Android 的 nullable 字段（artworkUri/lyricsUri）在此用空串表示“无”，避免跨端 null 语义差异。
// 变更：SRC-01 补 addedAt（对齐 SongEntity.addedAt）；isNas 语义修正为仅 SMB/WEBDAV/FNOS。
// 依据：差异表 SRC-01 + 团长裁决变更单 CC-01 第 1 条。待 DevEco 编译验证。

/** 与 Android SourceType 一致；ONLINE 为 Android 内核组正在接入的 Subsonic 兼容在线音源。 */
export enum SourceType {
  LOCAL = 'LOCAL',
  SMB = 'SMB',
  WEBDAV = 'WEBDAV',
  FNOS = 'FNOS',
  ONLINE = 'ONLINE'
}

export interface Song {
  id: string;
  title: string;
  /** 本地为 file:// 或 mediaLibrary uri；网络音源为服务端返回的相对路径或完整 URL。 */
  uri: string;
  sourceType: SourceType;
  artist: string;
  album: string;
  durationMs: number;
  sourceId: string;
  folder: string;
  artworkUri: string;
  lyricsUri: string;
  sizeBytes: number;
  lastModified: number;
  mimeType: string;
  /** 音质字段，与 Android core/Models.kt 对齐；未知时为 0。 */
  sampleRate: number;
  bitrate: number;
  channels: number;
  isFavorite: boolean;
  /** 加入曲库时间戳（毫秒），对齐 SongEntity.addedAt；0 表示未知。 */
  addedAt: number;
}

/** 构造占位歌曲，供播放条在未选歌时渲染。 */
export function emptySong(): Song {
  return {
    id: '', title: '未选择歌曲', uri: '', sourceType: SourceType.LOCAL,
    artist: '', album: '', durationMs: 0, sourceId: '', folder: '',
    artworkUri: '', lyricsUri: '', sizeBytes: 0, lastModified: 0,
    mimeType: '', sampleRate: 0, bitrate: 0, channels: 0, isFavorite: false,
    addedAt: 0
  };
}

/**
 * 是否 NAS 音源：仅 SMB/WEBDAV/FNOS 需要缓存与私有 URI 重写。
 * ONLINE（在线直链）与 LOCAL 都不是 NAS —— 与 Android Song.isNas 逐项一致。
 * SRC-01 修正：原实现误把 ONLINE 归入 NAS，已按差异表与 CC-01 更正。
 */
export function isNas(song: Song): boolean {
  return song.sourceType === SourceType.SMB ||
    song.sourceType === SourceType.WEBDAV ||
    song.sourceType === SourceType.FNOS;
}

/** 与 Android Song.sourceLabel 一致，用于列表副标题与锁屏信息。 */
export function sourceLabel(type: SourceType): string {
  switch (type) {
    case SourceType.LOCAL:
      return '本地';
    case SourceType.SMB:
      return 'NAS · SMB';
    case SourceType.WEBDAV:
      return 'NAS · WebDAV';
    case SourceType.FNOS:
      return '飞牛音乐';
    case SourceType.ONLINE:
      return '在线曲库';
    default:
      return '未知来源';
  }
}

/**
 * 展示用歌手：非本地音源附加来源标识，与 Android toMediaItem() 的策略保持一致。
 * 注意：此处按“非 LOCAL”判定（含 ONLINE），不能用 isNas()——后者仅含 SMB/WEBDAV/FNOS，
 * 用于缓存/URI 重写语义，与锁屏副标题口径不同。
 */
export function displayArtist(song: Song): string {
  const base: string = song.artist.length > 0 ? song.artist : '未知歌手';
  return song.sourceType !== SourceType.LOCAL ? `${base} · ${sourceLabel(song.sourceType)}` : base;
}

/**
 * 转换为 AVPlayer 可用的播放地址。
 * - 本地 / SMB / WebDAV：uri 已是可直接访问的地址，原样返回。
 * - ONLINE：相对路径与 baseUrl 拼接（Android 端同契约）。
 * - FNOS：uri 应为 FnosApi.streamUrl() 生成的带签名地址；因需 authx 头，
 *   真机播放需要本地代理或自定义数据源，见 FnosApi.ets 的 TODO 边界。
 */
export function toPlaybackUri(song: Song, onlineBaseUrl: string = ''): string {
  if (song.sourceType === SourceType.ONLINE && onlineBaseUrl.length > 0 && !song.uri.startsWith('http')) {
    const base: string = onlineBaseUrl.endsWith('/') ? onlineBaseUrl.slice(0, -1) : onlineBaseUrl;
    const path: string = song.uri.startsWith('/') ? song.uri : `/${song.uri}`;
    return `${base}${path}`;
  }
  return song.uri;
}

/** 显式字段拷贝：ArkTS 不支持对象展开（arkts-no-spread），用本函数替代 {...song}。 */
export function cloneSong(s: Song): Song {
  return {
    id: s.id, title: s.title, uri: s.uri, sourceType: s.sourceType,
    artist: s.artist, album: s.album, durationMs: s.durationMs,
    sourceId: s.sourceId, folder: s.folder, artworkUri: s.artworkUri,
    lyricsUri: s.lyricsUri, sizeBytes: s.sizeBytes, lastModified: s.lastModified,
    mimeType: s.mimeType, sampleRate: s.sampleRate, bitrate: s.bitrate,
    channels: s.channels, isFavorite: s.isFavorite, addedAt: s.addedAt
  };
}
