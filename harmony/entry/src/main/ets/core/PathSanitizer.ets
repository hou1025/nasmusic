// 职责：下载目录/文件名清洗（DL-05/DL-08）。
// 移植 Android 端 core/DownloadFolder.kt 的 sanitize 与文件名清洗口径：
// 非法字符转空格、去首尾分隔符与点、剔除 .. 穿越段、限制层级与长度、空值回落到默认目录。
// 纯函数、无 IO；沙箱写入由后续批次 DownloadRepository 负责。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

/** 默认下载子目录（相对“音乐”目录）。 */
export const DEFAULT_DOWNLOAD_FOLDER: string = 'NasMusic';
/** 单段最大字符数。 */
const MAX_SEGMENT: number = 40;
/** 最多层级数。 */
const MAX_SEGMENTS: number = 4;
/** 文件名最大字符数（含扩展名）。 */
const MAX_FILENAME: number = 120;

// 非法字符：反斜杠、冒号、星号、问号、双引号、尖括号、竖线、控制字符。
// ArkTS 正则不支持 \p{Cntrl}，改用显式控制字符区间 \x00-\x1F\x7F。
const ILLEGAL_RE: RegExp = /[\\/:*?"<>|\x00-\x1F\x7F]/g;

/** 去掉首尾的点与空格（对齐 Kotlin trim('.', ' ')）。 */
function trimDotsAndSpaces(value: string): string {
  let start: number = 0;
  let end: number = value.length;
  while (start < end && (value.charAt(start) === '.' || value.charAt(start) === ' ')) {
    start++;
  }
  while (end > start && (value.charAt(end - 1) === '.' || value.charAt(end - 1) === ' ')) {
    end--;
  }
  return value.substring(start, end);
}

/**
 * 清洗用户输入的下载目录：按 / 或 \ 分段，非法字符转空格，去首尾点与空格，
 * 剔除 '.'/'..' 与空段，限制层级与每段长度，返回 '/' 连接的相对路径；全空回落默认。
 * AC-DL-05：含 '..' 的路径被清洗后不含 '..'。
 */
export function sanitizeFolder(raw: string): string {
  const segments: string[] = raw.trim()
    .split(/[/\\]/)
    .map((s: string): string => trimDotsAndSpaces(s.replace(ILLEGAL_RE, ' ').trim()))
    .filter((s: string): boolean => s.length > 0 && s !== '.' && s !== '..')
    .slice(0, MAX_SEGMENTS)
    .map((s: string): string => s.substring(0, MAX_SEGMENT));
  const joined: string = segments.join('/');
  return joined.length === 0 ? DEFAULT_DOWNLOAD_FOLDER : joined;
}

/**
 * 清洗文件名（DL-08）：去除路径分隔符与非法字符，禁止 '.'/'..'，限制长度，
 * 空回落 '未命名'。不改动扩展名的语义（调用方自行拼接扩展名）。
 */
export function sanitizeFileName(raw: string): string {
  // 文件名不允许路径分隔符：替换而非保留层级。
  const noPath: string = raw.replace(/[\\/]/g, ' ');
  const cleaned: string = trimDotsAndSpaces(noPath.replace(ILLEGAL_RE, ' ').trim());
  if (cleaned.length === 0) {
    return '未命名';
  }
  return cleaned.substring(0, MAX_FILENAME);
}

/** 相对“音乐”目录的完整路径文本（对齐 DownloadFolder.relativePath）。 */
export function relativePath(folder: string): string {
  return `Music/${sanitizeFolder(folder)}`;
}

/** 是否为默认目录（默认目录在 SAF 场景表示“直接存到所选文件夹”，不额外套子目录）。 */
export function isDefaultFolder(folder: string): boolean {
  return sanitizeFolder(folder) === DEFAULT_DOWNLOAD_FOLDER;
}

/*
 * 纯函数自测示例（输入 → 输出，静态推演，供 Q1 写 Hypium 用例参考）：
 * 1) sanitizeFolder("NasMusic/在线音乐") → "NasMusic/在线音乐"（合法多级保留）。
 * 2) sanitizeFolder("../secret/..//x") → "secret/x"（穿越段与空段剔除，无 '..'）。
 * 3) sanitizeFolder("a\\b:c*?\"<>|d") → "a/b c d"（反斜杠当分隔、非法字符转空格）。
 * 4) sanitizeFolder("") / sanitizeFolder("../../..") → "NasMusic"（回落默认）。
 * 5) sanitizeFolder 5 段以上 → 只取前 4 段；单段超 40 字符 → 截断到 40。
 * 6) sanitizeFileName("周杰伦/晴天.flac") → "周杰伦 晴天.flac"（分隔符转空格，扩展名保留）。
 * 7) sanitizeFileName("..") → "未命名"；超长名 → 截断到 120 字符。
 */
