// 酷我加密/解密工具：逐位复刻 app/src/main/python/musicdl/modules/utils/kuwoutils.py。
// 关键：Python 用任意精度 int 做 64 位 DES 变体， ArkTS 的 number 位运算只有 32 位，
// 因此全部掩码/移位用 bigint（ArkTS 原生支持，n 后缀），再转回 number/Uint8Array。
// 无第三方密码库依赖；HarmonyOS NEXT 原生 ArkTS 实现。
import util from '@ohos.util';
import buffer from '@ohos.buffer';
import { zlib, BusinessError } from '@kit.BasicServicesKit';
import { hilog } from '@kit.PerformanceAnalysisKit';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'KuwoCipher';
const MASK32: bigint = (1n << 32n) - 1n;
const MASK64: bigint = (1n << 64n) - 1n;

const SECRET_KEY_SONG: number[] = [0x79, 0x6C, 0x7A, 0x73, 0x78, 0x6B, 0x77, 0x6D]; // "ylzsxkwm"
const SECRET_KEY_LYRIC: number[] = [0x79, 0x65, 0x65, 0x6C, 0x69, 0x6F, 0x6E]; // "yeelion"
const ARRAY_LS: number[] = [1, 1, 2, 2, 2, 2, 2, 2, 1, 2, 2, 2, 2, 2, 2, 1];
const ARRAY_LS_MASK: bigint[] = [0n, 0x100001n, 0x300003n];

const ARRAY_E: number[] = [
  31, 0, 1, 2, 3, 4, -1, -1, 3, 4, 5, 6, 7, 8, -1, -1,
  7, 8, 9, 10, 11, 12, -1, -1, 11, 12, 13, 14, 15, 16, -1, -1,
  15, 16, 17, 18, 19, 20, -1, -1, 19, 20, 21, 22, 23, 24, -1, -1,
  23, 24, 25, 26, 27, 28, -1, -1, 27, 28, 29, 30, 31, 30, -1, -1
];
const ARRAY_IP1: number[] = [
  39, 7, 47, 15, 55, 23, 63, 31, 38, 6, 46, 14, 54, 22, 62, 30,
  37, 5, 45, 13, 53, 21, 61, 29, 36, 4, 44, 12, 52, 20, 60, 28,
  35, 3, 43, 11, 51, 19, 59, 27, 34, 2, 42, 10, 50, 18, 58, 26,
  33, 1, 41, 9, 49, 17, 57, 25, 32, 0, 40, 8, 48, 16, 56, 24
];
const ARRAY_IP2: number[] = [
  57, 49, 41, 33, 25, 17, 9, 1, 59, 51, 43, 35, 27, 19, 11, 3,
  61, 53, 45, 37, 29, 21, 13, 5, 63, 55, 47, 39, 31, 23, 15, 7,
  56, 48, 40, 32, 24, 16, 8, 0, 58, 50, 42, 34, 26, 18, 10, 2,
  60, 52, 44, 36, 28, 20, 12, 4, 62, 54, 46, 38, 30, 22, 14, 6
];
const ARRAY_P: number[] = [
  15, 6, 19, 20, 28, 11, 27, 16, 0, 14, 22, 25, 4, 17, 30, 9,
  1, 7, 23, 13, 31, 26, 2, 8, 18, 12, 29, 5, 21, 10, 3, 24
];
const ARRAY_PC1: number[] = [
  56, 48, 40, 32, 24, 16, 8, 0, 57, 49, 41, 33, 25, 17, 9, 1,
  58, 50, 42, 34, 26, 18, 10, 2, 59, 51, 43, 35, 62, 54, 46, 38,
  30, 22, 14, 6, 61, 53, 45, 37, 29, 21, 13, 5, 60, 52, 44, 36,
  28, 20, 12, 4, 27, 19, 11, 3
];
const ARRAY_PC2: number[] = [
  13, 16, 10, 23, 0, 4, -1, -1, 2, 27, 14, 5, 20, 9, -1, -1,
  22, 18, 11, 3, 25, 7, -1, -1, 15, 6, 26, 19, 12, 1, -1, -1,
  40, 51, 30, 36, 46, 54, -1, -1, 29, 39, 50, 44, 32, 47, -1, -1,
  43, 48, 38, 55, 33, 52, -1, -1, 45, 41, 49, 35, 28, 31, -1, -1
];

