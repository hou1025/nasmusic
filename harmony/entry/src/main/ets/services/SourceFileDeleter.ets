// 职责：DC-12 / SEC-03 的鸿蒙等效实现（BUG-20261221-114）——
// 删除源文件能力（fileIo 沙箱 unlink / photoAccessHelper 媒体库删除）+ 删除二次确认 +
// 权限被拒「去设置」引导，对齐 DUP-08「仅移出曲库 / 删源」两种选择。
// 差异表依据：03-双端差异对照表.md:203（SEC-03）、:228（§5.7）、:239（Q-04）、:204（SEC-04）。
// 口径：
//   1) DeleteScope.LIBRARY_ONLY 只 DELETE FROM songs，绝不碰源文件（DUP-08 / DL-08 契约）；
//   2) DeleteScope.DELETE_SOURCE 在移库成功后才删源，删源失败/被拒不静默，回中文文案 + 去设置引导；
//   3) 删除前必须二次确认（promptAction.showDialog），不自动删除；
//   4) 权限最小化：WRITE_IMAGEVIDEO 在 module.json5 user_grant 声明，运行时检查后才申请，
//      被拒不反复弹系统框，改由 openAppSettings() 引导，返回后 onPageShow 重检。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查；photoAccessHelper 删除 API 与
// WRITE_IMAGEVIDEO 授权行为需真机 RT-15 核对）。

import { common, abilityAccessCtrl, bundleManager } from '@kit.AbilityKit';
import { fileIo } from '@kit.CoreFileKit';
import { photoAccessHelper } from '@kit.MediaLibraryKit';
import { dataSharePredicates } from '@kit.ArkData';
import promptAction from '@ohos.promptAction';
import { BusinessError } from '@kit.BasicServicesKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { Song, SourceType, isNas } from '../model/Song';
import { dedupeRepository } from '../repository/DedupeRepository';
import { messageFor, ErrorCodes } from './ErrorMapper';
import { openAppSettings } from './AppSettingsNavigator';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'SourceFileDeleter';

const PERM_WRITE_MEDIA: string = 'ohos.permission.WRITE_IMAGEVIDEO';

/** DUP-08 两种选择：仅移出曲库 / 同时删除源文件。 */
export enum DeleteScope {
  LIBRARY_ONLY = 0,
  DELETE_SOURCE = 1
}

export interface DeleteOutcome {
  requested: number;
  libraryRemoved: number;
  sourceDeleted: number;
  denied: boolean;
  message: string;
}

export function emptyDeleteOutcome(): DeleteOutcome {
  return { requested: 0, libraryRemoved: 0, sourceDeleted: 0, denied: false, message: '' };
}

/** 只有本地曲目（含下载到沙箱的曲目）才有"删源"语义；NAS/在线曲目只移库。 */
export function canDeleteSource(song: Song): boolean {
  return song.sourceType === SourceType.LOCAL && !isNas(song) && song.uri.length > 0;
}

/** 媒体库/SAF 授权 uri：删源需要 WRITE_IMAGEVIDEO 授权模型（等效 MediaStore 删除授权）。 */
export function needsMediaDeletePermission(uri: string): boolean {
  return uri.startsWith('file://media') || uri.startsWith('file://docs');
}

export class SourceFileDeleter {
  private context: common.Context | undefined = undefined;

  attachContext(context: common.Context): void {
    this.context = context;
  }

  /** 检查删除授权状态；异常按未授权处理，走引导不绕过系统弹窗。 */
  hasMediaDeletePermission(): boolean {
    try {
      const info: bundleManager.BundleInfo = bundleManager.getBundleInfoForSelfSync(
        bundleManager.BundleFlag.GET_BUNDLE_INFO_DEFAULT
      );
      const status: abilityAccessCtrl.GrantStatus = abilityAccessCtrl.createAtManager()
        .checkAccessTokenSync(info.appInfo.accessTokenId, PERM_WRITE_MEDIA);
      return status === abilityAccessCtrl.GrantStatus.PERMISSION_GRANTED;
    } catch (error) {
      hilog.warn(DOMAIN, TAG, 'check delete permission failed');
      return false;
    }
  }

  /** 运行时申请删除权限（仅用户确认"删源"后触发一次，不反复弹框）。 */
  async requestMediaDeletePermission(): Promise<boolean> {
    if (this.context === undefined) {
      return false;
    }
    if (this.hasMediaDeletePermission()) {
      return true;
    }
    try {
      const manager: abilityAccessCtrl.AtManager = abilityAccessCtrl.createAtManager();
      const result: abilityAccessCtrl.PermissionRequestResult =
        await manager.requestPermissionsFromUser(this.context, [PERM_WRITE_MEDIA]);
      return result.authResults.length > 0 && result.authResults[0] === 0;
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.error(DOMAIN, TAG, 'requestMediaDeletePermission failed: %{public}s', e.message);
      return false;
    }
  }

  /** 被拒后由页面显式调用，拉起系统设置详情页（不自动弹权限框）。 */
  openSettings(context: common.Context): void {
    openAppSettings(context);
  }

  /**
   * 二次确认（PRD 6.2 返回键态与 SEC-03「删除需二次确认」共用）：
   * 返回 true 才允许继续删除；取消/异常一律 false。
   */
  async confirm(count: number, scope: DeleteScope): Promise<boolean> {
    try {
      const title: string = scope === DeleteScope.DELETE_SOURCE ? '确认删除源文件' : '确认移出曲库';
      const text: string = scope === DeleteScope.DELETE_SOURCE
        ? `将从曲库移除 ${count} 首并删除本地文件，此操作不可恢复。`
        : `将从曲库移除 ${count} 首，源文件保留。`;
      const result: promptAction.ShowDialogSuccessResponse = await promptAction.showDialog({
        title: title,
        message: text,
        buttons: [
          { text: '取消', color: '#FF666666' },
          { text: '确定', color: '#FFFF4D4F' }
        ]
      });
      return result.index === 1;
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.error(DOMAIN, TAG, 'confirm dialog failed: %{public}s', e.message);
      return false;
    }
  }

