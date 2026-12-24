// 职责：FNOS 签名流本地代理（SRC-18/PLAY-01/SEC-07，Q-02 方案）。
// 沙箱内 127.0.0.1 随机端口 HTTP 服务：AVPlayer.url 指向本代理，代理注入 authx/Cookie（来自
// FnosApi.streamHeaders）+ Range 透传 + 206/Content-Range 校验 + 跨主机 302 拒绝。
// 生命周期随播放启停。AVPlayer 无法注入请求头，本代理与安卓 NasDataSource 语义等效。
// BUG-20261221-103 修复：按安卓 requirePartialContent 语义只接受 206，200 全量回 502 +
// ErrorMapper 中文文案；不再谎报 206 / 不再写空 Content-Range 头（团长裁决：对齐而非放宽）。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查；socket/http 接口按 API 12 标准写法）。

import { socket } from '@kit.NetworkKit';
import http from '@ohos.net.http';
import { BusinessError } from '@kit.BasicServicesKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import buffer from '@ohos.buffer';
import util from '@ohos.util';
import { FnosApi } from '../FnosApi';
import { messageFor, ErrorCodes } from '../ErrorMapper';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'LocalStreamProxy';

/** 代理会话：上游 URL + 注入头。 */
export interface ProxyStream {
  /** 上游音频流 URL（FnosApi.streamUrl 生成）。 */
  upstreamUrl: string;
  /** 注入头（FnosApi.streamHeaders 生成：authx / X-Music-API / Cookie）。 */
  headers: Record<string, string>;
  /** 上游主机，用于跨主机 302 校验。 */
  upstreamHost: string;
}

/** 构造 FNOS 代理会话。 */
export function fnosProxyStream(api: FnosApi, guid: string, token: string): Promise<ProxyStream> {
  return api.streamHeaders(guid, token).then((headers: Record<string, string>): ProxyStream => {
    const url: string = api.streamUrl(guid);
    return { upstreamUrl: url, headers: headers, upstreamHost: extractHost(url) };
  });
}

function extractHost(url: string): string {
  const match: RegExpMatchArray | null = url.match(/^https?:\/\/([^/:]+)/i);
  return match === null ? '' : match[1].toLowerCase();
}

/** 解析 HTTP 请求行与 Range 头。 */
interface ParsedRequest {
  rangeHeader: string;
  isHead: boolean;
}

function parseRequest(text: string): ParsedRequest {
  const lines: string[] = text.split(/\r?\n/);
  const requestLine: string = lines.length > 0 ? lines[0] : '';
  let range: string = '';
  for (const line of lines) {
    const lower: string = line.toLowerCase();
    if (lower.startsWith('range:')) {
      range = line.substring(line.indexOf(':') + 1).trim();
    }
  }
  return { rangeHeader: range, isHead: requestLine.startsWith('HEAD ') };
}

/** 从 Range 头解析起始字节；无 Range 返回 0。 */
function rangeStart(range: string): number {
  const match: RegExpMatchArray | null = range.match(/bytes=(\d+)-/);
  if (match === null) {
    return 0;
  }
  const value: number = Number.parseInt(match[1], 10);
  return Number.isNaN(value) ? 0 : value;
}

/**
 * 本地 HTTP 流代理：监听 127.0.0.1 随机端口，把请求转发到上游（注入签名头），
 * 校验 206/Content-Range 后回写二进制响应；跨主机 302 直接拒绝，不携带凭证跳转。
 */
export class LocalStreamProxy {
  private server: socket.TCPSocketServer | undefined = undefined;
  private stream: ProxyStream | undefined = undefined;
  private port: number = 0;
  private listening: boolean = false;

  /** 启动代理并绑定一条流；返回本地 URL（AVPlayer 使用）。 */
  async start(stream: ProxyStream): Promise<string> {
    await this.stop();
    this.stream = stream;
    const server: socket.TCPSocketServer = socket.constructTCPSocketServerInstance();
    this.server = server;

    server.on('connect', (client: socket.TCPSocketConnection): void => {
      this.handleClient(client).catch((error: BusinessError): void => {
        hilog.warn(DOMAIN, TAG, 'handleClient failed: %{public}s', error.message);
        try {
          client.destroy();
        } catch (e) {
          // 连接可能已断开，忽略。
        }
      });
    });

    // 绑定 127.0.0.1:0（端口 0 = 系统随机分配），避免端口冲突。
    await server.listen({ address: '127.0.0.1', port: 0 });
    // getLocalAddress 返回结构含 address/port/family，这里只取 port（端口 0 由系统分配）。
    const address: LocalAddress = await server.getLocalAddress() as LocalAddress;
    this.port = address.port;
    this.listening = true;
    return `http://127.0.0.1:${this.port}/stream`;
  }

