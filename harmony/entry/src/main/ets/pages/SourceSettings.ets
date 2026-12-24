// 添加/编辑音源页（V2）：类型选择、连接测试、凭据加密保存、地址协议归一化。
// CC-02 / BUG-20261221-102/108 口径：用户显式填写的 http/https 原样保留（不强制升级），
// 仅未填协议时缺省补 https；非法 scheme（ftp:// 等）走 ErrorMapper 中文错误，不补成 https://ftp://x。
// BUG-20261221-112：表单页返回键态——有未保存修改时二次确认（PRD 6.2），
// 无网态——保留已缓存的音源表单内容、禁用在线测试连接；失败态——中文文案 + 重试。
// BUG-20261221-113：本地目录授权入口接入 DocumentFolderPicker（DC-01 / SRC-03 等效）。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import router from '@ohos.router';
import promptAction from '@ohos.promptAction';
import { common } from '@kit.AbilityKit';
import { BusinessError } from '@kit.BasicServicesKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { SourceType } from '../model/Song';
import { NasSource, emptyNasSource } from '../model/NasSource';
import { musicLibrary } from '../services/MusicLibrary';
import { OnlineMusicApi, ConnectionResult } from '../services/OnlineMusicApi';
import { FnosApi, FnosConnectionResult } from '../services/FnosApi';
import { WebDavClient, WebDavEntry } from '../services/net/WebDavClient';
import { Smb2Browser } from '../services/net/SmbClient';
import { normalizeBaseUrl, isAllowedScheme, isValidHost } from '../core/UrlNormalizer';
import { messageFor, ErrorCodes } from '../services/ErrorMapper';
import { webDavBaseUrl } from '../repository/NasScanner';
import { documentFolderPicker, FolderImportResult } from '../services/DocumentFolderPicker';
import { networkMonitor } from '../services/NetworkMonitor';
import { PageState, PageStateView, stateView, allowOnlineAction } from '../common/PageState';
import { StatePlaceholder } from '../components/StatePlaceholder';
import { openAppSettings } from '../services/AppSettingsNavigator';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'SourceSettings';
const TYPE_LABELS: string[] = ['本地', 'SMB', 'WebDAV', '飞牛音乐(FNOS)', '在线(Subsonic)'];

@Entry
@ComponentV2
struct SourceSettings {
  @Local name: string = '';
  @Local typeIndex: number = 0;
  @Local host: string = '';
  @Local port: string = '';
  @Local baseUrl: string = '';
  @Local share: string = '';
  @Local rootPath: string = '';
  @Local username: string = '';
  @Local password: string = '';
  @Local anonymous: boolean = false;
  @Local testing: boolean = false;
  @Local editId: string = '';
  /** 表单未保存标记：任一字段变更置 true，保存成功/放弃修改后置 false。 */
  @Local dirty: boolean = false;
  @Local granting: boolean = false;
  @Local pageError: string = '';
  @Local grantMessage: string = '';
  private context: common.Context = getContext() as common.Context;

  aboutToAppear(): void {
    this.loadEdit();
  }

  /** PRD 6.2 返回键态：表单有未保存修改时给二次确认，返回 true 表示先消费返回键。 */
  onBackPress(): boolean {
    if (!this.dirty) {
      return false;
    }
    try {
      promptAction.showDialog({
        title: '有未保存的修改',
        message: '当前音源设置尚未保存，确定放弃并返回吗？',
        buttons: [
          { text: '继续编辑', color: '#FF666666' },
          { text: '放弃修改', color: '#FFFF4D4F' }
        ]
      }).then((result: promptAction.ShowDialogSuccessResponse): void => {
        if (result.index === 1) {
          this.dirty = false;
          router.back();
        }
      }).catch((error: BusinessError): void => {
        hilog.warn(DOMAIN, TAG, 'unsaved confirm failed: %{public}s', error.message);
      });
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      hilog.warn(DOMAIN, TAG, 'unsaved confirm exception: %{public}s', e.message);
    }
    return true;
  }

  private async loadEdit(): Promise<void> {
    const params: Record<string, string> = router.getParams() as Record<string, string>;
    const id: string = params !== undefined && params['sourceId'] !== undefined ? params['sourceId'] : '';
    if (id.length === 0) {
      return;
    }
    const sources: NasSource[] = await musicLibrary.listSources();
    const target: NasSource | undefined = sources.find((s: NasSource): boolean => s.id === id);
    if (target === undefined) {
      return;
    }
    this.editId = id;
    this.name = target.name;
    this.typeIndex = this.indexOfType(target.type);
    this.host = target.host;
    this.port = target.port > 0 ? target.port.toString() : '';
    this.baseUrl = target.baseUrl;
    this.share = target.share;
    this.rootPath = target.rootPath;
    this.username = target.username;
    this.anonymous = target.anonymous;
    // 回填属于初始化，不算用户未保存修改。
    this.dirty = false;
  }

  private indexOfType(type: SourceType): number {
    switch (type) {
      case SourceType.SMB: return 1;
      case SourceType.WEBDAV: return 2;
      case SourceType.FNOS: return 3;
      case SourceType.ONLINE: return 4;
      default: return 0;
    }
  }

