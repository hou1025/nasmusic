// 曲库服务：本地音频扫描 + 音源配置持久化 + 凭据加解密。
// P0-1 修复：凭据密钥已迁移到 HarmonyOS HUKS 持久化密钥别名（TEE 保护、跨重启稳定），见 HuksCredentialCipher。
// 真机适配提示：mediaLibrary / HUKS 会话接口在部分机型与 SDK 小版本上有差异，需 DevEco 编译与真机验证。
import { common } from '@kit.AbilityKit';
import { preferences } from '@kit.ArkData';
import { cryptoFramework } from '@kit.CryptoArchitectureKit';
import { huks } from '@kit.UniversalKeystoreKit';
import { BusinessError } from '@kit.BasicServicesKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { mediaLibrary } from '@ohos.multimedia.mediaLibrary';
import util from '@ohos.util';
import buffer from '@ohos.buffer';
import { Song, SourceType, emptySong } from '../model/Song';
import { NasSource, cloneNasSource } from '../model/NasSource';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'MusicLibrary';
const SOURCES_KEY: string = 'nas_sources_v1';

/** 凭据加解密的封装接口，调用方（MusicLibrary）无需改动。 */
export interface CredentialCipher {
  encrypt(plain: string): Promise<string>;
  decrypt(payload: string): Promise<string>;
}

/**
 * 基于 HarmonyOS HUKS 持久化密钥的凭据加解密（替代原每次启动随机生成密钥的实现）。
 * - 密钥别名固定，密钥由 TEE 保护并持久化，跨应用重启仍可解开同一份密文；
 * - 算法 AES-256/CBC/PKCS7，密文格式保持 "base64(iv):base64(ciphertext)"，与原格式一致；
 * - 仅当别名不存在时生成一次密钥，之后复用；
 * - 全部使用 HarmonyOS NEXT 原生能力：@kit.UniversalKeystoreKit(HUKS) + cryptoFramework 安全随机源。
 * 需 DevEco 编译确认 / 真机确认：HUKS 会话行为与密钥持久化。
 */
const CREDENTIAL_KEY_ALIAS: string = 'nasmusic_credential_key_v1';

export class HuksCredentialCipher implements CredentialCipher {
  private keyReady: boolean = false;

  /** 生成持久密钥的会话参数：用途同时包含加密与解密。 */
  private genKeyOptions(): huks.HuksOptions {
    const props: huks.HuksParam[] = [
      { tag: huks.HuksTag.HUKS_TAG_ALGORITHM, value: huks.HuksKeyAlg.HUKS_ALG_AES },
      { tag: huks.HuksTag.HUKS_TAG_KEY_SIZE, value: huks.HuksKeySize.HUKS_AES_KEY_SIZE_256 },
      {
        tag: huks.HuksTag.HUKS_TAG_PURPOSE,
        value: huks.HuksKeyPurpose.HUKS_KEY_PURPOSE_ENCRYPT | huks.HuksKeyPurpose.HUKS_KEY_PURPOSE_DECRYPT
      },
      { tag: huks.HuksTag.HUKS_TAG_BLOCK_MODE, value: huks.HuksCipherMode.HUKS_MODE_CBC },
      { tag: huks.HuksTag.HUKS_TAG_PADDING, value: huks.HuksKeyPadding.HUKS_PADDING_PKCS7 }
      // 不设置 HUKS_TAG_KEY_STORAGE_FLAG：generateKeyItem 生成的密钥默认由 HUKS service
      // 持久化托管（密钥不出 TEE、重启后仍在），这正是跨重启可解的根本保证；
      // HUKS_STORAGE_PERSISTENT 自 API 10 起已废弃，不应在新代码中使用。
    ];
    return { properties: props };
  }

  /** 仅首次生成；密钥以别名持久化，重启后仍在。 */
  private async ensureKey(): Promise<void> {
    if (this.keyReady) {
      return;
    }
    const exists: boolean = await huks.isKeyItemExist(CREDENTIAL_KEY_ALIAS, { properties: [] });
    if (!exists) {
      await huks.generateKeyItem(CREDENTIAL_KEY_ALIAS, this.genKeyOptions());
    }
    this.keyReady = true;
  }