const MATRIX_NSBOX: number[][] = [
  [14,4,3,15,2,13,5,3,13,14,6,9,11,2,0,5,4,1,10,12,15,6,9,10,1,8,12,7,8,11,7,0,0,15,10,5,14,4,9,10,7,8,12,3,13,1,3,6,15,12,6,11,2,9,5,0,4,2,11,14,1,7,8,13],
  [15,0,9,5,6,10,12,9,8,7,2,12,3,13,5,2,1,14,7,8,11,4,0,3,14,11,13,6,4,1,10,15,3,13,12,11,15,3,6,0,4,10,1,7,8,4,11,14,13,8,0,6,2,15,9,5,7,1,10,12,14,2,5,9],
  [10,13,1,11,6,8,11,5,9,4,12,2,15,3,2,14,0,6,13,1,3,15,4,10,14,9,7,12,5,0,8,7,13,1,2,4,3,6,12,11,0,13,5,14,6,8,15,2,7,10,8,15,4,9,11,5,9,0,14,3,10,7,1,12],
  [7,10,1,15,0,12,11,5,14,9,8,3,9,7,4,8,13,6,2,1,6,11,12,2,3,0,5,14,10,13,15,4,13,3,4,9,6,10,1,12,11,0,2,5,0,13,14,2,8,15,7,4,15,1,10,7,5,6,12,11,3,8,9,14],
  [2,4,8,15,7,10,13,6,4,1,3,12,11,7,14,0,12,2,5,9,10,13,0,3,1,11,15,5,6,8,9,14,14,11,5,6,4,1,3,10,2,12,15,0,13,2,8,5,11,8,0,15,7,14,9,4,12,7,10,9,1,13,6,3],
  [12,9,0,7,9,2,14,1,10,15,3,4,6,12,5,11,1,14,13,0,2,8,7,13,15,5,4,10,8,3,11,6,10,4,6,11,7,9,0,6,4,2,13,1,9,15,3,8,15,3,1,14,12,5,11,0,2,12,14,7,5,10,8,13],
  [4,1,3,10,15,12,5,0,2,11,9,6,8,7,6,9,11,4,12,15,0,3,10,5,14,13,7,8,13,14,1,2,13,6,14,9,4,1,2,14,11,13,5,0,1,10,8,3,0,11,3,5,9,4,15,2,7,8,12,15,10,7,6,12],
  [13,7,10,0,6,9,5,15,8,4,3,10,11,14,12,5,2,11,9,6,15,12,0,3,4,1,14,13,1,2,7,8,1,2,12,15,10,4,0,3,13,14,6,9,7,8,9,6,15,1,5,12,3,10,14,5,8,7,11,0,4,13,2,11]
];

function u64(x: bigint): bigint { return x & MASK64; }
function u32(x: bigint): bigint { return x & MASK32; }

/** 对应 kuwoutils.py 的 bittransform：按 arr 指定的源位重排到目标位。 */
function bitTransform(arr: number[], n: number, l: bigint): bigint {
  let out: bigint = 0n;
  for (let i: number = 0; i < n; i++) {
    const idx: number = arr[i];
    if (idx >= 0 && (l & (1n << BigInt(idx))) !== 0n) {
      out |= 1n << BigInt(i);
    }
  }
  return u64(out);
}

/** 对应 des64：16 轮 DES 变体。 */
function des64(longs: bigint[], l: bigint): bigint {
  const pR: number[] = new Array<number>(8).fill(0);
  const out0: bigint = bitTransform(ARRAY_IP2, 64, l);
  const pSource: bigint[] = [u32(out0), u32(out0 >> 32n)];
  for (let i: number = 0; i < 16; i++) {
    const r: bigint = bitTransform(ARRAY_E, 64, pSource[1]) ^ longs[i];
    for (let j: number = 0; j < 8; j++) {
      pR[j] = Number((r >> BigInt(j * 8)) & 0xFFn);
    }
    let sOut: bigint = 0n;
    // Python 为 reversed(range(8))，即 7..0 依次左移累加。
    for (let sbi: number = 7; sbi >= 0; sbi--) {
      sOut = (sOut << 4n) | BigInt(MATRIX_NSBOX[sbi][pR[sbi]] & 0xF);
    }
    const next: bigint = u32(pSource[0] ^ bitTransform(ARRAY_P, 32, sOut));
    pSource[0] = pSource[1];
    pSource[1] = next;
  }
  pSource.reverse();
  const packed: bigint = ((pSource[1] << 32n) & 0xFFFFFFFF00000000n) | (pSource[0] & 0xFFFFFFFFn);
  return u64(bitTransform(ARRAY_IP1, 64, packed));
}