  private typeOfIndex(): SourceType {
    switch (this.typeIndex) {
      case 1: return SourceType.SMB;
      case 2: return SourceType.WEBDAV;
      case 3: return SourceType.FNOS;
      case 4: return SourceType.ONLINE;
      default: return SourceType.LOCAL;
    }
  }

  private toast(message: string): void {
    promptAction.showToast({ message: message, duration: 2500 });
  }

  /** 无网时禁用在线操作（PRD 6.2「在线操作禁用并提示」），表单内容不清空。 */
  private onlineAllowed(): boolean {
    return allowOnlineAction(networkMonitor.isOffline() ? PageState.OFFLINE : PageState.CONTENT);
  }

  private stateViewOf(): PageStateView {
    if (this.pageError.length > 0) {
      return stateView(PageState.FAILED, this.pageError, 0);
    }
    if (networkMonitor.isOffline()) {
      // 无网保留已缓存：表单已回填内容即为缓存数据，只挂提示条不清空。
      return stateView(PageState.OFFLINE, '', this.editId.length > 0 ? 1 : 0);
    }
    return stateView(PageState.CONTENT, '', 0);
  }

  /** CC-02 归一化；非法协议统一 E-NET-006 中文文案，不静默拼接。 */
  private normalizedBaseUrl(): string {
    if (!isAllowedScheme(this.baseUrl)) {
      throw new Error(messageFor(ErrorCodes.NET_BAD_HOST));
    }
    const normalized: string = normalizeBaseUrl(this.baseUrl);
    if (normalized.length > 0 && !isValidHost(normalized)) {
      throw new Error(messageFor(ErrorCodes.NET_BAD_HOST));
    }
    return normalized;
  }

  private buildSource(): NasSource {
    const source: NasSource = emptyNasSource();
    source.id = this.editId;
    source.name = this.name.trim();
    source.type = this.typeOfIndex();
    source.host = this.host.trim();
    source.port = Number.parseInt(this.port, 10) || 0;
    source.share = this.share.trim();
    source.rootPath = this.rootPath.trim();
    source.username = this.username.trim();
    source.anonymous = this.anonymous;
    if (source.type === SourceType.FNOS || source.type === SourceType.ONLINE) {
      source.baseUrl = this.normalizedBaseUrl();
    } else if (source.type === SourceType.WEBDAV) {
      source.baseUrl = webDavBaseUrl(source);
    } else {
      source.baseUrl = '';
    }
    return source;
  }

  private async testConnection(): Promise<void> {
    if (!this.onlineAllowed()) {
      this.toast(messageFor(ErrorCodes.NET_OFFLINE));
      return;
    }
    this.pageError = '';
    this.testing = true;
    try {
      const type: SourceType = this.typeOfIndex();
      const url: string = this.normalizedBaseUrl();
      if (type === SourceType.ONLINE) {
        const api: OnlineMusicApi = new OnlineMusicApi(url, this.username, this.password);
        const result: ConnectionResult = await api.testConnection();
        this.toast(result.message);
        return;
      }
      if (type === SourceType.FNOS) {
        const api: FnosApi = new FnosApi(url, this.username, this.password, 'connection-test');
        const result: FnosConnectionResult = await api.probe();
        this.toast(result.message);
        return;
      }
      if (type === SourceType.LOCAL) {
        this.toast('本地音源无需网络测试，保存后会自动扫描媒体库');
        return;
      }
      const source: NasSource = this.buildSource();
      if (type === SourceType.WEBDAV) {
        const client: WebDavClient = new WebDavClient(webDavBaseUrl(source), this.username, this.password);
        const entries: WebDavEntry[] = await client.propfind(source.rootPath.length > 0 ? source.rootPath : '/');
        this.toast(entries.length > 0 ? `WebDAV 可达：${entries.length} 个条目` : messageFor(ErrorCodes.NET_404));
        return;
      }
      const browser: Smb2Browser = new Smb2Browser();
      await browser.connect(source, this.password);
      await browser.close();
      this.toast('SMB 共享可连接');
    } catch (error) {
      const e: Error = error as Error;
      this.pageError = ErrorCodes.NET_UNREACHABLE;
      this.toast(e.message.length > 0 ? e.message : messageFor(ErrorCodes.NET_UNREACHABLE));
    } finally {
      this.testing = false;
    }
  }

  /** DC-01：用户显式点击才拉起系统目录 picker，授权持久化后递归读音频入曲库。 */
  private async grantLocalFolder(): Promise<void> {
    if (this.granting) {
      return;
    }
    this.granting = true;
    this.pageError = '';
    try {
      documentFolderPicker.attachContext(this.context);
      const result: FolderImportResult = await documentFolderPicker.grantAndScan();
      this.grantMessage = result.message;
      if (result.message.length > 0) {
        this.toast(result.message);
      }
    } catch (error) {
      const e: BusinessError = error as BusinessError;
      this.pageError = ErrorCodes.PERM_READ_MEDIA;
      this.toast(messageFor(ErrorCodes.PERM_READ_MEDIA));
      hilog.error(DOMAIN, TAG, 'grantLocalFolder failed: %{public}s', e.message);
    } finally {
      this.granting = false;
    }
  }

