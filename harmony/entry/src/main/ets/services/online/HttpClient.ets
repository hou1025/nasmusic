// 方案B 在线音源 HTTP 客户端：统一封装 @ohos.net.http，屏蔽 GET/POST/文本/字节差异。
// HarmonyOS NEXT 原生能力；不依赖任何本机 5000 服务。
// 注意：直链/搜索接口均为公网公开接口，稳定性不受本端控制，失败一律抛可读中文异常，由上层做多通道 fallback。
import http from '@ohos.net.http';
import { BusinessError } from '@kit.BasicServicesKit';
import { hilog } from '@kit.PerformanceAnalysisKit';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'OnlineHttpClient';
const DEFAULT_CONNECT_TIMEOUT: number = 15000;
const DEFAULT_READ_TIMEOUT: number = 35000;

export interface HttpTextResult {
  text: string;
  headers: Record<string, string>;
  code: number;
}

function describe(error: Object): string {
  if (error instanceof Error) {
    return error.message.length > 0 ? error.message : '未知网络错误';
  }
  const e: BusinessError = error as BusinessError;
  return e.message !== undefined && e.message.length > 0 ? e.message : '未知网络错误';
}

/** 把 http.HttpResponse.header（Object）安全转为字符串字典。 */
function toHeaders(raw: Object): Record<string, string> {
  const out: Record<string, string> = {};
  const dict: Record<string, Object> = raw as Record<string, Object>;
  for (const key of Object.keys(dict)) {
    const value: Object | undefined = dict[key];
    if (value === undefined) {
      continue;
    }
    // header 值可能是 string 或 string[]，统一取可读文本。
    if (Array.isArray(value)) {
      out[key.toLowerCase()] = (value as Object[]).join(', ');
    } else {
      out[key.toLowerCase()] = String(value);
    }
  }
  return out;
}

export class HttpClient {
  /** GET 文本响应；非 2xx 抛异常。 */
  static async getText(
    url: string,
    headers: Record<string, string> = {},
    timeoutMs: number = DEFAULT_CONNECT_TIMEOUT
  ): Promise<HttpTextResult> {
    const request: http.HttpRequest = http.createHttp();
    try {
      const options: http.HttpRequestOptions = {
        method: http.RequestMethod.GET,
        header: headers,
        expectDataType: http.HttpDataType.STRING,
        connectTimeout: timeoutMs,
        readTimeout: DEFAULT_READ_TIMEOUT
      };
      const response: http.HttpResponse = await request.request(url, options);
      HttpClient.assertOk(response.responseCode, url);
      return {
        text: HttpClient.asText(response.result),
        headers: toHeaders(response.header),
        code: response.responseCode
      };
    } catch (error) {
      hilog.error(DOMAIN, TAG, 'GET %{public}s failed: %{public}s', url.substring(0, 120), describe(error));
      throw new Error(`请求失败：${describe(error)}`);
    } finally {
      request.destroy();
    }
  }

  /** POST 文本/JSON 响应；body 为字符串或 UTF-8 字节。 */
  static async postText(
    url: string,
    body: string | Uint8Array,
    headers: Record<string, string> = {},
    timeoutMs: number = DEFAULT_CONNECT_TIMEOUT
  ): Promise<HttpTextResult> {
    const request: http.HttpRequest = http.createHttp();
    try {
      const options: http.HttpRequestOptions = {
        method: http.RequestMethod.POST,
        header: headers,
        expectDataType: http.HttpDataType.STRING,
        connectTimeout: timeoutMs,
        readTimeout: DEFAULT_READ_TIMEOUT,
        extraData: typeof body === 'string' ? body : HttpClient.bytesToArrayBuffer(body)
      };
      const response: http.HttpResponse = await request.request(url, options);
      HttpClient.assertOk(response.responseCode, url);
      return {
        text: HttpClient.asText(response.result),
        headers: toHeaders(response.header),
        code: response.responseCode
      };
    } catch (error) {
      hilog.error(DOMAIN, TAG, 'POST %{public}s failed: %{public}s', url.substring(0, 120), describe(error));
      throw new Error(`请求失败：${describe(error)}`);
    } finally {
      request.destroy();
    }
  }

