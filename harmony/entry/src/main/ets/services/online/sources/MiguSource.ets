// 咪咕音乐音源（方案B 阶段1）：逐字段复刻 app/src/main/python/musicdl/modules/sources/migu.py。
// 契约：key 为 WebSourceKey.MUSICDL（displayName「本机音源服务」，shortName「咪咕音乐」）。
// 依赖说明：方案B 不依赖本机 5000 服务，但搜索/直链/歌词均为咪咕官方公网接口，
//   接口变更或风控会导致单源失败；已实现「官方 listen-url 逐档 → 固定 listenSong.do」多通道 fallback。
// 合规：仅公开接口、固定客户端头，不携带任何用户 Cookie、不绕过付费墙。
import { hilog } from '@kit.PerformanceAnalysisKit';
import {
  OnlineTrack, OnlineSourceOutcome, AudioTarget, WebSourceKey,
  emptyOnlineTrack, emptyOnlineTrackExtra, emptyAudioTarget,
  emptyOnlineSourceOutcome, normalizeQuality, extFromMime
} from '../../../model/OnlineTrack';
import { HttpClient, HttpTextResult } from '../HttpClient';
import { MiguCipher } from '../crypto/MiguCipher';
import { SearchSource, quotePlus, safeStr, safeNumber, safeArray, legalize } from '../SearchSource';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'MiguSource';
const SEARCH_BASE: string = 'https://c.musicapp.migu.cn/v1.0/content/search_all.do';
const LISTEN_URL: string = 'https://c.musicapp.migu.cn/strategy/listen-url/h5/v2.4';
const LISTEN_FALLBACK: string = 'https://app.pd.nf.migu.cn/MIGUM3.0/v1.0/content/sub/listenSong.do';
const COVER_BASE: string = 'https://d.musicapp.migu.cn';
const PC_LISTEN: string = 'https://app.c.nf.migu.cn/MIGUM3.0/strategy/pc/listen/v1.0';
const PAGE_SIZE: number = 10;
const MAX_RESULTS: number = 10;

const SEARCH_HEADERS: Record<string, string> = {
  'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/148.0.0.0 Safari/537.36',
  'Accept': 'application/json, text/plain, */*',
  'Origin': 'https://h5.nf.migu.cn',
  'Referer': 'https://h5.nf.migu.cn/',
  'ua': 'Android_migu',
  'version': '6.8.8',
  'channel': '014021I',
  'subchannel': '014021I'
};
// 不用对象展开：显式列出，规避 ArkTS 严格模式对 spread 的限制。
const LISTEN_HEADERS: Record<string, string> = {
  'Content-Type': 'application/json;charset=UTF-8',
  'birth': 'h5page',
  'signature': '1',
  'User-Agent': SEARCH_HEADERS['User-Agent'],
  'Accept': 'application/json, text/plain, */*',
  'Origin': 'https://h5.nf.migu.cn',
  'Referer': 'https://h5.nf.migu.cn/',
  'ua': 'Android_migu',
  'version': '6.8.8',
  'channel': '014021I',
  'subchannel': '014021I'
};
const LYRIC_HEADERS: Record<string, string> = {
  'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36',
  'Referer': 'https://y.migu.cn/'
};

/** migu.py 的 MUSIC_QUALITIES：formatType -> 扩展名；Z3D 为加密格式须跳过。 */
const QUALITY_EXT: Record<string, string> = {
  'LQ': 'mp3', 'PQ': 'mp3', 'HQ': 'mp3',
  'SQ': 'flac', 'ZQ': 'flac', 'ZQ24': 'flac', 'ZQ32': 'flac'
};

interface RateFormat {
  formatType: string;
  resourceType: string;
  size: number;
}

/** 会话内歌词元数据，以解析出的直链为 key（对齐 server.py 的 token -> track 注册表语义）。 */
interface MiguLyricMeta {
  lyricUrl: string;
  contentId: string;
  copyrightId: string;
}

export class MiguSource implements SearchSource {
  readonly key: WebSourceKey = WebSourceKey.MUSICDL;
  private lyricMeta: Map<string, MiguLyricMeta> = new Map<string, MiguLyricMeta>();