  /** 处理单个客户端连接：读请求 → 转发上游 → 校验 → 回写。 */
  private async handleClient(client: socket.TCPSocketConnection): Promise<void> {
    const activeStream: ProxyStream | undefined = this.stream;
    if (activeStream === undefined) {
      client.destroy();
      return;
    }

    // 读取请求头（最多 8KB，足够覆盖 Range 与 UA）。
    const requestText: string = await this.readRequestHead(client);
    const request: ParsedRequest = parseRequest(requestText);
    const start: number = rangeStart(request.rangeHeader);

    // 转发到上游：注入签名头 + Range 透传。
    const upstream: UpstreamResult = await this.fetchUpstream(activeStream, request.rangeHeader);
    if (!upstream.accepted) {
      // BUG-20261221-103 / 团长裁决：按安卓 requirePartialContent 语义对齐——
      // 上游 200 全量、跨主机 302、非 206 一律拒绝；回 502 + ErrorMapper 中文文案，
      // 绝不谎报 206、绝不写空 Content-Range 头。
      hilog.error(DOMAIN, TAG, 'upstream rejected: %{public}s', upstream.rejectReason);
      await this.writeProxyError(client, upstream.rejectReason);
      return;
    }

    // 206 校验：Content-Range 起始必须与请求位置一致，否则数据整体错位。
    const contentRange: string = upstream.contentRange;
    if (!this.validateContentRange(contentRange, start)) {
      hilog.error(DOMAIN, TAG, 'Content-Range mismatch: %{public}s expected start %{public}d',
        contentRange, start);
      await this.writeProxyError(client, messageFor(ErrorCodes.PLAY_SOURCE_UNAVAILABLE));
      return;
    }

    // 构造响应：透传 206 + Content-Range + Content-Length + Content-Type。
    const contentType: string = upstream.contentType.length > 0 ? upstream.contentType : 'audio/mpeg';
    const head: string = `HTTP/1.1 206 Partial Content\r\n` +
      `Content-Type: ${contentType}\r\n` +
      `Content-Range: ${contentRange}\r\n` +
      `Content-Length: ${upstream.body.byteLength}\r\n` +
      `Accept-Ranges: bytes\r\n` +
      `Connection: close\r\n\r\n`;
    if (!request.isHead) {
      await this.writeAll(client, concatBytes(strToBytes(head), upstream.body));
    } else {
      await this.writeAll(client, strToBytes(head));
    }
    client.destroy();
  }

  /** 读取请求头直到 \r\n\r\n 或达到上限。 */
  private async readRequestHead(client: socket.TCPSocketConnection): Promise<string> {
    const chunks: string[] = [];
    let total: number = 0;
    const maxBytes: number = 8192;
    // 逐次读取直到遇到头部结束标志；真机回调分片行为待验证。
    return new Promise<string>((resolve: (value: string) => void, reject: (reason: Error) => void): void => {
      let settled: boolean = false;
      client.on('message', (data: socket.SocketMessageInfo): void => {
        if (settled) {
          return;
        }
        const text: string = buffer.from(data.message).toString('utf8');
        chunks.push(text);
        total += text.length;
        if (text.includes('\r\n\r\n') || total >= maxBytes) {
          settled = true;
          resolve(chunks.join(''));
        }
      });
      client.on('error', (error: BusinessError): void => {
        if (!settled) {
          settled = true;
          reject(new Error(error.message));
        }
      });
      // 超时保护：30 秒内未读到完整请求头则拒绝，避免悬挂连接。
      setTimeout((): void => {
        if (!settled) {
          settled = true;
          reject(new Error('读取代理请求头超时'));
        }
      }, 30000);
    });
  }

