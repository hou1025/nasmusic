// 在线音源统一模型：字段与 Android 端 core/OnlineMusicModels.kt 严格对齐。
// 方案B（纯 ArkTS 四音源）阶段1：咪咕 + 酷我；QQ / 网易云留阶段2。
// 全部为 HarmonyOS NEXT 原生 ArkTS，无 Android API、无本机 5000 服务依赖。
// 合规边界：只访问公开接口、不携带用户 Cookie、不绕过付费墙；受限曲目标 restricted=true。

/** 与 Android WebSourceKey 的 key 一致；displayName/shortName 由函数提供。 */
export enum WebSourceKey {
  NETEASE = 'netease',
  KUWO = 'kuwo',
  QQ = 'qq',
  MUSICDL = 'musicdl'
}

export function sourceDisplayName(key: WebSourceKey): string {
  switch (key) {
    case WebSourceKey.NETEASE: return '网易云音乐';
    case WebSourceKey.KUWO: return '酷我音乐';
    case WebSourceKey.QQ: return 'QQ 音乐';
    case WebSourceKey.MUSICDL: return '本机音源服务';
    default: return '未知音源';
  }
}

export function sourceShortName(key: WebSourceKey): string {
  switch (key) {
    case WebSourceKey.NETEASE: return '网易云音乐';
    case WebSourceKey.KUWO: return '酷我音乐';
    case WebSourceKey.QQ: return 'QQ音乐';
    case WebSourceKey.MUSICDL: return '咪咕音乐';
    default: return '未知';
  }
}

/** 与 Android WebSourceKey.from(key) 一致。 */
export function webSourceKeyFrom(key: string): WebSourceKey | undefined {
  for (const item of [WebSourceKey.NETEASE, WebSourceKey.KUWO, WebSourceKey.QQ, WebSourceKey.MUSICDL]) {
    if (item.toLowerCase() === key.toLowerCase()) {
      return item;
    }
  }
  return undefined;
}

/** 搜索时即可拿到直链的音频文件（对齐 OnlineAudioFile）。 */
export interface OnlineAudioFile {
  url: string;
  ext: string;
  sizeBytes: number;
  durationSec: number;
}

/** 解析直链所需的音源私有参数，仅内存保存。 */
export interface OnlineTrackExtra {
  songId: string;
  songType: string;
  hash: string;
  sqHash: string;
  hqHash: string;
  albumMid: string;
  directUrl: string;
  ext: string;
  sizeBytes: number;
  bitrate: number;
  files: OnlineAudioFile[];
  lyricUrl: string;
}

export function emptyOnlineTrackExtra(): OnlineTrackExtra {
  return {
    songId: '', songType: '', hash: '', sqHash: '', hqHash: '', albumMid: '',
    directUrl: '', ext: '', sizeBytes: 0, bitrate: 0, files: [], lyricUrl: ''
  };
}

/** 统一后的在线搜索结果（对齐 Android OnlineTrack）。uid 在一次搜索会话内唯一。 */
export interface OnlineTrack {
  uid: string;
  source: WebSourceKey;
  sourceId: string;
  title: string;
  artists: string[];
  album: string;
  durationSec: number;
  coverUrl: string;
  qualities: string[];
  extra: OnlineTrackExtra;
  /** 音源标记为付费/受限、无公开音频地址；仅用于排序与视觉弱化，不做任何绕过。 */
  restricted: boolean;
}

export function emptyOnlineTrack(): OnlineTrack {
  return {
    uid: '', source: WebSourceKey.MUSICDL, sourceId: '', title: '', artists: [],
    album: '', durationSec: 0, coverUrl: '', qualities: ['unknown'],
    extra: emptyOnlineTrackExtra(), restricted: false
  };
}

/** 对齐 OnlineTrack.artistText。 */
export function artistText(track: OnlineTrack): string {
  const joined: string = track.artists.join(' / ');
  return joined.length > 0 ? joined : '未知艺术家';
}

/** 对齐 OnlineTrack.lossless。 */
export function isLosslessTrack(track: OnlineTrack): boolean {
  for (const quality of track.qualities) {
    if (quality.toLowerCase() === 'flac') {
      return true;
    }
  }
  return false;
}

/** 对齐 OnlineTrack.maxQuality。 */
export function maxQuality(track: OnlineTrack): string {
  let best: string = 'unknown';
  let rank: number = -1;
  for (const quality of track.qualities) {
    const current: number = qualityRank(quality);
    if (current > rank) {
      rank = current;
      best = quality;
    }
  }
  return best;
}

/** 对齐 OnlineTrack.songId（播放列表稳定 ID）。 */
export function onlineSongId(track: OnlineTrack): string {
  return `web:${track.uid}`;
}

/** 单源搜索结果或失败原因；单源失败不影响其它源。 */
export interface OnlineSourceOutcome {
  source: WebSourceKey;
  tracks: OnlineTrack[];
  count: number;
  elapsedMs: number;
  error: string;
}

export function emptyOnlineSourceOutcome(source: WebSourceKey): OnlineSourceOutcome {
  return { source: source, tracks: [], count: 0, elapsedMs: 0, error: '' };
}

/** 一次搜索的完整结果（对齐 OnlineSearchBundle）。 */
export interface OnlineSearchBundle {
  keyword: string;
  outcomes: OnlineSourceOutcome[];
  total: number;
}

