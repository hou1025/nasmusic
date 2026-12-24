// 职责：错误码 → 统一中文文案映射（PLAY-17 及全局错误分发）。
// 单一事实源：harmony/docs/spec/error-and-analytics.md 的六类错误码表（E-NET/SCAN/PLAY/CRED/DL/PERM）。
// 分层口径（该文档 §2.8）：底层归一为 E-* 码 + 原始 message → state 层映射为文案 → UI 只展示文案。
// 静默类（E-PLAY-005/006）只写日志、不弹 UI，由 isSilent() 判定。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

/** 错误码前缀常量，供 services 层归一抛错时引用。 */
export class ErrorCodes {
  static readonly NET_401: string = 'E-NET-001';
  static readonly NET_404: string = 'E-NET-002';
  static readonly NET_TIMEOUT: string = 'E-NET-003';
  static readonly NET_OFFLINE: string = 'E-NET-004';
  static readonly NET_UNREACHABLE: string = 'E-NET-005';
  static readonly NET_BAD_HOST: string = 'E-NET-006';
  static readonly NET_PARSE: string = 'E-NET-007';
  static readonly SCAN_PARTIAL: string = 'E-SCAN-001';
  static readonly SCAN_LIMIT: string = 'E-SCAN-002';
  static readonly SCAN_ABNORMAL: string = 'E-SCAN-003';
  static readonly SCAN_CANCELED: string = 'E-SCAN-004';
  static readonly SCAN_EMPTY: string = 'E-SCAN-005';
  static readonly PLAY_SOURCE: string = 'E-PLAY-001';
  static readonly PLAY_REASON: string = 'E-PLAY-002';
  static readonly PLAY_FALLBACK: string = 'E-PLAY-003';
  static readonly PLAY_SOURCE_UNAVAILABLE: string = 'E-PLAY-004';
  static readonly PLAY_ONLINE_LINK: string = 'E-PLAY-005';
  static readonly PLAY_NO_SOURCE: string = 'E-PLAY-006';
  static readonly CRED_EXPIRED: string = 'E-CRED-001';
  static readonly CRED_BAD_PASSWORD: string = 'E-CRED-002';
  static readonly CRED_NO_TOKEN: string = 'E-CRED-003';
  static readonly CRED_DECRYPT: string = 'E-CRED-004';
  static readonly CRED_ENCRYPT: string = 'E-CRED-005';
  static readonly CRED_CROSS_HOST: string = 'E-CRED-006';
  static readonly CRED_CHALLENGE: string = 'E-CRED-007';
  static readonly DL_FAILED: string = 'E-DL-001';
  static readonly DL_INCOMPLETE: string = 'E-DL-002';
  static readonly DL_BAD_PATH: string = 'E-DL-003';
  static readonly DL_NO_PERMISSION: string = 'E-DL-004';
  static readonly DL_RESTRICTED: string = 'E-DL-005';
  static readonly PERM_READ_MEDIA: string = 'E-PERM-001';
  static readonly PERM_DELETE: string = 'E-PERM-002';
  static readonly PERM_BACKGROUND: string = 'E-PERM-003';
  static readonly UNKNOWN: string = 'E-UNKNOWN';
}