  /** 请求上游并做 206/302 校验。 */
  private async fetchUpstream(stream: ProxyStream, rangeHeader: string): Promise<UpstreamResult> {
    const request: http.HttpRequest = http.createHttp();
    try {
      const options: http.HttpRequestOptions = {
        method: http.RequestMethod.GET,
        header: stream.headers,
        expectDataType: http.HttpDataType.ARRAY_BUFFER,
        connectTimeout: 15000,
        readTimeout: 45000
      };
      if (rangeHeader.length > 0) {
        (options.header as Record<string, string>)['Range'] = rangeHeader;
      }
      const response: http.HttpResponse = await request.request(stream.upstreamUrl, options);
      const code: number = response.responseCode;

      // 跨主机 302 拒绝：Location 指向其它主机时不跟随，保护凭证。
      if (code >= 300 && code < 400) {
        const location: string = response.header['Location'] ?? response.header['location'] ?? '';
        const host: string = location.startsWith('http') ? extractHost(location) : '';
        if (host.length > 0 && host !== stream.upstreamHost) {
          hilog.error(DOMAIN, TAG, 'blocked cross-host redirect to %{public}s', host);
          return reject(messageFor(ErrorCodes.CRED_CROSS_HOST));
        }
      }
      // BUG-20261221-103：按安卓 requirePartialContent 语义，只接受 206。
      // 200 全量一律拒绝（无 Content-Range 无法保证起始一致，会让 206 起始校验失去意义）。
      if (code === 200) {
        hilog.error(DOMAIN, TAG, 'upstream returned 200 full content; partial required');
        return reject(messageFor(ErrorCodes.PLAY_SOURCE_UNAVAILABLE));
      }
      if (code !== 206) {
        hilog.error(DOMAIN, TAG, 'upstream HTTP %{public}d', code);
        return reject(messageFor(ErrorCodes.PLAY_SOURCE));
      }
      const contentRange: string = response.header['Content-Range'] ?? response.header['content-range'] ?? '';
      if (contentRange.length === 0) {
        return reject(messageFor(ErrorCodes.PLAY_SOURCE_UNAVAILABLE));
      }
      const contentType: string = response.header['Content-Type'] ?? response.header['content-type'] ?? '';
      const result: ArrayBuffer = response.result as ArrayBuffer;
      const body: Uint8Array = result.byteLength > 0 ? new Uint8Array(result) : new Uint8Array(0);
      return { accepted: true, rejectReason: '', contentRange: contentRange, contentType: contentType, body: body };
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.error(DOMAIN, TAG, 'fetchUpstream failed: %{public}s', e.message);
      return reject(messageFor(ErrorCodes.NET_OFFLINE));
    } finally {
      request.destroy();
    }
  }

  /** 502 + ErrorMapper 中文文案（不携带凭证、不写空 Content-Range）。 */
  private async writeProxyError(client: socket.TCPSocketConnection, reason: string): Promise<void> {
    const payload: Uint8Array = strToBytes(reason.length > 0 ? reason : messageFor(ErrorCodes.PLAY_FALLBACK));
    const head: string = `HTTP/1.1 502 Bad Gateway\r\n` +
      `Content-Type: text/plain; charset=utf-8\r\n` +
      `Content-Length: ${payload.byteLength}\r\n` +
      `Connection: close\r\n\r\n`;
    await this.writeAll(client, concatBytes(strToBytes(head), payload));
    client.destroy();
  }

  /** 校验 Content-Range 起始与请求位置一致；空值视为不合规（200 已在 fetchUpstream 拒绝）。 */
  private validateContentRange(contentRange: string, expectedStart: number): boolean {
    if (contentRange.length === 0) {
      return false;
    }
    const match: RegExpMatchArray | null = contentRange.match(/bytes\s+(\d+)-/);
    if (match === null) {
      return false;
    }
    const actual: number = Number.parseInt(match[1], 10);
    return actual === expectedStart;
  }

  /** 写满整个 buffer（socket.send 可能短写）。 */
  private async writeAll(client: socket.TCPSocketConnection, data: Uint8Array): Promise<void> {
    let offset: number = 0;
    while (offset < data.byteLength) {
      const chunk: Uint8Array = data.subarray(offset);
      await client.send({ data: chunk.buffer.slice(chunk.byteOffset, chunk.byteOffset + chunk.byteLength) });
      offset += chunk.byteLength;
    }
  }

  /** 停止代理并释放端口。 */
  async stop(): Promise<void> {
    const server: socket.TCPSocketServer | undefined = this.server;
    if (server !== undefined && this.listening) {
      try {
        await server.off('connect');
        await server.close();
      } catch (error) {
        hilog.warn(DOMAIN, TAG, 'stop failed');
      }
    }
    this.server = undefined;
    this.stream = undefined;
    this.port = 0;
    this.listening = false;
  }

  /** 当前本地端口（0 表示未启动）。 */
  currentPort(): number {
    return this.port;
  }
}

interface UpstreamResult {
  accepted: boolean;
  /** 拒绝原因（ErrorMapper 中文文案），供 502 body 与诊断日志共用。 */
  rejectReason: string;
  contentRange: string;
  contentType: string;
  body: Uint8Array;
}

/** 构造拒绝结果，统一走中文文案（XC-01 文案一致性）。 */
function reject(reason: string): UpstreamResult {
  return {
    accepted: false, rejectReason: reason, contentRange: '',
    contentType: '', body: new Uint8Array(0)
  };
}

/** getLocalAddress 返回结构的最小子集（避开 SDK 类型名差异）。 */
interface LocalAddress {
  address: string;
  port: number;
}

function strToBytes(text: string): Uint8Array {
  const enc: util.TextEncoder = new util.TextEncoder();
  return enc.encode(text);
}

function concatBytes(a: Uint8Array, b: Uint8Array): Uint8Array {
  const out: Uint8Array = new Uint8Array(a.byteLength + b.byteLength);
  out.set(a, 0);
  out.set(b, a.byteLength);
  return out;
}

/** 全局单例。 */
export const localStreamProxy: LocalStreamProxy = new LocalStreamProxy();