  private async save(): Promise<void> {
    if (this.name.trim().length === 0) {
      this.toast('请输入音源名称');
      return;
    }
    try {
      const source: NasSource = this.buildSource();
      if (this.password.length > 0) {
        source.passwordEncrypted = await musicLibrary.encryptPassword(this.password);
      }
      await musicLibrary.saveSource(source);
      this.dirty = false;
      this.toast('音源已保存');
      router.back();
    } catch (error) {
      const e: Error = error as Error;
      this.pageError = ErrorCodes.UNKNOWN;
      this.toast(`保存失败：${e.message}`);
    }
  }

  @Builder
  private field(label: string, value: string, onChange: (value: string) => void, placeholder: string = '') {
    Column() {
      Text(label).fontSize(12).fontColor('#FF666666').width('100%')
      TextInput({ placeholder: placeholder, text: value })
        .width('100%').height(40)
        .onChange((value: string): void => {
          onChange(value);
          this.dirty = true; // 表单未保存修改标记（PRD 6.2 返回键态）
        })
    }.width('100%').margin({ bottom: 10 }).alignItems(HorizontalAlign.Start)
  }

  build() {
    Scroll() {
      Column() {
        Text(this.editId.length > 0 ? '编辑音源' : '添加音源').fontSize(20)
          .fontWeight(FontWeight.Bold).width('100%')
        Text('凭据经 HUKS 持久化密钥加密后写入首选项，重启后可正常解密。')
          .fontSize(11).fontColor('#FF999999').width('100%').margin({ top: 4, bottom: 12 })
        Text('地址口径：显式 http/https 原样保留，未填协议时缺省补 https（CC-02）。')
          .fontSize(11).fontColor('#FF999999').width('100%').margin({ bottom: 12 })

        // XC-03 六态：失败中文文案 + 重试；无网保留已缓存表单内容；权限被拒给"去设置"。
        StatePlaceholder({
          view: this.stateViewOf(),
          guideLabel: '',
          onRetry: (): void => {
            this.pageError = '';
            networkMonitor.refresh();
          },
          onAction: (): void => { openAppSettings(this.context); }
        })
        if (this.grantMessage.length > 0) {
          Text(this.grantMessage).fontSize(11).fontColor('#FF0A59F7')
            .width('100%').margin({ bottom: 8 })
        }

        this.field('名称', this.name, (value: string): void => { this.name = value; }, '例如：家里的 NAS')
        Text('类型').fontSize(12).fontColor('#FF666666').width('100%')
        Select(TYPE_LABELS.map((label: string) => ({ value: label })))
          .selected(this.typeIndex)
          .onSelect((index: number): void => { this.typeIndex = index; this.dirty = true; })
          .width('100%').margin({ bottom: 10 })

        if (this.typeIndex === 1 || this.typeIndex === 2) {
          this.field('主机地址', this.host, (value: string): void => { this.host = value; }, '192.168.1.10')
          this.field('端口', this.port, (value: string): void => { this.port = value; }, '445 / 80')
          this.field('共享名', this.share, (value: string): void => { this.share = value; }, 'music')
        }
        if (this.typeIndex === 3 || this.typeIndex === 4) {
          this.field('服务地址', this.baseUrl,
            (value: string): void => { this.baseUrl = value; }, 'http://192.168.1.10:5666')
        }
        this.field('根目录 / 起始路径（可选）', this.rootPath,
          (value: string): void => { this.rootPath = value; }, '/music')

        if (this.typeIndex !== 0) {
          Row() {
            Text('匿名访问').fontSize(13)
            Toggle({ type: ToggleType.Checkbox, isOn: this.anonymous })
              .onChange((isOn: boolean): void => { this.anonymous = isOn; this.dirty = true; })
          }.width('100%').justifyContent(FlexAlign.SpaceBetween).margin({ bottom: 10 })

          if (!this.anonymous) {
            this.field('用户名', this.username, (value: string): void => { this.username = value; })
            this.field('密码', this.password, (value: string): void => { this.password = value; })
          }
        } else {
          // DC-01 / SRC-03：本地音源走 DocumentViewPicker 目录授权 + persistPermission。
          Button(this.granting ? '授权中…' : '选择本地目录并授权（等效 SAF 目录树）')
            .width('100%').enabled(!this.granting)
            .onClick(() => { this.grantLocalFolder(); })
          Text('授权后重启仍有效，递归读入该目录下的音频文件。')
            .fontSize(11).fontColor('#FF999999').width('100%').margin({ top: 4, bottom: 10 })
        }

        Row({ space: 12 }) {
          Button('测试连接').layoutWeight(1).enabled(!this.testing && this.onlineAllowed())
            .onClick(() => { this.testConnection(); })
          Button('保存').layoutWeight(1).onClick(() => { this.save(); })
        }.width('100%').margin({ top: 8 })
      }.width('100%').padding(16).alignItems(HorizontalAlign.Start)
    }.width('100%').height('100%').backgroundColor('#FFFFFFFF')
  }
}