  async search(keyword: string): Promise<OnlineSourceOutcome> {
    const started: number = Date.now();
    const outcome: OnlineSourceOutcome = emptyOnlineSourceOutcome(this.key);
    try {
      // 复刻 _constructsearchurls 的 default_rule（searchSwitch 为 Python dict 的 str 形式）。
      const switchStr: string = "{'song': 1, 'album': 0, 'singer': 0, 'tagSong': 1, 'mvSong': 0, 'bestShow': 1}";
      const query: string = [
        `text=${quotePlus(keyword)}`,
        'pageNo=1',
        `pageSize=${PAGE_SIZE}`,
        'isCopyright=1',
        'sort=1',
        `searchSwitch=${quotePlus(switchStr)}`
      ].join('&');
      const result: HttpTextResult = await HttpClient.getText(`${SEARCH_BASE}?${query}`, SEARCH_HEADERS);
      const root: Record<string, Object> = JSON.parse(result.text) as Record<string, Object>;
      const songData: Object | undefined = root['songResultData'];
      const list: Object[] = safeArray(songData, 'result');
      for (const item of list) {
        if (outcome.tracks.length >= MAX_RESULTS) {
          break;
        }
        const track: OnlineTrack | undefined = this.toTrack(item);
        if (track !== undefined) {
          outcome.tracks.push(track);
        }
      }
      outcome.count = outcome.tracks.length;
    } catch (error) {
      const e: Error = error as Error;
      outcome.error = e.message.length > 0 ? e.message : '咪咕搜索失败';
      hilog.error(DOMAIN, TAG, 'search failed: %{public}s', outcome.error);
    } finally {
      outcome.elapsedMs = Date.now() - started;
    }
    return outcome;
  }

  private toTrack(item: Object): OnlineTrack | undefined {
    const contentId: string = safeStr(item, 'contentId');
    const copyrightId: string = safeStr(item, 'copyrightId');
    if (contentId.length === 0 || copyrightId.length === 0) {
      return undefined;
    }
    const track: OnlineTrack = emptyOnlineTrack();
    track.uid = `musicdl:${contentId}`;
    track.source = WebSourceKey.MUSICDL;
    track.sourceId = contentId;
    track.title = legalize(safeStr(item, 'name') || safeStr(item, 'songName'));
    if (track.title.length === 0) {
      track.title = '未知曲目';
    }
    const singers: Object[] = safeArray(item, 'singers');
    const singerList: Object[] = singers.length > 0 ? singers : safeArray(item, 'singerList');
    for (const singer of singerList) {
      const name: string = legalize(safeStr(singer, 'name'));
      if (name.length > 0) {
        track.artists.push(name);
      }
    }
    track.album = legalize(safeStr(item, 'album')) ||
      legalize(MiguSource.albumNames(safeArray(item, 'albums')));
    track.coverUrl = MiguSource.coverOf(item);
    track.durationSec = 0; // migu.py 的时长来自 listen-url 响应，点播解析后补充。
    const extra = emptyOnlineTrackExtra();
    extra.songId = contentId;
    extra.songType = 'migu';
    extra.hash = copyrightId;
    extra.albumMid = copyrightId;
    extra.ext = 'mp3';
    extra.directUrl = ''; // 结果阶段 uri 为空是正常态，点播前 resolveUrl() 才填。
    extra.lyricUrl = safeStr(item, 'lyricUrl');
    MiguSource.rateFormats(item).forEach((fmt: RateFormat) => {
      const ext: string = QUALITY_EXT[fmt.formatType];
      if (ext !== undefined) {
        extra.files.push({ url: '', ext: ext, sizeBytes: 0, durationSec: 0 });
      }
    });
    track.extra = extra;
    track.qualities = MiguSource.qualitiesOf(item);
    track.restricted = false;
    return track;
  }

  private static albumNames(albums: Object[]): string {
    const names: string[] = [];
    for (const album of albums) {
      const name: string = legalize(safeStr(album, 'name'));
      if (name.length > 0) {
        names.push(name);
      }
    }
    return names.join(', ');
  }

