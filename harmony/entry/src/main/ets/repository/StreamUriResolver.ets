// 职责：播放 URI 解析编排（第三批-A/D 接线）——闭合第二批留下的 PlaybackController.bindUriResolver
// 与 LocalStreamProxy 零调用点。FNOS 签名流 / WebDAV 鉴权流统一经本地代理注入请求头后交给 AVPlayer。
// 依据：Q-02 代理方案、差异表 SRC-18/SEC-07、CC-01（SMB 纯 ArkTS）。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import { hilog } from '@kit.PerformanceAnalysisKit';
import { Song, SourceType, toPlaybackUri } from '../model/Song';
import { NasSource } from '../model/NasSource';
import { musicLibrary } from '../services/MusicLibrary';
import { FnosApi, FnosSession } from '../services/FnosApi';
import { WebDavClient } from '../services/net/WebDavClient';
import { ProxyStream, fnosProxyStream, localStreamProxy } from '../services/net/LocalStreamProxy';
import { smbUri } from '../services/net/SmbClient';
import { hostOf } from '../core/UrlNormalizer';
import { playbackController } from '../playback/PlaybackController';
import { messageFor, ErrorCodes } from '../services/ErrorMapper';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'StreamUriResolver';

/** 由曲目还原 FNOS guid：优先 uri 的 guid 查询参数，其次 `fnos://` 自定义格式。 */
export function fnosGuidOf(song: Song): string {
  const uri: string = song.uri;
  const query: number = uri.indexOf('guid=');
  if (query >= 0) {
    const rest: string = uri.substring(query + 5).split('&')[0];
    try {
      return decodeURIComponent(rest);
    } catch (error) {
      return rest;
    }
  }
  if (uri.startsWith('fnos://')) {
    const parts: string[] = uri.substring(7).split('/');
    return parts.length > 1 ? parts[parts.length - 1] : '';
  }
  return '';
}

/** 从音源列表按 sourceId 定位配置；找不到返回 undefined，由调用方给出中文错误。 */
async function sourceById(sourceId: string): Promise<NasSource | undefined> {
  const sources: NasSource[] = await musicLibrary.listSources();
  return sources.find((item: NasSource): boolean => item.id === sourceId);
}

async function passwordOf(source: NasSource): Promise<string> {
  if (source.anonymous || source.passwordEncrypted.length === 0) {
    return '';
  }
  try {
    return await musicLibrary.decryptPassword(source.passwordEncrypted);
  } catch (error) {
    throw new Error(messageFor(ErrorCodes.CRED_DECRYPT));
  }
}

/** 构造 FNOS 客户端，并保证有 token（内存会话优先，过期自动重登）。 */
export async function fnosApiFor(source: NasSource): Promise<FnosApi> {
  const password: string = await passwordOf(source);
  const api: FnosApi = new FnosApi(source.baseUrl, source.username, password, source.id);
  let token: string | undefined = FnosSession.get(source.id);
  if (token === undefined || token.length === 0) {
    token = await api.login();
  }
  return api;
}

export class StreamUriResolver {
  /** 注入到 Controller；此后所有 play() 均经本解析器。 */
  bindToController(): void {
    playbackController.bindUriResolver((song: Song): Promise<string> => this.resolve(song));
  }

  /** 解析实际播放地址；FNOS / WebDAV 会（重）启动 127.0.0.1 本地代理。 */
  async resolve(song: Song): Promise<string> {
    if (song.sourceType === SourceType.FNOS) {
      return await this.resolveFnos(song);
    }
    if (song.sourceType === SourceType.WEBDAV) {
      return await this.resolveWebDav(song);
    }
    if (song.sourceType === SourceType.SMB) {
      // SMB2 是二进制会话协议，不能当成 HTTP 上游代理；由 SmbBrowser + 沙箱缓存路径承接。
      // 此处不静默失败：记录警告并回退到标准 URI，真机需验证缓存落盘后再播放。
      hilog.warn(DOMAIN, TAG, 'SMB stream needs local cache path: %{public}s', song.id);
      const source: NasSource | undefined = await sourceById(song.sourceId);
      return source === undefined ? song.uri : smbUri(source, song.uri);
    }
    return toPlaybackUri(song);
  }

  private async resolveFnos(song: Song): Promise<string> {
    const guid: string = fnosGuidOf(song);
    const source: NasSource | undefined = await sourceById(song.sourceId);
    if (guid.length === 0 || source === undefined) {
      throw new Error(messageFor(ErrorCodes.PLAY_SOURCE_UNAVAILABLE));
    }
    const api: FnosApi = await fnosApiFor(source);
    const token: string = FnosSession.get(source.id) ?? '';
    const stream: ProxyStream = await fnosProxyStream(api, guid, token);
    const url: string = await localStreamProxy.start(stream);
    hilog.info(DOMAIN, TAG, 'FNOS proxy started on port %{public}d', localStreamProxy.currentPort());
    return url;
  }

  private async resolveWebDav(song: Song): Promise<string> {
    const source: NasSource | undefined = await sourceById(song.sourceId);
    if (source === undefined) {
      throw new Error(messageFor(ErrorCodes.PLAY_SOURCE_UNAVAILABLE));
    }
    const password: string = await passwordOf(source);
    const client: WebDavClient = new WebDavClient(source.baseUrl, source.username, password);
    const upstream: string = song.uri.length > 0 ? song.uri : song.folder;
    const stream: ProxyStream = {
      upstreamUrl: upstream,
      headers: client.headers(),
      upstreamHost: hostOf(upstream)
    };
    return await localStreamProxy.start(stream);
  }

  /** 退出时释放代理端口（由 PlaybackLifecycle 调用）。 */
  async stop(): Promise<void> {
    await localStreamProxy.stop();
  }
}

/** 全局单例。 */
export const streamUriResolver: StreamUriResolver = new StreamUriResolver();
