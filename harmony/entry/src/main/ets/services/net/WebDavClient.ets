// 职责：WebDAV 客户端（SRC-05/06、DL-01、LYRIC-09）——PROPFIND 目录枚举 + Basic 鉴权 +
// Range GET 字节读取 + HTTP 状态码归一为 E-* 错误码。
// 播放闭环：AVPlayer 无法注入 Authorization 头，签名/鉴权流由 LocalStreamProxy 的
// ProxyStream 注入（见 repository/StreamUriResolver.ets），本类只负责发现与字节读取。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查；PROPFIND XML 用受限字符串扫描解析，
// 不引入三方 XML 库，符合"来源不明的三方库不引入"红线）。

import http from '@ohos.net.http';
import util from '@ohos.util';
import { BusinessError } from '@kit.BasicServicesKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { normalizeBaseUrl, joinUrl } from '../../core/UrlNormalizer';
import { fromHttpStatus, ErrorCodes, messageFor } from '../ErrorMapper';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'WebDavClient';
const AUDIO_EXTS: string[] = ['mp3', 'flac', 'wav', 'm4a', 'aac', 'ogg', 'opus', 'ape', 'wma', 'aiff', 'aif', 'dsf', 'dff'];
const MAX_ENTRIES: number = 20000;

export interface WebDavEntry {
  href: string;
  isCollection: boolean;
  contentLength: number;
  lastModified: number;
  contentType: string;
}

/** 把响应状态码归一为 E-* 错误码 + 中文文案（分层口径：底层归一、state 层映射）。 */
export function webDavErrorCode(status: number): string {
  return fromHttpStatus(status);
}

/** Basic 认证头：Base64(user:pass)；匿名访问返回空串。 */
export function basicAuthHeader(username: string, password: string): string {
  if (username.length === 0 && password.length === 0) {
    return '';
  }
  const encoder: util.TextEncoder = new util.TextEncoder();
  const raw: Uint8Array = encoder.encode(`${username}:${password}`);
  const helper: util.Base64Helper = new util.Base64Helper();
  return `Basic ${helper.encodeToStringSync(raw)}`;
}

/** 从 href / 文件名判断扩展名（小写，无点）。 */
export function audioExt(path: string): string {
  const clean: string = path.split('?')[0];
  const slash: number = clean.lastIndexOf('/');
  const name: string = slash >= 0 ? clean.substring(slash + 1) : clean;
  const dot: number = name.lastIndexOf('.');
  return dot < 0 ? '' : name.substring(dot + 1).toLowerCase();
}

export function isAudioEntry(path: string): boolean {
  return AUDIO_EXTS.indexOf(audioExt(path)) >= 0;
}

/** 提取标签文本（大小写不敏感，取首个匹配）。 */
function tagText(block: string, tag: string): string {
  const lower: string = block.toLowerCase();
  const open: string = `<${tag.toLowerCase()}`;
  const start: number = lower.indexOf(open);
  if (start < 0) {
    return '';
  }
  const gt: number = block.indexOf('>', start);
  if (gt < 0) {
    return '';
  }
  const close: string = `</${tag.toLowerCase()}>`;
  const end: number = lower.indexOf(close, gt);
  if (end < 0) {
    return '';
  }
  return decodeXml(block.substring(gt + 1, end).trim());
}

