// 职责：在线音源 key 管理（SET-11）——启用白名单、一次性迁移补漏、至少保留一个、
// 本机音源服务地址自动探测/手动设置/恢复默认、服务地址变更后触发重搜。
// 合规：默认只启用当前已注册且合规的音源（CC-01-Q07 插件架构默认合规源），
// 不内置任何商业平台非官方接口；白名单过滤防止未知 key 注入。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import { common } from '@kit.AbilityKit';
import { preferences } from '@kit.ArkData';
import { WebSourceKey, webSourceKeyFrom } from '../../model/OnlineTrack';
import { onlineSearchService } from './OnlineSearchService';
import { prefString, prefNumber, prefBoolean } from '../store/PrefsValue';

const STORE_NAME: string = 'nasmusic_online_keys';
const K_ENABLED: string = 'enabled_web_source_keys';
const K_MIGRATED: string = 'online_keys_migrated_v1';
const K_SERVICE_URL: string = 'musicdl_service_url';
const DEFAULT_SERVICE_URL: string = 'http://10.0.2.2:5000';
/** 白名单：只允许 PRD SET-11 列出的四个 key。 */
const WHITELIST: WebSourceKey[] = [
  WebSourceKey.NETEASE, WebSourceKey.KUWO, WebSourceKey.QQ, WebSourceKey.MUSICDL
];
/** 默认启用：与 OnlineSearchService 阶段1 注册的咪咕 + 酷我一致。 */
const DEFAULT_KEYS: WebSourceKey[] = [WebSourceKey.MUSICDL, WebSourceKey.KUWO];

export function isWhitelistedKey(key: WebSourceKey): boolean {
  return WHITELIST.indexOf(key) >= 0;
}

export function parseKeys(text: string): WebSourceKey[] {
  try {
    const raw: string[] = JSON.parse(text) as string[];
    const out: WebSourceKey[] = [];
    for (const item of raw) {
      const key: WebSourceKey | undefined = webSourceKeyFrom(item);
      if (key !== undefined && isWhitelistedKey(key) && out.indexOf(key) < 0) {
        out.push(key);
      }
    }
    return out;
  } catch (error) {
    return [];
  }
}

/** 至少保留一个：无论用户如何关闭，都不返回空集合。 */
export function ensureAtLeastOne(keys: WebSourceKey[]): WebSourceKey[] {
  const clean: WebSourceKey[] = keys.filter(isWhitelistedKey);
  if (clean.length === 0) {
    return DEFAULT_KEYS.slice();
  }
  return clean;
}

/** 自动探测主机别名（安卓含模拟器 10.0.2.2；鸿蒙按候选顺序返回首个可用地址）。 */
export function serviceUrlCandidates(): string[] {
  return [
    'http://127.0.0.1:5000',
    'http://10.0.2.2:5000',
    'http://localhost:5000'
  ];
}

export class OnlineKeyStore {
  private context: common.Context | undefined = undefined;
  private store: preferences.Preferences | undefined = undefined;
  private onServiceUrlChanged: (() => void) | undefined = undefined;

  attachContext(context: common.Context): void {
    this.context = context;
  }

  setServiceUrlChangedListener(listener: () => void): void {
    this.onServiceUrlChanged = listener;
  }

  private async getStore(): Promise<preferences.Preferences> {
    if (this.store === undefined) {
      if (this.context === undefined) {
        throw new Error('OnlineKeyStore 尚未绑定 Context');
      }
      this.store = await preferences.getPreferences(this.context, STORE_NAME);
    }
    return this.store;
  }

  /** 一次性迁移：写入默认启用列表，之后尊重用户显式选择；await flush 保证落盘。 */
  async migrate(): Promise<void> {
    const store: preferences.Preferences = await this.getStore();
    if (await store.get(K_MIGRATED, false)) {
      return;
    }
    await store.put(K_ENABLED, JSON.stringify(DEFAULT_KEYS));
    await store.put(K_SERVICE_URL, DEFAULT_SERVICE_URL);
    await store.put(K_MIGRATED, true);
    await store.flush();
  }

  async enabledKeys(): Promise<WebSourceKey[]> {
    await this.migrate();
    const store: preferences.Preferences = await this.getStore();
    const text: string = await prefString(store, K_ENABLED, JSON.stringify(DEFAULT_KEYS));
    const registered: WebSourceKey[] = onlineSearchService.enabledKeys();
    const parsed: WebSourceKey[] = parseKeys(text)
      .filter((key: WebSourceKey): boolean => registered.indexOf(key) >= 0);
    return ensureAtLeastOne(parsed.length > 0 ? parsed : DEFAULT_KEYS);
  }

  /** 开关某个 key；关闭最后一个时自动回落默认集合（至少保留一个）。 */
  async toggle(key: WebSourceKey, enabled: boolean): Promise<WebSourceKey[]> {
    if (!isWhitelistedKey(key)) {
      return await this.enabledKeys();
    }
    const current: WebSourceKey[] = await this.enabledKeys();
    let next: WebSourceKey[] = enabled
      ? (current.indexOf(key) >= 0 ? current.slice() : current.concat([key]))
      : current.filter((item: WebSourceKey): boolean => item !== key);
    next = ensureAtLeastOne(next);
    const store: preferences.Preferences = await this.getStore();
    await store.put(K_ENABLED, JSON.stringify(next));
    await store.flush();
    return next;
  }

  async serviceUrl(): Promise<string> {
    await this.migrate();
    const store: preferences.Preferences = await this.getStore();
    return await prefString(store, K_SERVICE_URL, DEFAULT_SERVICE_URL);
  }

  /** 手动设置服务地址；变更后触发重搜（由 UI 注入 listener）。 */
  async setServiceUrl(url: string): Promise<void> {
    const clean: string = url.trim().replace(/\/+$/, '');
    const store: preferences.Preferences = await this.getStore();
    await store.put(K_SERVICE_URL, clean.length > 0 ? clean : DEFAULT_SERVICE_URL);
    await store.flush();
    if (this.onServiceUrlChanged !== undefined) {
      this.onServiceUrlChanged();
    }
  }

  async resetServiceUrl(): Promise<void> {
    await this.setServiceUrl(DEFAULT_SERVICE_URL);
  }
}

/** 全局单例。 */
export const onlineKeyStore: OnlineKeyStore = new OnlineKeyStore();