  /** 封面：imgItems[-1].img 优先，其次 img3/img2/img1；相对路径拼 COVER_BASE。 */
  private static coverOf(item: Object): string {
    let cover: string = '';
    const imgItems: Object[] = safeArray(item, 'imgItems');
    if (imgItems.length > 0) {
      cover = safeStr(imgItems[imgItems.length - 1], 'img');
    }
    if (cover.length === 0) {
      for (const key of ['img3', 'img2', 'img1']) {
        cover = safeStr(item, key);
        if (cover.length > 0) {
          break;
        }
      }
    }
    if (cover.length === 0) {
      return '';
    }
    if (!cover.startsWith('http')) {
      const path: string = cover.startsWith('/') ? cover : `/${cover}`;
      return `${COVER_BASE}${path}`;
    }
    return cover;
  }

  /** 汇总 rateFormats/newRateFormats/audioFormats，按 size 降序，跳过 Z3D。 */
  private static rateFormats(item: Object): RateFormat[] {
    const out: RateFormat[] = [];
    for (const key of ['rateFormats', 'newRateFormats', 'audioFormats']) {
      for (const raw of safeArray(item, key)) {
        const formatType: string = safeStr(raw, 'formatType');
        const resourceType: string = safeStr(raw, 'resourceType');
        if (formatType.length === 0 || resourceType.length === 0 || formatType === 'Z3D') {
          continue;
        }
        out.push({ formatType: formatType, resourceType: resourceType, size: MiguSource.sizeOf(raw) });
      }
    }
    out.sort((a: RateFormat, b: RateFormat) => b.size - a.size);
    return out;
  }

  private static sizeOf(raw: Object): number {
    for (const key of ['size', 'iosSize', 'androidSize', 'isize', 'asize']) {
      const text: string = safeStr(raw, key).replace(/MB$/i, '').trim();
      const value: number = Number(text);
      if (!Number.isNaN(value) && value > 0) {
        return value;
      }
    }
    return 0;
  }

  private static qualitiesOf(item: Object): string[] {
    const set: string[] = [];
    for (const fmt of MiguSource.rateFormats(item)) {
      const ext: string | undefined = QUALITY_EXT[fmt.formatType];
      const quality: string = normalizeQuality(ext === undefined ? 'mp3' : ext);
      if (set.indexOf(quality) < 0) {
        set.push(quality);
      }
    }
    return set.length > 0 ? set : ['unknown'];
  }

