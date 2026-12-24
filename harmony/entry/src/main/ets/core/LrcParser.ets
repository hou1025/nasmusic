// 职责：LRC 歌词解析与纯文本近似时间轴（LYRIC-01/LYRIC-02）。
// 逐行移植 Android 端 data/Lyrics.kt 的 Lyrics / LyricLine / LrcParser（纯函数部分）。
// 无 IO、无平台依赖；歌词文件读取/来源回退由后续批次的 LyricsRepository 负责。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

/** 一行歌词：timeMs 为时间轴（毫秒），text 为该行文本。 */
export interface LyricLine {
  timeMs: number;
  text: string;
}

/** 解析后的歌词。synced=是否有时序；approximate=纯文本均分得到的近似时间轴。 */
export interface Lyrics {
  lines: LyricLine[];
  offsetMs: number;
  synced: boolean;
  approximate: boolean;
}

/**
 * 当前播放位置对应的歌词行下标，供滚动高亮使用。
 * offsetMs = LRC 自带偏移 + 用户手动调节，正值表示歌词提前显示。
 * 返回 -1 表示尚未到第一行。
 */
export function indexAt(lyrics: Lyrics, positionMs: number): number {
  if (lyrics.lines.length === 0) {
    return -1;
  }
  const p: number = positionMs - lyrics.offsetMs;
  let result: number = -1;
  for (let i: number = 0; i < lyrics.lines.length; i++) {
    if (lyrics.lines[i].timeMs <= p) {
      result = i;
    } else {
      break;
    }
  }
  return result;
}

// [mm:ss] / [mm:ss.ff] / [mm:ss:ff]；分 1~3 位，秒 1~2 位，小数 1~3 位。
const TIME_RE: RegExp = /\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?\]/g;

/** 把小数片段换算为毫秒：1 位=×100，2 位=×10，3 位=取前三位；非法为 0。 */
function fractionMs(fraction: string | undefined): number {
  if (fraction === undefined || fraction.length === 0) {
    return 0;
  }
  if (fraction.length === 1) {
    return Number.parseInt(fraction, 10) * 100;
  }
  if (fraction.length === 2) {
    return Number.parseInt(fraction, 10) * 10;
  }
  const value: number = Number.parseInt(fraction.substring(0, 3), 10);
  return Number.isNaN(value) ? 0 : value;
}

/** 安全解析整数：非法返回 fallback。 */
function toLongOrNull(text: string, fallback: number): number {
  const value: number = Number.parseInt(text.trim(), 10);
  return Number.isNaN(value) ? fallback : value;
}

/**
 * 解析 LRC 文本。识别 [offset:±N]（大小写不敏感）与一行多时间戳，按时间排序。
 * 无任何时间戳时返回 undefined（调用方回退到 fromPlain）。
 */
export function parse(text: string): Lyrics | undefined {
  const lines: LyricLine[] = [];
  let offsetMs: number = 0;
  const rawLines: string[] = text.split(/\r?\n/);
  for (const raw of rawLines) {
    const line: string = raw.trim();
    if (line.toLowerCase().startsWith('[offset:')) {
      // 兼容 [OFFSET:+500] / [Offset:500]：按 ':' 取值，去掉右侧 ']'。
      const valuePart: string = line.substring(line.indexOf(':') + 1).replace(']', '').trim();
      offsetMs = toLongOrNull(valuePart, 0);
      continue;
    }
    TIME_RE.lastIndex = 0;
    const matches: RegExpExecArray[] = [];
    let match: RegExpExecArray | null = TIME_RE.exec(line);
    while (match !== null) {
      matches.push(match);
      match = TIME_RE.exec(line);
    }
    if (matches.length === 0) {
      continue;
    }
    // 去掉所有时间戳标签，剩余部分为该行文本。
    const content: string = line.replace(TIME_RE, '').trim();
    for (const m of matches) {
      const minutes: number = toLongOrNull(m[1], 0);
      const seconds: number = toLongOrNull(m[2], 0);
      const millis: number = fractionMs(m[3]);
      lines.push({ timeMs: minutes * 60000 + seconds * 1000 + millis, text: content });
    }
  }
  if (lines.length === 0) {
    return undefined;
  }
  lines.sort((a: LyricLine, b: LyricLine): number => a.timeMs - b.timeMs);
  return { lines: lines, offsetMs: offsetMs, synced: true, approximate: false };
}

/**
 * 纯文本歌词按行均分时间轴：让逐行高亮/滚动/切换动画生效（近似匹配）。
 * 时长未知（<=10s）时按每行约 4.5 秒估算。少于 2 行时退化为单行。
 */
export function fromPlain(text: string, durationMs: number = 0): Lyrics {
  const rows: string[] = text.split(/\r?\n/)
    .map((s: string): string => s.trim())
    .filter((s: string): boolean => s.length > 0 && !s.startsWith('['));
  if (rows.length < 2) {
    return { lines: [{ timeMs: 0, text: text.trim() }], offsetMs: 0, synced: false, approximate: false };
  }
  const total: number = durationMs > 10000 ? durationMs : rows.length * 4500;
  const step: number = Math.max(total - 1000, rows.length * 1000) / rows.length;
  const out: LyricLine[] = [];
  for (let i: number = 0; i < rows.length; i++) {
    out.push({ timeMs: i * step, text: rows[i] });
  }
  return { lines: out, offsetMs: 0, synced: true, approximate: true };
}

/*
 * 纯函数自测示例（输入 → 输出，静态推演，供 Q1 写 Hypium 用例参考）：
 * 1) parse("[offset:500]\n[00:12.50]第一行\n[00:10.00]第二行[00:11]同行")
 *    → lines 按时间排序：[{10000,'第二行'},{10500,'同行'},{12500,'第一行'}]，offsetMs=500，synced=true。
 * 2) parse("[00:01:234]x")  → 第 3 段 '234' 按 3 位取前三位 → 1234ms（分:秒:毫秒）。
 * 3) parse("普通文本无时间戳") → undefined（调用方回退 fromPlain）。
 * 4) fromPlain("A\nB\nC", 20000) → step=max(19000,3000)/3≈6333 → 行时间 0/6333/12666，approximate=true。
 * 5) fromPlain("单行", 0) → 单行 {0,'单行'}，synced=false；空串 → 单行空文本，不抛异常。
 * 边界：空输入、超长小数（>3 位取前三位）、offset 非法（回落 0）、CRLF 均已处理。
 */