/** 对应 subkeys：生成 16 个 64 位子密钥；mode=1 时逆序（解密）。 */
function subKeys(l: bigint, mode: number): bigint[] {
  let l2: bigint = bitTransform(ARRAY_PC1, 56, l);
  const states: bigint[] = [l2];
  for (let i: number = 0; i < 16; i++) {
    const r: number = ARRAY_LS[i];
    const mask: bigint = ARRAY_LS_MASK[r];
    const left: bigint = u64((l2 & mask) << BigInt(28 - r));
    const right: bigint = (l2 & u64(~mask)) >> BigInt(r);
    l2 = u64(left | right);
    states.push(l2);
  }
  const longs: bigint[] = [];
  for (let i: number = 1; i <= 16; i++) {
    longs.push(bitTransform(ARRAY_PC2, 64, states[i]));
  }
  return mode === 1 ? longs.reverse() : longs;
}

/** 对应 crypt：按 8 字节分块处理，末块不足 8 字节时低补 0。 */
function crypt(msg: Uint8Array, key: number[], mode: number): Uint8Array {
  let l: bigint = 0n;
  for (let i: number = 0; i < 8; i++) {
    l |= BigInt(key[i] & 0xFF) << BigInt(i * 8);
  }
  const longs: bigint[] = subKeys(u64(l), mode);
  const j: number = Math.floor(msg.length / 8);
  const blocks: bigint[] = [];
  for (let m: number = 0; m < j; m++) {
    let value: bigint = 0n;
    for (let n: number = 0; n < 8; n++) {
      value |= BigInt(msg[n + m * 8] & 0xFF) << BigInt(n * 8);
    }
    blocks.push(u64(value));
  }
  const remain: number = msg.length % 8;
  let last: bigint = 0n;
  for (let n: number = 0; n < remain; n++) {
    last |= BigInt(msg[j * 8 + n] & 0xFF) << BigInt(n * 8);
  }
  last = u64(last);
  // 加密(mode=0)时无论是否有余字节都要处理末块；解密(mode=1)仅当有余字节时处理。
  const tail: bigint | undefined = (remain !== 0 || mode === 0) ? des64(longs, last) : undefined;
  const out: Uint8Array = new Uint8Array((j + 1) * 8);
  for (let m: number = 0; m < j; m++) {
    const cipher: bigint = des64(longs, blocks[m]);
    for (let n: number = 0; n < 8; n++) {
      out[m * 8 + n] = Number((cipher >> BigInt(n * 8)) & 0xFFn);
    }
  }
  if (tail !== undefined) {
    for (let n: number = 0; n < 8; n++) {
      out[j * 8 + n] = Number((tail >> BigInt(n * 8)) & 0xFFn);
    }
  }
  return out;
}

function xorEncrypt(data: Uint8Array, key: number[]): Uint8Array {
  const out: Uint8Array = new Uint8Array(data.length);
  for (let i: number = 0; i < data.length; i++) {
    out[i] = data[i] ^ key[i % key.length];
  }
  return out;
}

function toBase64(data: Uint8Array): string {
  return buffer.from(data).toString('base64');
}

function fromBase64(text: string): Uint8Array {
  const buf: buffer.Buffer = buffer.from(text, 'base64');
  const out: Uint8Array = new Uint8Array(buf.length);
  for (let i: number = 0; i < buf.length; i++) {
    out[i] = buf[i];
  }
  return out;
}

export class KuwoCipher {
  /** 对应 encryptquery：DES 变体加密查询串后 base64。 */
  static encryptQuery(query: string): string {
    const encoder: util.TextEncoder = new util.TextEncoder();
    const bytes: Uint8Array = encoder.encode(query);
    return toBase64(crypt(bytes, SECRET_KEY_SONG, 0));
  }

  /** 对应 decrypt：DES 变体解密（本阶段搜索链路不需要，列表以备扩展）。 */
  static decrypt(data: Uint8Array): Uint8Array {
    return crypt(data, SECRET_KEY_SONG, 1);
  }

  /** 对应 buildlyricsparams：拼参数串 + 异或 + base64。 */
  static buildLyricsParams(musicId: string, isGetLyricx: boolean = true): string {
    const base: string = `user=12345,web,web,web&requester=localhost&req=1&rid=MUSIC_${musicId}`;
    const params: string = isGetLyricx ? `${base}&lrcx=1` : base;
    const encoder: util.TextEncoder = new util.TextEncoder();
    return toBase64(xorEncrypt(encoder.encode(params), SECRET_KEY_LYRIC));
  }

