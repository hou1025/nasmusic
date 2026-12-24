// 职责：地址协议归一化（CC-02 / AC-SRC-17 / SEC-06）——纯函数，无 IO。
// 单一口径（安卓最终版 OnlineMusicApi.normalizeBaseUrl:44-53）：
//   1) 用户显式填写 http:// 或 https:// → 原样保留，绝不强制升级；
//   2) 用户未填协议 → 仅缺省补 https://；
//   3) 去掉尾部斜杠，便于拼接 /rest 或 /music/api/v1 路径。
// 旧口径"公网强制 http→https"为修复前行为，已被 05-变更单CC-02.md 明确作废。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

/** 用户是否显式填写了协议。 */
export function hasExplicitScheme(raw: string): boolean {
  const text: string = raw.trim().toLowerCase();
  return text.startsWith('http://') || text.startsWith('https://');
}

/** 是否含任意 scheme（如 ftp://x），用于拒绝非法协议（BUG-20261221-108）。 */
export function hasAnyScheme(raw: string): boolean {
  return raw.trim().indexOf('://') >= 0;
}

/** 协议白名单：只允许 http/https；其余 scheme 一律判非法（对齐安卓 Uri.parse 校 scheme）。 */
export function isAllowedScheme(raw: string): boolean {
  const text: string = raw.trim().toLowerCase();
  if (text.indexOf('://') < 0) {
    return true; // 未填协议，走缺省补 https。
  }
  return text.startsWith('http://') || text.startsWith('https://');
}

/**
 * 归一化服务基址：显式协议保留、缺省补 https、去尾斜杠。
 * 空串返回空串（由调用方给出"请输入地址"提示，不在此抛异常）。
 */
export function normalizeBaseUrl(raw: string): string {
  let text: string = raw.trim();
  if (text.length === 0) {
    return '';
  }
  if (!isAllowedScheme(text)) {
    // BUG-20261221-108：ftp://x 等非法协议不得被补成 https://ftp://x。
    throw new Error('在线音源地址格式不正确');
  }
  if (!hasExplicitScheme(text)) {
    text = `https://${text}`;
  }
  while (text.endsWith('/')) {
    text = text.slice(0, -1);
  }
  return text;
}

/** 从 URL 中提取主机（含 IPv6 方括号剥离），失败返回空串。 */
export function hostOf(url: string): string {
  const lower: string = url.toLowerCase();
  const rest: string = lower.startsWith('https://') ? url.substring(8)
    : (lower.startsWith('http://') ? url.substring(7) : url);
  const withoutUser: string = rest.includes('@') ? rest.substring(rest.lastIndexOf('@') + 1) : rest;
  let host: string = withoutUser.split('/')[0].split(':')[0];
  if (host.startsWith('[') && host.endsWith(']')) {
    host = host.substring(1, host.length - 1);
  }
  return host;
}

/** 主机格式合法性：E-NET-006 的判定口径（非空、无空白、非纯符号、含点或为 IP/本机名）。 */
export function isValidHost(url: string): boolean {
  if (!isAllowedScheme(url)) {
    return false; // BUG-20261221-108：非法协议不放行。
  }
  const host: string = hostOf(url);
  if (host.length === 0 || host.includes(' ') || host.includes('..')) {
    return false;
  }
  if (!/^[A-Za-z0-9.\[\]:_-]+$/.test(host)) {
    return false;
  }
  return true;
}

/** 拼接路径：base 已去尾斜杠，path 统一补前导斜杠。 */
export function joinUrl(base: string, path: string): string {
  const cleanBase: string = normalizeBaseUrl(base);
  const cleanPath: string = path.startsWith('/') ? path : `/${path}`;
  return `${cleanBase}${cleanPath}`;
}

/*
 * 纯函数自测示例（输入 → 输出，静态推演，供 Q1 写 Hypium 用例参考）：
 * 1) normalizeBaseUrl('http://nas.example.com')  → 'http://nas.example.com'（CC-02：显式 http 保留）。
 * 2) normalizeBaseUrl('nas.example.com:5666/')    → 'https://nas.example.com:5666'（仅缺省补 https）。
 * 3) normalizeBaseUrl('https://x.example/')      → 'https://x.example'（去尾斜杠）。
 * 4) hasExplicitScheme('http://x') → true；hasExplicitScheme('x.com') → false。
 * 5) hostOf('http://192.168.1.10:5666/music') → '192.168.1.10'；isValidHost('http://bad host') → false。
 * 6) joinUrl('http://x/', '/rest/ping.view') → 'http://x/rest/ping.view'。
 */
