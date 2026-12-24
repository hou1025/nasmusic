// 咪咕响应解密：逐字节复刻 app/src/main/python/musicdl/modules/sources/migu.py 的 _decryptresp。
// 规则：响应头 signature=1 或正文以 magic b'\xab\xcd\x01' 开头时，
//   seed = raw[3]，从 raw[4:] 起逐字节 plain[i] = (byte + seed - KEY[i % 32]) & 0xFF；
// 否则正文就是 UTF-8 JSON 原文。
// 纯 ArkTS 字节运算，不依赖任何第三方密码库；HarmonyOS NEXT 原生实现。
import util from '@ohos.util';

const MAGIC: number[] = [0xAB, 0xCD, 0x01];
const MIGU_KEY: number[] = [
  0x4A, 0x6B, 0x38, 0x71, 0x7A, 0x75, 0x65, 0x50,
  0x69, 0x4A, 0x31, 0x71, 0x45, 0x33, 0x6D, 0x44,
  0x59, 0x68, 0x4C, 0x51, 0x33, 0x54, 0x37, 0x33,
  0x44, 0x74, 0x44, 0x6F, 0x41, 0x68, 0x4C, 0x50
]; // "Jk8qzuePiJ1qE3mDYhLQ3T73DtDoAhLP" 的 ASCII（32 字节）

export class MiguCipher {
  /** 是否需要走解密分支。signatureHeader 为响应头 signature（可能是 '1'）。 */
  static needsDecrypt(raw: Uint8Array, signatureHeader: string = ''): boolean {
    if (signatureHeader === '1') {
      return true;
    }
    if (raw.length < MAGIC.length) {
      return false;
    }
    for (let i: number = 0; i < MAGIC.length; i++) {
      if (raw[i] !== MAGIC[i]) {
        return false;
      }
    }
    return true;
  }

  /** 返回解密后的 UTF-8 文本（未解密时等价于原文）。 */
  static decryptToText(raw: Uint8Array, signatureHeader: string = ''): string {
    const plain: Uint8Array = MiguCipher.decrypt(raw, signatureHeader);
    const decoder: util.TextDecoder = new util.TextDecoder();
    return decoder.decodeToString(plain);
  }

  /** 返回解密后的字节；未加密时原样返回。 */
  static decrypt(raw: Uint8Array, signatureHeader: string = ''): Uint8Array {
    if (!MiguCipher.needsDecrypt(raw, signatureHeader)) {
      return raw;
    }
    if (raw.length <= 4) {
      throw new Error('咪咕加密响应数据不完整');
    }
    const seed: number = raw[3];
    const out: Uint8Array = new Uint8Array(raw.length - 4);
    for (let i: number = 0; i < out.length; i++) {
      // Python 的 (byte + seed - key[i % 32]) & 0xFF：结果恒在 0..255。
      out[i] = (raw[4 + i] + seed - MIGU_KEY[i % MIGU_KEY.length]) & 0xFF;
    }
    return out;
  }

  /** 把响应字节（加密或明文）解析为 JSON 对象。 */
  static parseJson(raw: Uint8Array, signatureHeader: string = ''): Object {
    const text: string = MiguCipher.decryptToText(raw, signatureHeader);
    try {
      return JSON.parse(text) as Object;
    } catch (error) {
      throw new Error(`咪咕响应不是合法 JSON：${text.substring(0, 80)}`);
    }
  }
}