/** 对齐 OnlineSearchBundle.errorSummary。 */
export function errorSummary(bundle: OnlineSearchBundle): string[] {
  const out: string[] = [];
  for (const outcome of bundle.outcomes) {
    if (outcome.error.length > 0) {
      out.push(`${sourceShortName(outcome.source)}：${outcome.error}`);
    }
  }
  return out;
}

/** 解析出的真实音频地址（对齐 AudioTarget）。headers 仅用于下载，播放走默认数据源。 */
export interface AudioTarget {
  url: string;
  ext: string;
  bitrateKbps: number;
  quality: string;
  sizeBytes: number;
  provider: string;
  headers: Record<string, string>;
}

export function emptyAudioTarget(): AudioTarget {
  return {
    url: '', ext: 'mp3', bitrateKbps: 0, quality: 'unknown',
    sizeBytes: 0, provider: '', headers: {}
  };
}

export function isLosslessTarget(target: AudioTarget): boolean {
  if (target.quality.toLowerCase() === 'flac') {
    return true;
  }
  const ext: string = normalizeExt(target.ext);
  return ['flac', 'wav', 'aiff', 'aif', 'ape', 'alac', 'dsf', 'dff'].indexOf(ext) >= 0;
}

const LOSSLESS_EXTS: string[] = ['flac', 'wav', 'aiff', 'aif', 'ape', 'alac', 'dsf', 'dff'];
const QUALITY_RANK: Record<string, number> = { 'flac': 4, '320k': 3, '192k': 2, '128k': 1, 'unknown': 0 };
const QUALITY_LABEL: Record<string, string> = {
  'flac': '无损', '320k': '320K', '192k': '192K', '128k': '128K', 'unknown': '未知'
};

export function qualityRank(value: string): number {
  const rank: number | undefined = QUALITY_RANK[normalizeQuality(value)];
  return rank === undefined ? 0 : rank;
}

export function qualityLabel(value: string): string {
  const label: string | undefined = QUALITY_LABEL[normalizeQuality(value)];
  return label === undefined ? '未知' : label;
}

/** 对齐 Android normalizeQuality（Any? -> 统一档位）。 */
export function normalizeQuality(value: string | number | undefined): string {
  if (value === undefined) {
    return 'unknown';
  }
  let text: string = value.toString().trim().toLowerCase();
  if (text.length === 0) {
    return 'unknown';
  }
  if (LOSSLESS_EXTS.indexOf(text) >= 0 || text.includes('flac') ||
      text.includes('lossless') || text.includes('无损')) {
    return 'flac';
  }
  if (QUALITY_RANK[text] !== undefined) {
    return text;
  }
  const digits: string = text.replace(/[^0-9]/g, '');
  if (digits.length >= 4) {
    const rate: number = Number(digits);
    if (!Number.isNaN(rate)) {
      if (rate >= 900000) return 'flac';
      if (rate >= 256000) return '320k';
      if (rate >= 160000) return '192k';
      if (rate > 0) return '128k';
    }
  }
  const kbps: number = Number(text);
  const value2: number = Number.isNaN(kbps) ? 0 : kbps;
  if (value2 >= 256) return '320k';
  if (value2 >= 160) return '192k';
  if (value2 > 0) return '128k';
  return 'unknown';
}

/** 对齐 Android qualityFrom。 */
export function qualityFrom(ext: string | undefined, bitrateKbps: number): string {
  const normalized: string = normalizeExt(ext);
  if (LOSSLESS_EXTS.indexOf(normalized) >= 0) {
    return 'flac';
  }
  if (bitrateKbps >= 256) return '320k';
  if (bitrateKbps >= 160) return '192k';
  if (bitrateKbps > 0) return '128k';
  return 'unknown';
}

/** 对齐 Android normalizeExt。 */
export function normalizeExt(ext: string | undefined): string {
  let value: string = ext === undefined ? '' : ext.trim().toLowerCase();
  if (value.startsWith('.')) {
    value = value.substring(1);
  }
  switch (value) {
    case '':
    case 'jpeg':
    case 'jpg':
    case 'png':
    case 'webp':
    case 'gif':
      return 'mp3';
    case 'oga':
      return 'ogg';
    default:
      return value;
  }
}

/** 对齐 Android extFromMime。 */
export function extFromMime(mime: string | undefined): string {
  const text: string = mime === undefined ? '' : mime.toLowerCase();
  if (text.includes('flac')) return 'flac';
  if (text.includes('wav') || text.includes('wave')) return 'wav';
  if (text.includes('aiff')) return 'aiff';
  if (text.includes('ogg') || text.includes('opus')) return 'ogg';
  if (text.includes('m4a') || text.includes('mp4')) return 'm4a';
  return 'mp3';
}

/** 对齐 Android mimeForExt。 */
export function mimeForExt(ext: string): string {
  switch (normalizeExt(ext)) {
    case 'flac': return 'audio/flac';
    case 'wav': return 'audio/wav';
    case 'ogg': return 'audio/ogg';
    case 'm4a':
    case 'mp4':
    case 'aac':
      return 'audio/mp4';
    case 'ape': return 'audio/x-ape';
    default: return 'audio/mpeg';
  }
}