  /**
   * 对应 decodelyrics：响应以 'tp=content' 开头，\r\n\r\n 后是 zlib 压缩数据；
   * 解压后（lrcx=1）再 base64 解码 + 异或 + gb18030 文本 → 这里用 UTF-8 近似解码，
   * 并用 @kit.BasicServicesKit 的 zlib.uncompress 做 buffer 解压（需 DevEco 真机确认 destLen 策略）。
   */
  static async decodeLyrics(buf: Uint8Array, isGetLyricx: boolean = true): Promise<string> {
    if (buf.length < 10) {
      return '';
    }
    const head: string = new util.TextDecoder().decodeToString(buf.slice(0, 10));
    if (head !== 'tp=content') {
      return '';
    }
    const split: number = KuwoCipher.indexOfCrlfCrlf(buf);
    if (split < 0) {
      return '';
    }
    const compressed: Uint8Array = buf.slice(split);
    const decompressed: Uint8Array = await KuwoCipher.inflate(compressed);
    if (decompressed.length === 0) {
      return '';
    }
    const decoder: util.TextDecoder = new util.TextDecoder();
    if (!isGetLyricx) {
      return KuwoCipher.cleanLrc(decoder.decodeToString(decompressed));
    }
    const inner: string = decoder.decodeToString(decompressed);
    try {
      const decoded: Uint8Array = fromBase64(inner.trim());
      return KuwoCipher.cleanLrc(decoder.decodeToString(xorEncrypt(decoded, SECRET_KEY_LYRIC)));
    } catch (error) {
      return '';
    }
  }

  /** 对应 convertrawlrc 的简化版：逐行清洗 <t,ms> 逐字标记与空行，保留 [mm:ss.xxx] 时间戳。 */
  static cleanLrc(raw: string): string {
    const lines: string[] = raw.split(/\r\n|\r|\n/);
    const out: string[] = [];
    for (const line of lines) {
      const match: RegExpMatchArray | null = line.match(/^\[(\d{2}:\d{2}\.\d{3})\](.*)$/);
      if (match === null) {
        out.push(line);
        continue;
      }
      let payload: string = match[2];
      // 去掉所有 <数字,数字> 时间标记，保留文字。
      payload = payload.replace(/<-?\d+,-?\d+>/g, '');
      // 去掉 <0,0> 这类无时间戳的残留标记。
      payload = payload.replace(/<0,0>/g, '').trim();
      if (payload.length === 0) {
        continue;
      }
      out.push(`[${match[1]}]${payload}`);
    }
    return out.join('\n');
  }

  private static indexOfCrlfCrlf(buf: Uint8Array): number {
    for (let i: number = 0; i + 3 < buf.length; i++) {
      if (buf[i] === 13 && buf[i + 1] === 10 && buf[i + 2] === 13 && buf[i + 3] === 10) {
        return i + 4;
      }
    }
    return -1;
  }

  /** 用 @kit.BasicServicesKit 的 zlib 解压；dest 按压缩串 32 倍上限动态尝试。 */
  private static async inflate(compressed: Uint8Array): Promise<Uint8Array> {
    try {
      const source: ArrayBuffer = KuwoCipher.toArrayBuffer(compressed);
      let capacity: number = Math.max(4096, compressed.length * 32);
      for (let attempt: number = 0; attempt < 4; attempt++) {
        const dest: ArrayBuffer = new ArrayBuffer(capacity);
        try {
          const zip = zlib.createZipSync();
          const result = await zip.uncompress(dest, source, compressed.length);
          const used: number = result.destLen as number;
          if (used > 0 && used <= capacity) {
            return new Uint8Array(dest.slice(0, used));
          }
        } catch (error) {
          const e: BusinessError = error as BusinessError;
          hilog.warn(DOMAIN, TAG, 'inflate retry %{public}d: %{public}s', attempt, e.message);
        }
        capacity *= 4;
      }
      return new Uint8Array(0);
    } catch (error) {
      hilog.warn(DOMAIN, TAG, 'inflate failed, lyrics unavailable');
      return new Uint8Array(0);
    }
  }

  private static toArrayBuffer(bytes: Uint8Array): ArrayBuffer {
    const out: Uint8Array = new Uint8Array(bytes.length);
    out.set(bytes);
    return out.buffer;
  }
}
