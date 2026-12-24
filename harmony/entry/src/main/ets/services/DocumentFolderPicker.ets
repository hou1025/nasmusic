// 职责：DC-01 / SRC-03 的鸿蒙等效实现（BUG-20261221-113）——
// `DocumentViewPicker.select` 选目录 + `fileShare.persistPermission` 持久化授权 +
// 递归读授权目录音频并纳入曲库，等效安卓 SAF 目录树授权。
// 差异表依据：03-双端差异对照表.md:29（SRC-03）、:217（§5.6）、:239（Q-04）。
// 口径：
//   1) 授权只在用户显式点击"选择本地目录"时拉起系统 picker，不绕过系统弹窗；
//   2) 授权 uri 落 preferences 并 flush() 完成才返回，重启后可 checkPersistentPermission 复用；
//   3) 递归深度/文件数有上限，超限走 E-SCAN-002 中文文案，不静默截断；
//   4) 扫描结果按稳定 id upsert 入库（收藏保真沿用 NasScanner 口径），不删已有曲目。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查；picker.DocumentSelectMode.FOLDER、
// fileShare.OperationMode.READ_MODE / checkPersistentPermission 签名与 URI 递归读需真机核对）。

import { common } from '@kit.AbilityKit';
import { picker, fileShare, fileIo } from '@kit.CoreFileKit';
import { preferences } from '@kit.ArkData';
import { BusinessError } from '@kit.BasicServicesKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { Song, emptySong, SourceType } from '../model/Song';
import { isAudioEntry, audioExt } from './net/WebDavClient';
import { stableSongId, titleFromName, artistFromName } from '../repository/NasScanner';
import { rdbDatabase } from './store/RdbDatabase';
import { libraryStore } from '../state/LibraryStore';
import { messageFor, ErrorCodes } from './ErrorMapper';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'DocumentFolderPicker';
const STORE_NAME: string = 'nasmusic_folder_grants';
const GRANTS_KEY: string = 'granted_folder_uris';
const MAX_DEPTH: number = 8;
const MAX_FILES: number = 5000;
const PREFIX: string = 'nasmusic_folders_v1:';

/** 授权导入结果（页面展示与 Hypium 断言用）。 */
export interface FolderImportResult {
  folderUri: string;
  songs: Song[];
  message: string;
  limited: boolean;
}

/** 长度前缀 uri 序列化（与 SavedPlayback.encodeIds 同口径，避免分隔符冲突）。 */
export function encodeFolderUris(uris: string[]): string {
  let out: string = PREFIX;
  for (const uri of uris) {
    out += `${uri.length}:${uri}`;
  }
  return out;
}

/** 反序列化；非法格式返回空数组（不抛错、不清空已有授权）。 */
export function decodeFolderUris(raw: string): string[] {
  const out: string[] = [];
  if (!raw.startsWith(PREFIX)) {
    return out;
  }
  let pos: number = PREFIX.length;
  while (pos < raw.length) {
    const colon: number = raw.indexOf(':', pos);
    if (colon < 0) {
      break;
    }
    const len: number = Number.parseInt(raw.substring(pos, colon), 10);
    if (!Number.isFinite(len) || len <= 0) {
      break;
    }
    const start: number = colon + 1;
    const end: number = start + len;
    if (end > raw.length) {
      break;
    }
    out.push(raw.substring(start, end));
    pos = end;
  }
  return out;
}

/** 从授权 uri 构造 Song（不读内嵌标签，与 NasScanner.baseSong 口径一致）。 */
export function songFromGrantedUri(uri: string): Song {
  const name: string = uri.substring(uri.lastIndexOf('/') + 1);
  const song: Song = emptySong();
  song.id = stableSongId(undefined, uri);
  song.title = titleFromName(name);
  song.artist = artistFromName(name);
  song.uri = uri;
  song.sourceId = '';
  song.sourceType = SourceType.LOCAL;
  song.mimeType = `audio/${audioExt(uri)}`;
  song.addedAt = Date.now();
  return song;
}

export class DocumentFolderPicker {
  private context: common.Context | undefined = undefined;
  private store: preferences.Preferences | undefined = undefined;
  private limitHit: boolean = false;