  /** 单次加解密会话参数：带指定用途与 IV。 */
  private cryptOptions(purpose: huks.HuksKeyPurpose, iv: Uint8Array): huks.HuksOptions {
    const props: huks.HuksParam[] = [
      { tag: huks.HuksTag.HUKS_TAG_ALGORITHM, value: huks.HuksKeyAlg.HUKS_ALG_AES },
      { tag: huks.HuksTag.HUKS_TAG_KEY_SIZE, value: huks.HuksKeySize.HUKS_AES_KEY_SIZE_256 },
      { tag: huks.HuksTag.HUKS_TAG_PURPOSE, value: purpose },
      { tag: huks.HuksTag.HUKS_TAG_BLOCK_MODE, value: huks.HuksCipherMode.HUKS_MODE_CBC },
      { tag: huks.HuksTag.HUKS_TAG_PADDING, value: huks.HuksKeyPadding.HUKS_PADDING_PKCS7 },
      { tag: huks.HuksTag.HUKS_TAG_IV, value: iv }
    ];
    return { properties: props };
  }

  async encrypt(plain: string): Promise<string> {
    await this.ensureKey();
    // CBC 分组长度 16 字节，IV 取 16 字节；generateRandomSync 返回 DataBlob，需取 .data。
    const iv: Uint8Array = cryptoFramework.createRandom().generateRandomSync(16).data;
    const options: huks.HuksOptions = this.cryptOptions(huks.HuksKeyPurpose.HUKS_KEY_PURPOSE_ENCRYPT, iv);
    const session: huks.HuksSessionHandle = await huks.initSession(CREDENTIAL_KEY_ALIAS, options);
    try {
      // initSession 与 finishSession 必须使用同一套 properties（含 IV），否则报参数无效。
      const result: huks.HuksReturnResult = await huks.finishSession(session.handle, {
        properties: options.properties, inData: toDataBlob(plain).data
      });
      return `${toBase64(iv)}:${toBase64(result.outData ?? new Uint8Array(0))}`;
    } catch (error) {
      throw new Error('凭据加密失败，请重试');
    }
  }

  async decrypt(payload: string): Promise<string> {
    const parts: string[] = payload.split(':');
    if (parts.length !== 2) {
      throw new Error('凭据格式无效，请重新输入密码');
    }
    await this.ensureKey();
    const iv: Uint8Array = fromBase64(parts[0]);
    const options: huks.HuksOptions = this.cryptOptions(huks.HuksKeyPurpose.HUKS_KEY_PURPOSE_DECRYPT, iv);
    const session: huks.HuksSessionHandle = await huks.initSession(CREDENTIAL_KEY_ALIAS, options);
    try {
      const result: huks.HuksReturnResult = await huks.finishSession(session.handle, {
        properties: options.properties, inData: fromBase64(parts[1])
      });
      return fromUtf8(result.outData ?? new Uint8Array(0));
    } catch (error) {
      // 旧随机密钥生成的密文 / 跨设备恢复的密文无法解开，给出可操作提示，绝不静默变空密码。
      throw new Error('凭据解密失败（密钥已变更或密文损坏），请删除该音源后重新录入密码');
    }
  }
}

function toDataBlob(text: string): cryptoFramework.DataBlob {
  const encoder: util.TextEncoder = new util.TextEncoder();
  return { data: encoder.encode(text) };
}

function fromUtf8(data: Uint8Array): string {
  const decoder: util.TextDecoder = new util.TextDecoder();
  return decoder.decodeToString(data);
}

function toBase64(data: Uint8Array): string {
  return buffer.from(data).toString('base64');
}

function fromBase64(text: string): Uint8Array {
  const buf: buffer.Buffer = buffer.from(text, 'base64');
  const bytes: Uint8Array = new Uint8Array(buf.length);
  for (let i: number = 0; i < buf.length; i++) {
    bytes[i] = buf[i];
  }
  return bytes;
}

export class MusicLibrary {
  private context: common.Context | undefined = undefined;
  private store: preferences.Preferences | undefined = undefined;
  private cipher: CredentialCipher = new HuksCredentialCipher();

