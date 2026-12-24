// 四音源统一接口与公共解析工具（方案B 阶段1）。
// 冻结契约见 team-lead / mobile-architect V1.1：WebSourceKey 仅 4 值，咪咕对应 musicdl。
import util from '@ohos.util';
import {
  OnlineTrack, OnlineSourceOutcome, AudioTarget, WebSourceKey,
  emptyOnlineSourceOutcome
} from '../../model/OnlineTrack';

/** 每个音源必须实现的接口；新增音源（阶段2 QQ/网易）只需实现它并注册到 OnlineSearchService。 */
export interface SearchSource {
  readonly key: WebSourceKey;
  /** 关键词搜索，返回单源结果（含耗时与错误），不得抛异常到编排层。 */
  search(keyword: string): Promise<OnlineSourceOutcome>;
  /** 点播前解析真实音频地址；失败返回 url 为空的 AudioTarget，由 UI 弱化提示。 */
  resolveUrl(track: OnlineTrack): Promise<AudioTarget>;
  /** 歌词文本；无歌词返回空串。 */
  lyric(target: AudioTarget): Promise<string>;
  /** 封面直链（同步可得）；无封面返回空串。 */
  cover(track: OnlineTrack): string;
}

/** 生成与 Python urlencode/quote_plus(safe='') 一致的编码：空格→'+'，其余非安全字符→%XX。 */
export function quotePlus(text: string): string {
  const encoder: util.TextEncoder = new util.TextEncoder();
  const bytes: Uint8Array = encoder.encode(text);
  let out: string = '';
  const hex: string = '0123456789ABCDEF';
  for (let i: number = 0; i < bytes.length; i++) {
    const b: number = bytes[i];
    const isAlphaNum: boolean = (b >= 0x41 && b <= 0x5A) || (b >= 0x61 && b <= 0x7A) ||
      (b >= 0x30 && b <= 0x39);
    const isSafe: boolean = b === 0x5F || b === 0x2E || b === 0x2D || b === 0x7E;
    if (isAlphaNum || isSafe) {
      out += String.fromCharCode(b);
    } else if (b === 0x20) {
      out += '+';
    } else {
      out += `%${hex[b >> 4]}${hex[b & 0x0F]}`;
    }
  }
  return out;
}

/** 逐字段安全取值，对齐 Python safeextractfromdict。 */
export function safeStr(obj: Object | undefined, key: string, fallback: string = ''): string {
  if (obj === undefined) {
    return fallback;
  }
  const dict: Record<string, Object> = obj as Record<string, Object>;
  const value: Object | undefined = dict[key];
  if (value === undefined || value === null) {
    return fallback;
  }
  if (typeof value === 'string') {
    return (value as string).length > 0 ? value as string : fallback;
  }
  if (typeof value === 'number' || typeof value === 'boolean') {
    return String(value);
  }
  return fallback;
}

export function safeNumber(obj: Object | undefined, key: string, fallback: number = 0): number {
  if (obj === undefined) {
    return fallback;
  }
  const dict: Record<string, Object> = obj as Record<string, Object>;
  const value: Object | undefined = dict[key];
  if (value === undefined || value === null) {
    return fallback;
  }
  const parsed: number = typeof value === 'number' ? value as number : Number(String(value));
  return Number.isNaN(parsed) ? fallback : parsed;
}

export function safeArray(obj: Object | undefined, key: string): Object[] {
  if (obj === undefined) {
    return [];
  }
  const dict: Record<string, Object> = obj as Record<string, Object>;
  const value: Object | undefined = dict[key];
  return Array.isArray(value) ? value as Object[] : [];
}

/** 对齐 legalizestring 的最小版：去 HTML 标签/转义、去控制字符、截长。 */
export function legalize(text: string): string {
  let out: string = text
    .replace(/&amp;/g, '&')
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"')
    .replace(/&#39;/g, "'")
    .replace(/<[^>]*>/g, '')
    .replace(/[\u0000-\u001F]/g, '')
    .trim();
  if (out.length === 0 || out === 'NULL') {
    return '';
  }
  return out.length > 255 ? out.substring(0, 255) : out;
}

/**
 * 归一化为可比较的去重键（小写、去空白与标点）。
 * 不使用 Unicode 属性转义 \p{P}/\p{S} + /u：ArkTS 正则子集对该语法支持需 DevEco 确认，
 * 改为显式列出常见标点/符号及 CJK 标点区间，行为等价且静态自洽。
 */
export function dedupeKey(title: string, artists: string[]): string {
  const base: string = `${title}${artists.join('')}`.toLowerCase();
  return base.replace(/[\s.,!?;:'"()\[\]{}<>\/\\|+*&^%$#@~_`=\-\u3000-\u303F\uFF00-\uFFEF]/g, '');
}

export function failedOutcome(source: WebSourceKey, error: string, elapsedMs: number): OnlineSourceOutcome {
  const out: OnlineSourceOutcome = emptyOnlineSourceOutcome(source);
  out.error = error;
  out.elapsedMs = elapsedMs;
  return out;
}