/** 错误码 → 鸿蒙统一中文文案。文案与事实源逐字一致，不在此新增或改写。 */
const MESSAGES: Map<string, string> = new Map<string, string>([
  // 网络类
  [ErrorCodes.NET_401, '用户名或密码错误，或账号无访问权限'],
  [ErrorCodes.NET_404, '找不到服务地址，请检查 URL 是否指向 /rest 所在服务根路径'],
  [ErrorCodes.NET_TIMEOUT, '连接超时，请检查网络与服务器是否在线'],
  [ErrorCodes.NET_OFFLINE, '网络不可用，请检查网络后重试'],
  [ErrorCodes.NET_UNREACHABLE, '服务器不可达（HTTP xxx）'],
  [ErrorCodes.NET_BAD_HOST, '服务器地址格式不正确'],
  [ErrorCodes.NET_PARSE, '服务器返回了无法解析的内容'],
  // 扫描类
  [ErrorCodes.SCAN_PARTIAL, '部分目录读取失败，已保留上次曲库'],
  [ErrorCodes.SCAN_LIMIT, '目录数量过多，已停止在本目录继续扫描'],
  [ErrorCodes.SCAN_ABNORMAL, '曲库数据异常，请稍后重试'],
  [ErrorCodes.SCAN_CANCELED, '已取消扫描（不写回部分结果）'],
  [ErrorCodes.SCAN_EMPTY, '该音源暂无可用曲目'],
  // 播放类（E-PLAY-001 与安卓逐字一致）
  [ErrorCodes.PLAY_SOURCE, '播放失败：网络不可用、路径失效或没有访问权限，请检查后重试'],
  [ErrorCodes.PLAY_REASON, '播放失败'],
  [ErrorCodes.PLAY_FALLBACK, '播放失败，请重试'],
  [ErrorCodes.PLAY_SOURCE_UNAVAILABLE, '音源不可用，已停止播放以保护账号安全'],
  [ErrorCodes.PLAY_ONLINE_LINK, ''],
  [ErrorCodes.PLAY_NO_SOURCE, ''],
  // 凭据与安全类
  [ErrorCodes.CRED_EXPIRED, '飞牛音乐登录已过期，请重新登录'],
  [ErrorCodes.CRED_BAD_PASSWORD, '账号或密码错误（code=xxx）'],
  [ErrorCodes.CRED_NO_TOKEN, '服务器没有返回登录凭证'],
  [ErrorCodes.CRED_DECRYPT, '凭据格式无效，请重新输入密码'],
  [ErrorCodes.CRED_ENCRYPT, '凭据加密失败，请重试'],
  [ErrorCodes.CRED_CROSS_HOST, '服务器跳转到其他主机，已停止以保护登录凭证。请确认已开启 FN Connect 中继。'],
  [ErrorCodes.CRED_CHALLENGE, 'FN Connect 返回了网页校验页。请先在浏览器用同一 FN ID 登录完成设备校验，再回到应用重试。'],
  // 下载类
  [ErrorCodes.DL_FAILED, '下载失败，请重试'],
  [ErrorCodes.DL_INCOMPLETE, '文件不完整，已保留分片，请重试'],
  [ErrorCodes.DL_BAD_PATH, '下载路径不合法，已使用默认目录'],
  [ErrorCodes.DL_NO_PERMISSION, '无存储权限，请到设置中开启'],
  [ErrorCodes.DL_RESTRICTED, '该曲目受限，暂不支持下载'],
  // 权限类
  [ErrorCodes.PERM_READ_MEDIA, '需要媒体读取权限才能显示本地歌曲，请到设置中开启'],
  [ErrorCodes.PERM_DELETE, '无删除权限，请到设置中开启后重试'],
  [ErrorCodes.PERM_BACKGROUND, '后台播放可能受限，请到设置中开启'],
  // 兜底
  [ErrorCodes.UNKNOWN, '操作失败，请稍后重试']
]);

/** 静默类错误码：只写诊断日志，不弹 Toast/弹窗（PLAY-20/SRC-21 语义）。 */
const SILENT_CODES: Set<string> = new Set<string>([
  ErrorCodes.PLAY_ONLINE_LINK, ErrorCodes.PLAY_NO_SOURCE
]);

/** 是否静默错误。 */
export function isSilent(code: string): boolean {
  return SILENT_CODES.has(code);
}

/**
 * 把错误码映射为统一中文文案。
 * - 未知码回落到通用文案，绝不返回空白或英文堆栈。
 * - 带占位符的文案（xxx / reason）由调用方用 describeWith() 注入，避免本层拼接逻辑外泄。
 */
export function messageFor(code: string): string {
  const value: string | undefined = MESSAGES.get(code);
  return value === undefined || value.length === 0 ? (MESSAGES.get(ErrorCodes.UNKNOWN) ?? '操作失败，请稍后重试') : value;
}

/**
 * 带原始 reason / code 的文案生成（E-PLAY-002 / E-CRED-002 / E-NET-005）。
 * reason 为空时按事实源总则第 4 条回落到兜底文案，不显示空白。
 */
export function describeWith(code: string, reason: string): string {
  if (code === ErrorCodes.PLAY_REASON) {
    return reason.length > 0 ? `播放失败：${reason}` : messageFor(ErrorCodes.PLAY_FALLBACK);
  }
  if (code === ErrorCodes.CRED_BAD_PASSWORD) {
    return reason.length > 0 ? `账号或密码错误（${reason}）` : messageFor(ErrorCodes.CRED_BAD_PASSWORD);
  }
  if (code === ErrorCodes.NET_UNREACHABLE) {
    return reason.length > 0 ? `服务器不可达（${reason}）` : messageFor(ErrorCodes.NET_UNREACHABLE);
  }
  return messageFor(code);
}

/**
 * HTTP 状态码 → 网络类错误码（复用 OnlineMusicApi.describeException 的映射口径）。
 */
export function fromHttpStatus(status: number): string {
  if (status === 401 || status === 403) return ErrorCodes.NET_401;
  if (status === 404) return ErrorCodes.NET_404;
  if (status <= 0) return ErrorCodes.NET_OFFLINE;
  return ErrorCodes.NET_UNREACHABLE;
}

/*
 * 纯函数自测示例（输入 → 输出，静态推演，供 Q1 写 Hypium 用例参考）：
 * 1) messageFor('E-NET-001') → '用户名或密码错误，或账号无访问权限'。
 * 2) describeWith('E-PLAY-002','Source error') → '播放失败：Source error'；空 reason → '播放失败，请重试'。
 * 3) messageFor('E-PLAY-005') → 兜底文案（但 isSilent=true，UI 不应展示，只写日志）。
 * 4) fromHttpStatus(401) → E-NET-001；fromHttpStatus(404) → E-NET-002；fromHttpStatus(500) → E-NET-005。
 * 5) messageFor('不存在的码') → '操作失败，请稍后重试'，不返回空白/英文堆栈。
 */