  attachContext(context: common.Context): void {
    this.context = context;
  }

  private async getStore(): Promise<preferences.Preferences> {
    if (this.store !== undefined) {
      return this.store;
    }
    if (this.context === undefined) {
      throw new Error(messageFor(ErrorCodes.PERM_READ_MEDIA));
    }
    this.store = await preferences.getPreferences(this.context, STORE_NAME);
    return this.store;
  }

  /** 已持久化的授权目录 uri 列表（重启后仍有效）。 */
  async grantedUris(): Promise<string[]> {
    try {
      const store: preferences.Preferences = await this.getStore();
      const raw: string = await store.get(GRANTS_KEY, '') as string;
      return decodeFolderUris(raw);
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.warn(DOMAIN, TAG, 'grantedUris failed: %{public}s', e.message);
      return [];
    }
  }

  /** 检查授权是否仍有效（等效 SAF persistedUriPermission 重验）。 */
  async isPersisted(uri: string): Promise<boolean> {
    try {
      const policy: fileShare.PolicyInfo = {
        uri: uri,
        operationMode: fileShare.OperationMode.READ_MODE
      };
      const checked: boolean[] = await fileShare.checkPersistentPermission([policy]);
      return checked.length > 0 && checked[0];
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.warn(DOMAIN, TAG, 'checkPersistentPermission failed: %{public}s', e.message);
      return false;
    }
  }

  /**
   * 拉起系统目录 picker → 持久化授权 → 写入 preferences 并 flush → 递归读音频入库。
   * 每一步失败都返回中文文案，不静默失败（PRD 6.2 失败态）。
   */
  async grantAndScan(): Promise<FolderImportResult> {
    const empty: FolderImportResult = { folderUri: '', songs: [], message: '', limited: false };
    if (this.context === undefined) {
      empty.message = messageFor(ErrorCodes.PERM_READ_MEDIA);
      return empty;
    }
    try {
      const viewPicker: picker.DocumentViewPicker = new picker.DocumentViewPicker(this.context);
      const options: picker.DocumentSelectOptions = new picker.DocumentSelectOptions();
      options.maxSelectNumber = 1;
      // FOLDER 模式：选目录而非单文件，等效 SAF ACTION_OPEN_DOCUMENT_TREE。
      options.selectMode = picker.DocumentSelectMode.FOLDER;
      const uris: string[] = await viewPicker.select(options);
      if (uris.length === 0 || uris[0].length === 0) {
        empty.message = messageFor(ErrorCodes.SCAN_CANCELED);
        return empty;
      }
      const folderUri: string = uris[0];
      const policy: fileShare.PolicyInfo = {
        uri: folderUri,
        operationMode: fileShare.OperationMode.READ_MODE
      };
      await fileShare.persistPermission([policy]);
      await this.saveGrant(folderUri);
      return await this.scanGrantedFolder(folderUri);
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.error(DOMAIN, TAG, 'grantAndScan failed: %{public}s', e.message);
      empty.message = e.message.length > 0 ? e.message : messageFor(ErrorCodes.PERM_READ_MEDIA);
      return empty;
    }
  }

  /** 授权写入必须 await flush() 完成才返回（对齐 CC-01 第二节 / 安卓 BUG-01 教训）。 */
  private async saveGrant(uri: string): Promise<void> {
    const store: preferences.Preferences = await this.getStore();
    const uris: string[] = await this.grantedUris();
    if (uris.indexOf(uri) < 0) {
      uris.push(uri);
    }
    await store.put(GRANTS_KEY, encodeFolderUris(uris));
    await store.flush();
  }

  /** 撤销授权（音源移除时可选），同步 revokePermission + preferences 落盘。 */
  async revokeGrant(uri: string): Promise<void> {
    try {
      const policy: fileShare.PolicyInfo = {
        uri: uri,
        operationMode: fileShare.OperationMode.READ_MODE
      };
      await fileShare.revokePermission([policy]);
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.warn(DOMAIN, TAG, 'revokePermission failed: %{public}s', e.message);
    }
    const store: preferences.Preferences = await this.getStore();
    const uris: string[] = (await this.grantedUris())
      .filter((item: string): boolean => item !== uri);
    await store.put(GRANTS_KEY, encodeFolderUris(uris));
    await store.flush();
  }

