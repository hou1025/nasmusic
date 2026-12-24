// 酷我音乐音源（方案B 阶段1）：复刻 app/src/main/python/musicdl/modules/sources/kuwo.py
// 与 modules/utils/kuwoutils.py 的加密细节。
// 依赖说明：方案B 不依赖本机 5000 服务，但直链解析依赖「酷我官方 mobi.s」+ 公网第三方解析接口，
//   属外部依赖，接口随时可能失效，故实现多通道 fallback 并明示。
// 合规：仅公开接口、不带用户 Cookie、不绕过付费墙；受限曲目标 restricted=true。
import { hilog } from '@kit.PerformanceAnalysisKit';
import {
  OnlineTrack, OnlineSourceOutcome, AudioTarget, WebSourceKey,
  emptyOnlineTrack, emptyOnlineTrackExtra, emptyAudioTarget,
  emptyOnlineSourceOutcome, normalizeQuality
} from '../../../model/OnlineTrack';
import { HttpClient, HttpTextResult } from '../HttpClient';
import { KuwoCipher } from '../crypto/KuwoCipher';
import { SearchSource, quotePlus, safeStr, safeNumber, safeArray, legalize } from '../SearchSource';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'KuwoSource';
const SEARCH_BASE: string = 'http://www.kuwo.cn/search/searchMusicBykeyWord';
const MOBI_BASE: string = 'http://mobi.kuwo.cn/mobi.s';
const LYRIC_BASE: string = 'http://newlyric.kuwo.cn/newlyric.lrc';
const MAX_RESULTS: number = 10;
const PAGE_SIZE: number = 10;

const UA: string = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36';
const SEARCH_HEADERS: Record<string, string> = { 'user-agent': UA };
const MOBI_HEADERS: Record<string, string> = { 'user-agent': 'okhttp/3.10.0' };

/** 与 kuwo.py 的 MUSIC_QUALITIES / 第三方 level 对应。 */
const OFFICIAL_QUALITIES: string[] = ['flac', 'mp3'];
const THIRD_LEVELS: string[] = ['lossless', 'exhigh', 'standard'];

/** 公网第三方解析通道（对齐 _parsewiththirdpartapis 的 l2_parser_funcs 语义）。 */
interface ResolveChannel {
  name: string;
  url: (songId: string, level: string) => string;
  headers: Record<string, string>;
}

const THIRD_CHANNELS: ResolveChannel[] = [
  {
    name: 'nxinxz',
    url: (id: string, level: string): string =>
      `http://music.nxinxz.com/kw.php?id=${id}&level=${level}&type=json`,
    headers: { 'user-agent': UA }
  },
  {
    name: 'haitangw',
    url: (id: string, level: string): string =>
      `https://musicapi.haitangw.net/music/kw.php?id=${id}&level=${level}&type=json`,
    headers: { 'user-agent': UA }
  },
  {
    name: 'gdstudio',
    url: (id: string, level: string): string =>
      `https://music-api.gdstudio.xyz/api.php?types=url&id=${id}&source=kuwo&br=999`,
    headers: { 'User-Agent': UA }
  }
];

export class KuwoSource implements SearchSource {
  readonly key: WebSourceKey = WebSourceKey.KUWO;
  /** 会话内歌词地址注册表，以解析出的直链为 key（对齐 server.py 的 token -> track 语义）。 */
  private lyricUrls: Map<string, string> = new Map<string, string>();

  async search(keyword: string): Promise<OnlineSourceOutcome> {
    const started: number = Date.now();
    const outcome: OnlineSourceOutcome = emptyOnlineSourceOutcome(this.key);
    try {
      // 复刻 _constructsearchurls 的 default_rule。
      const query: string = [
        'vipver=1', 'client=kt', 'ft=music', 'cluster=0', 'strategy=2012',
        'encoding=utf8', 'rformat=json', 'mobi=1', 'issubtitle=1',
        'show_copyright_off=1', 'pn=0', `rn=${PAGE_SIZE}`, `all=${quotePlus(keyword)}`
      ].join('&');
      const result: HttpTextResult = await HttpClient.getText(`${SEARCH_BASE}?${query}`, SEARCH_HEADERS);
      const root: Record<string, Object> = JSON.parse(result.text) as Record<string, Object>;
      const list: Object[] = safeArray(root, 'abslist');
      for (const item of list) {
        if (outcome.tracks.length >= MAX_RESULTS) {
          break;
        }
        const track: OnlineTrack | undefined = KuwoSource.toTrack(item);
        if (track !== undefined) {
          outcome.tracks.push(track);
        }
      }
      outcome.count = outcome.tracks.length;
    } catch (error) {
      const e: Error = error as Error;
      outcome.error = e.message.length > 0 ? e.message : '酷我搜索失败';
      hilog.error(DOMAIN, TAG, 'search failed: %{public}s', outcome.error);
    } finally {
      outcome.elapsedMs = Date.now() - started;
    }
    return outcome;
  }