  /** 复刻 _parsewithofficialapiv1：按音质降序逐档请求 listen-url，解密取 data.url。 */
  async resolveUrl(track: OnlineTrack): Promise<AudioTarget> {
    const target: AudioTarget = emptyAudioTarget();
    target.provider = 'migu';
    if (track.extra.directUrl.length > 0) {
      target.url = track.extra.directUrl;
      target.ext = track.extra.ext;
      return target;
    }
    const contentId: string = track.extra.songId.length > 0 ? track.extra.songId : track.sourceId;
    const copyrightId: string = track.extra.hash;
    if (contentId.length === 0 || copyrightId.length === 0) {
      return target;
    }
    // 按音质降序逐档尝试；resourceType 统一 '2'（migu.py 的常见取值）。
    const candidates: RateFormat[] = [
      { formatType: 'ZQ', resourceType: '2', size: 0 },
      { formatType: 'SQ', resourceType: '2', size: 0 },
      { formatType: 'HQ', resourceType: '2', size: 0 },
      { formatType: 'PQ', resourceType: '2', size: 0 },
      { formatType: 'LQ', resourceType: '2', size: 0 }
    ];
    for (const fmt of candidates) {
      try {
        const query: string = [
          `contentId=${quotePlus(contentId)}`,
          `copyrightId=${quotePlus(copyrightId)}`,
          `resourceType=${fmt.resourceType}`,
          'netType=01',
          `toneFlag=${fmt.formatType}`,
          'scene=',
          `lowerQualityContentId=${quotePlus(contentId)}`
        ].join('&');
        const bytes: Uint8Array = await HttpClient.getBytes(`${LISTEN_URL}?${query}`, LISTEN_HEADERS);
        // listen-url 固定请求 signature=1，响应走加密分支。
        const env: Record<string, Object> = MiguCipher.parseJson(bytes, '1') as Record<string, Object>;
        const data: Object | undefined = env['data'];
        let url: string = safeStr(data, 'url');
        if (url.length === 0) {
          url = MiguSource.fallbackUrl(contentId, copyrightId, fmt);
        }
        url = url.replace('MP3_128_16_Stero', 'MP3_320_16_Stero');
        if (!url.startsWith('http')) {
          continue;
        }
        const extValue: string | undefined = QUALITY_EXT[fmt.formatType];
        const ext: string = extValue === undefined ? extFromMime(safeStr(data, 'contentType')) : extValue;
        target.url = url;
        target.ext = ext;
        target.quality = normalizeQuality(ext);
        target.bitrateKbps = ext === 'flac' ? 900 : 320;
        target.sizeBytes = data === undefined ? 0 : MiguSource.sizeOf(data);
        // headers 仅用于下载（对齐 Android AudioTarget 语义）；播放走 AVPlayer 默认数据源，不带自定义头。
        target.headers = { 'User-Agent': SEARCH_HEADERS['User-Agent'] };
        if (data !== undefined) {
          const songObj: Record<string, Object> = data as Record<string, Object>;
          const songDetail: Object | undefined = songObj['song'];
          const duration: number = safeNumber(songDetail, 'duration');
          if (duration > 0) {
            track.durationSec = Math.floor(duration);
          }
        }
        this.lyricMeta.set(url, {
          lyricUrl: track.extra.lyricUrl, contentId: contentId, copyrightId: copyrightId
        });
        return target;
      } catch (error) {
        hilog.warn(DOMAIN, TAG, 'listen-url %{public}s failed', fmt.formatType);
      }
    }
    return target;
  }

  private static fallbackUrl(contentId: string, copyrightId: string, fmt: RateFormat): string {
    return `${LISTEN_FALLBACK}?channel=mx&copyrightId=${copyrightId}&contentId=${contentId}` +
      `&toneFlag=${fmt.formatType}&resourceType=${fmt.resourceType}` +
      '&userId=15548614588710179085069&netType=00';
  }

  /** 歌词：优先搜索结果的 lyricUrl，否则请求 pc/listen/v1.0 取 lrcUrl，再 GET 文本。 */
  async lyric(target: AudioTarget): Promise<string> {
    const meta: MiguLyricMeta | undefined = this.lyricMeta.get(target.url);
    if (meta === undefined) {
      return '';
    }
    let lyricUrl: string = meta.lyricUrl;
    if (lyricUrl.length === 0) {
      try {
        const query: string = 'scene=&netType=01&resourceType=2' +
          `&copyrightId=${quotePlus(meta.copyrightId)}` +
          `&contentId=${quotePlus(meta.contentId)}&toneFlag=PQ`;
        const result: HttpTextResult = await HttpClient.getText(`${PC_LISTEN}?${query}`, SEARCH_HEADERS);
        const root: Record<string, Object> = JSON.parse(result.text) as Record<string, Object>;
        lyricUrl = safeStr(root['data'], 'lrcUrl');
      } catch (error) {
        return '';
      }
    }
    if (lyricUrl.length === 0) {
      return '';
    }
    try {
      const result: HttpTextResult = await HttpClient.getText(lyricUrl, LYRIC_HEADERS);
      return MiguSource.cleanLrc(result.text);
    } catch (error) {
      return '';
    }
  }

  static cleanLrc(text: string): string {
    const out: string[] = [];
    for (const line of text.split(/\r\n|\r|\n/)) {
      const cleaned: string = line.trim();
      if (cleaned.length === 0 || cleaned.startsWith('[ti:') || cleaned.startsWith('[ar:') ||
          cleaned.startsWith('[al:') || cleaned.startsWith('[by:')) {
        continue;
      }
      out.push(cleaned);
    }
    return out.join('\n');
  }

  cover(track: OnlineTrack): string {
    return track.coverUrl;
  }
}