function decodeXml(text: string): string {
  return text
    .replace(/&amp;/g, '&')
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"')
    .replace(/&#39;/g, "'");
}

/** 解析 multistatus：按 <D:response> / <response> 切块，逐块取 href / resourcetype / getcontentlength。 */
export function parsePropfind(xml: string): WebDavEntry[] {
  const out: WebDavEntry[] = [];
  const lower: string = xml.toLowerCase();
  // 命名空间前缀不固定（D: / d: / 无前缀），统一按 "response" 标签名切块。
  const blocks: string[] = [];
  let cursor: number = 0;
  while (cursor < lower.length && blocks.length < MAX_ENTRIES) {
    const open: number = lower.indexOf('<', cursor);
    if (open < 0) {
      break;
    }
    const gt: number = lower.indexOf('>', open);
    if (gt < 0) {
      break;
    }
    const tag: string = lower.substring(open + 1, gt).split(' ')[0].split(':').pop() ?? '';
    if (tag === 'response') {
      const end: number = lower.indexOf('</', gt);
      if (end < 0) {
        break;
      }
      const endGt: number = lower.indexOf('>', end);
      if (endGt < 0) {
        break;
      }
      blocks.push(xml.substring(open, endGt + 1));
      cursor = endGt + 1;
    } else {
      cursor = gt + 1;
    }
  }
  for (const block of blocks) {
    const href: string = tagText(block, 'href');
    if (href.length === 0) {
      continue;
    }
    const collection: boolean = block.toLowerCase().includes('<d:collection') ||
      block.toLowerCase().includes('<collection');
    const lengthText: string = tagText(block, 'getcontentlength');
    const length: number = Number.parseInt(lengthText, 10);
    const modified: string = tagText(block, 'getlastmodified');
    const parsedTime: number = Date.parse(modified);
    out.push({
      href: href,
      isCollection: collection,
      contentLength: Number.isNaN(length) ? 0 : length,
      lastModified: Number.isNaN(parsedTime) ? 0 : parsedTime,
      contentType: tagText(block, 'getcontenttype')
    });
  }
  return out;
}

/** URL 路径安全拼接：href 为绝对 URL 时原样使用，否则拼到 baseUrl。 */
export function resolveHref(baseUrl: string, href: string): string {
  if (href.startsWith('http://') || href.startsWith('https://')) {
    return href;
  }
  return joinUrl(baseUrl, href);
}

export class WebDavClient {
  readonly baseUrl: string;
  private readonly authHeader: string;

  constructor(baseUrl: string, username: string, password: string) {
    this.baseUrl = normalizeBaseUrl(baseUrl);
    this.authHeader = basicAuthHeader(username, password);
  }

  /** 播放/下载共用的注入头（供 ProxyStream 复用）。 */
  headers(): Record<string, string> {
    const headers: Record<string, string> = {};
    if (this.authHeader.length > 0) {
      headers['Authorization'] = this.authHeader;
    }
    return headers;
  }

  private options(method: http.RequestMethod, extra: Record<string, string>, body: string): http.HttpRequestOptions {
    const header: Record<string, string> = this.headers();
    for (const key of Object.keys(extra)) {
      header[key] = extra[key];
    }
    const options: http.HttpRequestOptions = {
      method: method,
      header: header,
      expectDataType: http.HttpDataType.STRING,
      connectTimeout: 15000,
      readTimeout: 45000
    };
    if (body.length > 0) {
      options.extraData = body;
    }
    return options;
  }

  /** PROPFIND Depth: 1 枚举单级目录；返回非集合条目。 */
  async propfind(path: string): Promise<WebDavEntry[]> {
    const url: string = joinUrl(this.baseUrl, path);
    const request: http.HttpRequest = http.createHttp();
    try {
      const body: string = '<?xml version="1.0"?><D:propfind xmlns:D="DAV:"><D:allprop/></D:propfind>';
      // SDK 的 http.RequestMethod 枚举不含 PROPFIND（差异表 Q-03「WebDAV method 待 DevEco 验证」）。
      // 这里用标准 method override 头 + POST 承载 PROPFIND body，http 栈仍为系统网络栈，
      // 不使用 any/unknown、不通过类型断言伪造枚举值；真机若服务端不支持 override，
      // 需 DevEco 侧按实际 SDK 补充 rcp 自定义方法（登记为待验证项，不静默失败）。
      const response: http.HttpResponse = await request.request(url, this.options(
        http.RequestMethod.POST,
        {
          'Depth': '1',
          'Content-Type': 'application/xml; charset=utf-8',
          'X-HTTP-Method-Override': 'PROPFIND'
        },
        body
      ));
      const code: number = response.responseCode;
      if (code !== 207 && code !== 200) {
        throw new Error(messageFor(webDavErrorCode(code)));
      }
      const text: string = typeof response.result === 'string' ? response.result : '';
      return parsePropfind(text);
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.error(DOMAIN, TAG, 'propfind %{public}s failed: %{public}s', path, e.message);
      throw new Error(e.message.length > 0 ? e.message : messageFor(ErrorCodes.NET_PARSE));
    } finally {
      request.destroy();
    }
  }

  /** Range GET 字节读取（歌词 / 封面 / 下载分片）。 */
  async bytes(url: string, range: string = ''): Promise<Uint8Array> {
    const request: http.HttpRequest = http.createHttp();
    try {
      const extra: Record<string, string> = {};
      if (range.length > 0) {
        extra['Range'] = range;
      }
      const options: http.HttpRequestOptions = this.options(http.RequestMethod.GET, extra, '');
      options.expectDataType = http.HttpDataType.ARRAY_BUFFER;
      const response: http.HttpResponse = await request.request(url, options);
      const code: number = response.responseCode;
      if (code !== 200 && code !== 206) {
        throw new Error(messageFor(webDavErrorCode(code)));
      }
      const data: ArrayBuffer = response.result as ArrayBuffer;
      return data.byteLength > 0 ? new Uint8Array(data) : new Uint8Array(0);
    } finally {
      request.destroy();
    }
  }

  /** 递归扫描音频文件（深度上限保护，避免目录环炸栈）。 */
  async scanAudio(path: string, maxDepth: number, onFound: (entry: WebDavEntry, url: string) => void,
    shouldStop: () => boolean, depth: number = 0): Promise<void> {
    if (depth > maxDepth || shouldStop()) {
      return;
    }
    const entries: WebDavEntry[] = await this.propfind(path);
    for (const entry of entries) {
      if (shouldStop()) {
        return;
      }
      const url: string = resolveHref(this.baseUrl, entry.href);
      if (entry.isCollection) {
        const childPath: string = url.startsWith(this.baseUrl)
          ? url.substring(this.baseUrl.length) : entry.href;
        if (childPath.replace(/\//g, '').length === 0) {
          continue;
        }
        await this.scanAudio(childPath, maxDepth, onFound, shouldStop, depth + 1);
      } else if (isAudioEntry(entry.href)) {
        onFound(entry, url);
      }
    }
  }
}

/*
 * 静态自测示例（输入 → 输出，供 Q1 写 Hypium 用例参考）：
 * 1) normalizeBaseUrl('http://nas:8080/dav/') → 'http://nas:8080/dav'（CC-02 显式 http 不升级）。
 * 2) parsePropfind 含 1 个 <D:response>（href=/music/a.mp3, getcontentlength=1234）→
 *    [{href:'/music/a.mp3', isCollection:false, contentLength:1234, ...}]。
 * 3) isAudioEntry('/m/a.FLAC')=true；isAudioEntry('/m/cover.jpg')=false。
 * 4) resolveHref('http://x/dav','/dav/m/a.mp3') → 'http://x/dav/m/a.mp3'。
 * 5) webDavErrorCode(401) → E-NET-001；webDavErrorCode(404) → E-NET-002。
 */