  private static toTrack(item: Object): OnlineTrack | undefined {
    const rawId: string = safeStr(item, 'MUSICRID') || safeStr(item, 'musicrid');
    const songId: string = rawId.startsWith('MUSIC_') ? rawId.substring(6) : rawId;
    if (songId.length === 0) {
      return undefined;
    }
    const track: OnlineTrack = emptyOnlineTrack();
    track.uid = `kuwo:${songId}`;
    track.source = WebSourceKey.KUWO;
    track.sourceId = songId;
    track.title = legalize(safeStr(item, 'SONGNAME') || safeStr(item, 'name') || safeStr(item, 'songName'));
    if (track.title.length === 0) {
      track.title = '未知曲目';
    }
    const artist: string = legalize(safeStr(item, 'ARTIST') || safeStr(item, 'artist'));
    track.artists = artist.length > 0 ? artist.split(/[,、\s/]+/).filter((s: string) => s.length > 0) : [];
    track.album = legalize(safeStr(item, 'ALBUM') || safeStr(item, 'album'));
    track.durationSec = Math.floor(safeNumber(item, 'DURATION', 0) || safeNumber(item, 'duration', 0));
    track.coverUrl = safeStr(item, 'hts_MVPIC') || safeStr(item, 'albumpic') || safeStr(item, 'pic');
    const extra = emptyOnlineTrackExtra();
    extra.songId = songId;
    extra.songType = 'kuwo';
    extra.hash = songId;
    extra.ext = 'mp3';
    extra.directUrl = '';
    extra.lyricUrl = `${LYRIC_BASE}?${KuwoCipher.buildLyricsParams(songId, true)}`;
    track.extra = extra;
    // 官方接口最高 320K；第三方可给 lossless，故 qualities 含 flac 候选但结果不确定。
    track.qualities = ['320k', 'flac'];
    track.restricted = false;
    return track;
  }

  /** 官方通道：encryptquery 加密参数后正则抠 http 直链（对齐 _parsewithofficialapiv1）。 */
  private async officialUrl(songId: string, quality: string): Promise<string> {
    const query: string = 'user=0&corp=kuwo&source=kwplayer_ar_5.1.0.0_B_jiakong_vh.apk' +
      `&p2p=1&type=convert_url2&sig=0&format=${quality}&rid=${songId}`;
    // Python 侧为 f"...&q={encryptquery(query)}"，base64 直接拼接（未做 URL 编码），逐字节复刻。
    const url: string = `${MOBI_BASE}?f=kuwo&q=${KuwoCipher.encryptQuery(query)}`;
    try {
      const result: HttpTextResult = await HttpClient.getText(url, MOBI_HEADERS);
      const match: RegExpMatchArray | null = result.text.match(/http[^\s$"]+/);
      return match === null ? '' : match[0];
    } catch (error) {
      return '';
    }
  }

  /** 第三方通道：解 JSON 的 data.url 或 url 字段。 */
  private async thirdUrl(channel: ResolveChannel, songId: string, level: string): Promise<string> {
    try {
      const result: HttpTextResult = await HttpClient.getText(channel.url(songId, level), channel.headers);
      const root: Record<string, Object> = JSON.parse(result.text) as Record<string, Object>;
      let url: string = safeStr(root['data'], 'url') || safeStr(root, 'url');
      if (!url.startsWith('http')) {
        return '';
      }
      return url;
    } catch (error) {
      return '';
    }
  }

  /** 多通道 fallback：官方 flac/mp3 → 第三方逐通道逐档位；任一成功即返回。 */
  async resolveUrl(track: OnlineTrack): Promise<AudioTarget> {
    const target: AudioTarget = emptyAudioTarget();
    target.provider = 'kuwo';
    if (track.extra.directUrl.length > 0) {
      target.url = track.extra.directUrl;
      target.ext = track.extra.ext;
      return target;
    }
    const songId: string = track.extra.songId.length > 0 ? track.extra.songId : track.sourceId;
    if (songId.length === 0) {
      return target;
    }
    let url: string = '';
    let ext: string = 'mp3';
    for (const quality of OFFICIAL_QUALITIES) {
      url = await this.officialUrl(songId, quality);
      if (url.length > 0) {
        ext = quality === 'flac' ? 'flac' : 'mp3';
        break;
      }
    }
    if (url.length === 0) {
      for (const channel of THIRD_CHANNELS) {
        for (const level of THIRD_LEVELS) {
          url = await this.thirdUrl(channel, songId, level);
          if (url.length > 0) {
            ext = level === 'lossless' ? 'flac' : 'mp3';
            target.provider = `kuwo:${channel.name}`;
            break;
          }
        }
        if (url.length > 0) {
          break;
        }
      }
    }
    if (url.length === 0) {
      // 无可用公开直链：标记受限，UI 弱化展示（对齐 Android restricted 语义），不做任何绕过。
      track.restricted = true;
      return target;
    }
    target.url = url;
    target.ext = ext;
    target.quality = normalizeQuality(ext);
    target.bitrateKbps = ext === 'flac' ? 900 : 320;
    target.sizeBytes = await HttpClient.probeSize(url, SEARCH_HEADERS);
    target.ext = KuwoSource.extFromUrl(url, ext);
    // headers 仅用于下载；播放走 AVPlayer 默认数据源，不带自定义头。
    target.headers = { 'User-Agent': UA };
    this.lyricUrls.set(url, track.extra.lyricUrl);
    return target;
  }

  private static extFromUrl(url: string, fallback: string): string {
    const clean: string = url.split('?')[0].toLowerCase();
    for (const candidate of ['flac', 'mp3', 'm4a', 'aac', 'ogg', 'wav', 'ape']) {
      if (clean.endsWith(`.${candidate}`)) {
        return candidate;
      }
    }
    return fallback;
  }

  /** 歌词：newlyric.lrc 返回 tp=content + zlib 压缩，解码后清洗 LRC。 */
  async lyric(target: AudioTarget): Promise<string> {
    const lyricUrl: string = this.lyricUrls.get(target.url) ?? '';
    if (lyricUrl.length === 0) {
      return '';
    }
    try {
      const bytes: Uint8Array = await HttpClient.getBytes(lyricUrl, SEARCH_HEADERS);
      return await KuwoCipher.decodeLyrics(bytes, true);
    } catch (error) {
      hilog.warn(DOMAIN, TAG, 'lyric decode failed');
      return '';
    }
  }

  cover(track: OnlineTrack): string {
    return track.coverUrl;
  }
}