  /** GET 二进制响应（咪咕加密响应、封面、歌词字节）。 */
  static async getBytes(
    url: string,
    headers: Record<string, string> = {},
    timeoutMs: number = DEFAULT_CONNECT_TIMEOUT
  ): Promise<Uint8Array> {
    const request: http.HttpRequest = http.createHttp();
    try {
      const options: http.HttpRequestOptions = {
        method: http.RequestMethod.GET,
        header: headers,
        expectDataType: http.HttpDataType.ARRAY_BUFFER,
        connectTimeout: timeoutMs,
        readTimeout: DEFAULT_READ_TIMEOUT
      };
      const response: http.HttpResponse = await request.request(url, options);
      HttpClient.assertOk(response.responseCode, url);
      const result: Object = response.result as Object;
      if (result instanceof ArrayBuffer) {
        return new Uint8Array(result as ArrayBuffer);
      }
      // 某些实现返回 { data: Uint8Array } 包装。
      const wrapped: Record<string, Object> = result as Record<string, Object>;
      if (wrapped['data'] !== undefined) {
        return new Uint8Array(wrapped['data'] as ArrayBuffer);
      }
      throw new Error('响应不是二进制数据');
    } catch (error) {
      hilog.error(DOMAIN, TAG, 'GET(bytes) %{public}s failed: %{public}s',
        url.substring(0, 120), describe(error));
      throw new Error(`二进制请求失败：${describe(error)}`);
    } finally {
      request.destroy();
    }
  }

  /** Range 探测：HEAD 不可用，用 GET + Range 只读 Content-Range/Content-Length 头。 */
  static async probeSize(
    url: string,
    headers: Record<string, string> = {}
  ): Promise<number> {
    const request: http.HttpRequest = http.createHttp();
    try {
      // 不用对象展开：显式复制，规避 ArkTS 严格模式对 spread 的限制。
      const all: Record<string, string> = {};
      for (const key of Object.keys(headers)) {
        all[key] = headers[key];
      }
      all['Range'] = 'bytes=0-0';
      const options: http.HttpRequestOptions = {
        method: http.RequestMethod.GET,
        header: all,
        expectDataType: http.HttpDataType.ARRAY_BUFFER,
        connectTimeout: DEFAULT_CONNECT_TIMEOUT,
        readTimeout: DEFAULT_READ_TIMEOUT
      };
      const response: http.HttpResponse = await request.request(url, options);
      const head: Record<string, string> = toHeaders(response.header);
      const range: string = head['content-range'] ?? '';
      const slash: number = range.lastIndexOf('/');
      if (slash >= 0) {
        const value: number = Number(range.substring(slash + 1));
        if (!Number.isNaN(value) && value > 0) {
          return value;
        }
      }
      const length: number = Number(head['content-length'] ?? '0');
      return Number.isNaN(length) ? 0 : length;
    } catch (error) {
      hilog.warn(DOMAIN, TAG, 'probeSize %{public}s failed: %{public}s',
        url.substring(0, 120), describe(error));
      return 0;
    } finally {
      request.destroy();
    }
  }

  private static assertOk(code: number, url: string): void {
    if (code < 200 || code >= 300) {
      throw new Error(`HTTP ${code} (${url.substring(0, 80)})`);
    }
  }

  private static asText(result: Object): string {
    if (typeof result === 'string') {
      return result as string;
    }
    const wrapped: Record<string, Object> = result as Record<string, Object>;
    const data: Object | undefined = wrapped['data'];
    if (data !== undefined) {
      return String(data);
    }
    return JSON.stringify(result);
  }

  private static bytesToArrayBuffer(bytes: Uint8Array): ArrayBuffer {
    const out: Uint8Array = new Uint8Array(bytes.length);
    out.set(bytes);
    return out.buffer;
  }
}