  /**
   * 主入口：先移库（幂等），再按 scope 删源；删源被拒时保留移除结果并给中文引导。
   */
  async deleteSongs(songs: Song[], scope: DeleteScope): Promise<DeleteOutcome> {
    const outcome: DeleteOutcome = emptyDeleteOutcome();
    outcome.requested = songs.length;
    if (songs.length === 0) {
      return outcome;
    }
    const ids: string[] = songs.map((song: Song): string => song.id);
    outcome.libraryRemoved = await dedupeRepository.removeFromLibrary(ids);
    if (scope === DeleteScope.LIBRARY_ONLY) {
      outcome.message = `已从曲库移除 ${outcome.libraryRemoved} 首（源文件保留）`;
      return outcome;
    }
    const targets: Song[] = songs.filter((song: Song): boolean => canDeleteSource(song));
    if (targets.length === 0) {
      outcome.message = '网络音源无本地源文件，已仅移出曲库';
      return outcome;
    }
    if (!(await this.ensureDeletePermission(targets))) {
      outcome.denied = true;
      outcome.message = `${messageFor(ErrorCodes.PERM_DELETE)}（可点击"去设置"开启后重试）`;
      return outcome;
    }
    for (const song of targets) {
      const ok: boolean = await this.deleteOne(song);
      if (ok) {
        outcome.sourceDeleted++;
      } else {
        outcome.denied = true;
      }
    }
    outcome.message = outcome.denied
      ? `${messageFor(ErrorCodes.PERM_DELETE)}（已删除 ${outcome.sourceDeleted} 个文件，可"去设置"后重试）`
      : `已移出曲库 ${outcome.libraryRemoved} 首并删除 ${outcome.sourceDeleted} 个源文件`;
    return outcome;
  }

  /** 仅当存在需要媒体库授权的 uri 时才检查/申请权限；沙箱内文件无需额外授权。 */
  private async ensureDeletePermission(targets: Song[]): Promise<boolean> {
    const needsGrant: boolean = targets.some(
      (song: Song): boolean => needsMediaDeletePermission(song.uri)
    );
    if (!needsGrant) {
      return true;
    }
    return await this.requestMediaDeletePermission();
  }

  /** 单个源文件删除：沙箱 fs.unlink / 媒体库 deleteAssets；失败只记日志并返回 false。 */
  private async deleteOne(song: Song): Promise<boolean> {
    try {
      if (needsMediaDeletePermission(song.uri)) {
        return await this.deleteMediaAsset(song.uri);
      }
      fileIo.unlinkSync(song.uri);
      hilog.info(DOMAIN, TAG, 'sandbox source file deleted: %{public}s', song.title);
      return true;
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.error(DOMAIN, TAG, 'deleteOne failed: %{public}s', e.message);
      return false;
    }
  }

  /** 媒体库资产删除（等效 MediaStore delete 授权模型）。 */
  private async deleteMediaAsset(uri: string): Promise<boolean> {
    if (this.context === undefined) {
      return false;
    }
    try {
      const helper: photoAccessHelper.PhotoAccessHelper =
        photoAccessHelper.getPhotoAccessHelper(this.context);
      const predicates: dataSharePredicates.DataSharePredicates =
        new dataSharePredicates.DataSharePredicates();
      predicates.equalTo('uri', uri);
      const fetchResult: photoAccessHelper.FetchResult<photoAccessHelper.PhotoAsset> =
        await helper.getAssets({ fetchColumns: [], predicates: predicates });
      const assets: photoAccessHelper.PhotoAsset[] = await fetchResult.getAllObjects();
      if (assets.length === 0) {
        fetchResult.close();
        return false;
      }
      await photoAccessHelper.MediaAssetChangeRequest.deleteAssets(this.context, assets);
      fetchResult.close();
      hilog.info(DOMAIN, TAG, 'media asset deleted: %{public}s', uri);
      return true;
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.error(DOMAIN, TAG, 'deleteMediaAsset failed: %{public}s', e.message);
      return false;
    }
  }
}

/** 应用级单例。 */
export const sourceFileDeleter: SourceFileDeleter = new SourceFileDeleter();

/*
 * 自测示例（静态推演 / 真机 RT-15 复核）：
 * 1) canDeleteSource(LOCAL 沙箱曲) → true；canDeleteSource(SMB/FNOS/ONLINE 曲) → false
 *    （网络音源无本地源文件，deleteSongs 只移库，绝不误删远端文件）。
 * 2) needsMediaDeletePermission('file://media/...') → true → requestMediaDeletePermission →
 *    被拒则 outcome.denied=true、message=E-PERM-002 中文文案，页面给"去设置"引导；
 *    granted 则 MediaAssetChangeRequest.deleteAssets 删除资产。
 * 3) needsMediaDeletePermission('/data/app/.../music.mp3') → false → fileIo.unlinkSync 直接删，
 *    无需额外权限（最小权限声明）。
 * 4) confirm(count, DELETE_SOURCE) 取消 → false → 不进入 deleteSongs；确定 → true。
 * 5) deleteSongs(..., LIBRARY_ONLY) → 只调用 dedupeRepository.removeFromLibrary（DUP-08），
 *    源文件计数 sourceDeleted=0；deleteSongs(..., DELETE_SOURCE) → 移库成功后才删源。
 */