  attachContext(context: common.Context): void {
    this.context = context;
  }

  private requireContext(): common.Context {
    if (this.context === undefined) {
      throw new Error('MusicLibrary 尚未绑定 Context');
    }
    return this.context;
  }

  private async getStore(): Promise<preferences.Preferences> {
    if (this.store !== undefined) {
      return this.store;
    }
    this.store = await preferences.getPreferences(this.requireContext(), 'nasmusic_library');
    return this.store;
  }

  /** 使用 mediaLibrary 查询本机音频；失败时返回空数组并写日志，不向 UI 抛异常。 */
  async scanLocalSongs(): Promise<Song[]> {
    const songs: Song[] = [];
    try {
      const lib: mediaLibrary.MediaLibrary = await mediaLibrary.getMediaLibrary(this.requireContext());
      const options: mediaLibrary.MediaFetchOptions = {
        selections: 'media_type = ?',
        selectionArgs: [mediaLibrary.MediaType.AUDIO.toString()],
        order: 'date_added DESC'
      };
      const result: mediaLibrary.FetchResult<mediaLibrary.FileAsset> = await lib.getFileAssets(options);
      const count: number = result.getCount();
      for (let i: number = 0; i < count; i++) {
        const asset: mediaLibrary.FileAsset = result.getObjectByPosition(i);
        songs.push(this.assetToSong(asset));
      }
      result.close();
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.error(DOMAIN, TAG, 'scanLocalSongs failed: %{public}d %{public}s', e.code, e.message);
    }
    return songs;
  }

  private assetToSong(asset: mediaLibrary.FileAsset): Song {
    const song: Song = emptySong();
    song.id = asset.id.toString();
    song.title = asset.title.length > 0 ? asset.title : asset.displayName;
    song.uri = asset.uri;
    song.sourceType = SourceType.LOCAL;
    song.artist = asset.artist;
    song.album = asset.album;
    // mediaLibrary.duration 单位为秒，统一模型使用毫秒。
    song.durationMs = asset.duration * 1000;
    song.sizeBytes = asset.size;
    song.lastModified = asset.dateModified * 1000;
    song.mimeType = asset.mimeType;
    song.folder = '';
    // 音质字段：mediaLibrary.FileAsset 不直接提供 sampleRate/bitrate/channels，保持默认 0。
    return song;
  }

  /** 读取全部音源配置。无配置时返回空数组，不预置虚假数据。 */
  async listSources(): Promise<NasSource[]> {
    try {
      const store: preferences.Preferences = await this.getStore();
      const text: string = await store.get(SOURCES_KEY, '[]') as string;
      return JSON.parse(text) as NasSource[];
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.error(DOMAIN, TAG, 'listSources failed: %{public}s', e.message);
      return [];
    }
  }

  /** 新增或更新音源；未带 id 时自动生成。密码需先经 encryptPassword 处理。 */
  async saveSource(source: NasSource): Promise<void> {
    const target: NasSource = cloneNasSource(source);
    if (target.id.length === 0) {
      target.id = util.generateRandomUUID();
    }
    const sources: NasSource[] = await this.listSources();
    const index: number = sources.findIndex((item: NasSource) => item.id === target.id);
    if (index >= 0) {
      sources[index] = target;
    } else {
      sources.push(target);
    }
    await this.persistSources(sources);
  }

  async deleteSource(id: string): Promise<void> {
    const sources: NasSource[] = await this.listSources();
    const kept: NasSource[] = sources.filter((item: NasSource) => item.id !== id);
    await this.persistSources(kept);
  }

  private async persistSources(sources: NasSource[]): Promise<void> {
    const store: preferences.Preferences = await this.getStore();
    await store.put(SOURCES_KEY, JSON.stringify(sources));
    await store.flush();
  }

  encryptPassword(plain: string): Promise<string> {
    return this.cipher.encrypt(plain);
  }

  decryptPassword(payload: string): Promise<string> {
    return this.cipher.decrypt(payload);
  }
}

/** 全局单例，由 EntryAbility.onCreate 注入 Context。 */
export const musicLibrary: MusicLibrary = new MusicLibrary();