  /** 递归读授权目录下的音频文件（带深度与数量上限），返回 Song[]。 */
  async scanGrantedFolder(folderUri: string): Promise<FolderImportResult> {
    this.limitHit = false;
    const songs: Song[] = [];
    try {
      this.walk(folderUri, 0, songs);
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.error(DOMAIN, TAG, 'walk folder failed: %{public}s', e.message);
      return {
        folderUri: folderUri,
        songs: [],
        message: messageFor(ErrorCodes.SCAN_PARTIAL),
        limited: false
      };
    }
    if (songs.length > 0) {
      // 按稳定 id upsert，不删已有曲目，收藏/歌单引用不断裂。
      await rdbDatabase.putSongs(songs);
      libraryStore.songs = await rdbDatabase.allSongs();
    }
    return {
      folderUri: folderUri,
      songs: songs,
      message: this.limitHit ? messageFor(ErrorCodes.SCAN_LIMIT)
        : (songs.length > 0 ? `已授权并读入 ${songs.length} 首本地音频` : messageFor(ErrorCodes.SCAN_EMPTY)),
      limited: this.limitHit
    };
  }

  /** 重启后复用已持久化授权，重新递归读一遍（DC-01「重启后授权仍有效」）。 */
  async rescanPersisted(): Promise<FolderImportResult[]> {
    const results: FolderImportResult[] = [];
    for (const uri of await this.grantedUris()) {
      if (await this.isPersisted(uri)) {
        results.push(await this.scanGrantedFolder(uri));
      } else {
        results.push({ folderUri: uri, songs: [],
          message: messageFor(ErrorCodes.PERM_READ_MEDIA), limited: false });
      }
    }
    return results;
  }

  private walk(dirUri: string, depth: number, out: Song[]): void {
    if (depth > MAX_DEPTH || out.length >= MAX_FILES) {
      this.limitHit = true;
      return;
    }
    const names: string[] = fileIo.listFileSync(dirUri);
    for (const name of names) {
      if (out.length >= MAX_FILES) {
        this.limitHit = true;
        return;
      }
      const child: string = `${dirUri}/${name}`;
      let stat: fileIo.Stat;
      try {
        stat = fileIo.statSync(child);
      } catch (error) {
        // 单文件失败不整源失败（PRD 6.3 扫描失败：保留上次曲库）。
        this.limitHit = true;
        continue;
      }
      if (stat.isDirectory()) {
        this.walk(child, depth + 1, out);
      } else if (stat.size > 0 && isAudioEntry(child)) {
        const song: Song = songFromGrantedUri(child);
        song.sizeBytes = stat.size;
        song.lastModified = stat.mtime;
        out.push(song);
      }
    }
  }
}

/** 应用级单例。 */
export const documentFolderPicker: DocumentFolderPicker = new DocumentFolderPicker();

/*
 * 自测示例（静态推演 / 真机 RT-12 复核）：
 * 1) encodeFolderUris(['file://docs/a','file://docs/b']) → 'nasmusic_folders_v1:13:file://docs/a13:file://docs/b'
 *    （长度按实际字符串计），decodeFolderUris 往返一致；非法前缀 → []。
 * 2) songFromGrantedUri('file://docs/x/周杰伦 - 晴天.mp3') →
 *    id='s:local:file://docs/x/周杰伦 - 晴天.mp3'、title='晴天'、artist='周杰伦'、
 *    sourceType=LOCAL、mimeType='audio/mp3'。
 * 3) DC-01 主链路：grantAndScan() → DocumentViewPicker.select(FOLDER) →
 *    persistPermission → saveGrant(await flush) → scanGrantedFolder → putSongs → libraryStore 刷新。
 *    重启后 rescanPersisted() → checkPersistentPermission 命中 → 再次递归读音频。
 * 4) 超过 MAX_DEPTH(8) / MAX_FILES(5000) → limited=true + E-SCAN-002 中文文案，不静默截断；
 *    单文件 statSync 失败 → 跳过该项、保留上次曲库，走 E-SCAN-001 提示，不整源替换。
 */
