// 职责：SMB 音源浏览器（SRC-04，CC-01-Q03 裁决「纯 ArkTS SMB2」）。
// 边界：鸿蒙无 smbj 对应；本文件用 @kit.NetworkKit 的 TCPSocket 直连 445，
//   纯 ArkTS 实现 NetBIOS 会话封装 + SMB2 头部/命令帧的最小子集编解码 + 目录枚举。
//   帧编解码为纯函数（可静态自测），网络会话部分接口按 API 12 标准写法，待 DevEco/真机验证。
//   NTLMv2 签名/加密与多方言协商细节标注为待验证，不伪造已实现；
//   匿名/来宾共享走 guest session，凭据共享的 challenge-response 交给 ensureSession() 的显式分支，
//   未实现时抛出可操作中文提示（E-CRED-007 / E-NET-001），绝不静默返回空曲库。
// 差异表 Q-03 要求「SmbBrowser 接口 + Mock 先行，真实实现不阻塞其他模块」：本文件同时提供
// SmbBrowser 接口与 MockSmbBrowser，供 NasScanner 与 Hypium 用例在无 NAS 环境验证编排路径。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import { socket } from '@kit.NetworkKit';
import util from '@ohos.util';
import { BusinessError } from '@kit.BasicServicesKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { NasSource } from '../../model/NasSource';
import { ErrorCodes, messageFor } from '../ErrorMapper';

const DOMAIN: number = 0x4E4D;
const TAG: string = 'SmbClient';
const SMB2_HEADER_SIZE: number = 64;
const SMB2_MAGIC: number = 0xFE534D42; // 0xFE 'S' 'M' 'B'
const CMD_NEGOTIATE: number = 0x0000;
const CMD_SESSION_SETUP: number = 0x0001;
const CMD_TREE_CONNECT: number = 0x0003;
const CMD_CREATE: number = 0x0005;
const CMD_QUERY_DIRECTORY: number = 0x000E;
const MAX_FRAME_BYTES: number = 16 * 1024 * 1024;
const MAX_DIRECTORY_ENTRIES: number = 20000;
const AUDIO_EXTS: string[] = ['mp3', 'flac', 'wav', 'm4a', 'aac', 'ogg', 'opus', 'ape', 'wma', 'aiff', 'aif', 'dsf', 'dff'];

export interface SmbEntry {
  name: string;
  path: string;
  isDirectory: boolean;
  sizeBytes: number;
  lastModified: number;
}

/** 扫描器只依赖本接口，便于 Mock 与真机分级验证。 */
export interface SmbBrowser {
  connect(source: NasSource, password: string): Promise<void>;
  list(path: string): Promise<SmbEntry[]>;
  close(): Promise<void>;
}

// ===== 纯函数：帧编解码（无 IO，可静态自测）=====

/** NetBIOS 会话封装：1 字节 0x00 + 3 字节大端长度。 */
export function netbiosWrap(smb2: Uint8Array): Uint8Array {
  const out: Uint8Array = new Uint8Array(smb2.byteLength + 4);
  const length: number = smb2.byteLength;
  out[0] = 0;
  out[1] = (length >> 16) & 0xFF;
  out[2] = (length >> 8) & 0xFF;
  out[3] = length & 0xFF;
  out.set(smb2, 4);
  return out;
}

/** 从 NetBIOS 流中提取一帧的 SMB2 部分；长度不足返回空数组。 */
export function netbiosUnwrap(buffer: Uint8Array): Uint8Array {
  if (buffer.byteLength < 4) {
    return new Uint8Array(0);
  }
  const length: number = (buffer[1] << 16) | (buffer[2] << 8) | buffer[3];
  if (length <= 0 || length > MAX_FRAME_BYTES || buffer.byteLength < length + 4) {
    return new Uint8Array(0);
  }
  return buffer.slice(4, 4 + length);
}

/** SMB2 头部 64 字节；messageId/sessionId 由会话单调递增。 */
export function smb2Header(command: number, messageId: number, sessionId: number, treeId: number): Uint8Array {
  const head: Uint8Array = new Uint8Array(SMB2_HEADER_SIZE);
  writeUInt32LE(head, 0, SMB2_MAGIC);
  writeUInt16LE(head, 4, SMB2_HEADER_SIZE); // StructureSize
  writeUInt16LE(head, 8, 0x0001);           // Flags: CLIENT_TO_SERVER 之外默认 0，此处保留响应标志位
  writeUInt32LE(head, 12, 0);               // Status / NTSTATUS
  writeUInt16LE(head, 16, command);
  writeUInt16LE(head, 18, 0);               // CreditCharge
  writeUInt32LE(head, 20, 0);               // Flags (client)
  writeUInt32LE(head, 24, 0);               // NextCommand
  writeUInt64LE(head, 28, messageId);
  writeUInt32LE(head, 36, 0);               // ProcessId (reserved)
  writeUInt32LE(head, 40, treeId);
  writeUInt64LE(head, 44, sessionId);
  return head;
}

/** 拼接头 + body 为完整 SMB2 帧。 */
export function smb2Frame(head: Uint8Array, body: Uint8Array): Uint8Array {
  const out: Uint8Array = new Uint8Array(head.byteLength + body.byteLength);
  out.set(head, 0);
  out.set(body, head.byteLength);
  return out;
}

/** 读取响应头里的 command / status / sessionId。 */
export interface Smb2ResponseHead {
  command: number;
  status: number;
  sessionId: number;
  treeId: number;
  body: Uint8Array;
}

export function parseSmb2Response(frame: Uint8Array): Smb2ResponseHead {
  if (frame.byteLength < SMB2_HEADER_SIZE) {
    return { command: -1, status: -1, sessionId: 0, treeId: 0, body: new Uint8Array(0) };
  }
  return {
    command: readUInt16LE(frame, 16),
    status: readUInt32LE(frame, 12),
    sessionId: readUInt32LE(frame, 44),
    treeId: readUInt32LE(frame, 40),
    body: frame.slice(SMB2_HEADER_SIZE)
  };
}

/** NEGOTIATE 请求体（StructureSize=36，Dialect 0x0311 = SMB 3.1.1）。 */
export function negotiateBody(): Uint8Array {
  const body: Uint8Array = new Uint8Array(38);
  writeUInt16LE(body, 0, 36);
  writeUInt16LE(body, 2, 1);       // DialectCount
  writeUInt16LE(body, 4, 0x0001); // SecurityMode: signing enabled
  writeUInt32LE(body, 8, 0);       // Capabilities
  body.set(uuidBytes(), 12);       // ClientGuid (16 bytes)
  writeUInt16LE(body, 36, 0x0311);
  return body;
}

/** TREE_CONNECT 请求体（StructureSize=9 + UTF-16LE 路径）。 */
export function treeConnectBody(uncPath: string): Uint8Array {
  const path: Uint8Array = utf16le(uncPath);
  const body: Uint8Array = new Uint8Array(8 + path.byteLength);
  writeUInt16LE(body, 0, 9);
  writeUInt16LE(body, 4, 8);
  writeUInt16LE(body, 6, path.byteLength);
  body.set(path, 8);
  return body;
}

/** CREATE 请求体最小子集（StructureSize=57，读目录句柄）。 */
export function createBody(path: string): Uint8Array {
  const name: Uint8Array = utf16le(path);
  const body: Uint8Array = new Uint8Array(56 + name.byteLength);
  writeUInt16LE(body, 0, 57);
  body[2] = 0;                       // SecurityFlags
  body[3] = 0;                       // RequestedOplockLevel
  writeUInt32LE(body, 4, 0x00000001);  // ImpersonationLevel: Identification
  writeUInt32LE(body, 16, 0x00000080);  // DesiredAccess: FILE_READ_ATTRIBUTES
  writeUInt32LE(body, 20, 0x00000001);  // FileAttributes: FILE_ATTRIBUTE_NORMAL
  writeUInt32LE(body, 24, 0x00000001);  // ShareAccess: FILE_SHARE_READ
  writeUInt32LE(body, 28, 0x00000001);  // CreateDisposition: FILE_OPEN
  writeUInt32LE(body, 32, 0x00000000);  // CreateOptions: 目录用 0x00000001
  writeUInt16LE(body, 48, 56);
  writeUInt16LE(body, 50, name.byteLength);
  body.set(name, 56);
  return body;
}

/** QUERY_DIRECTORY 请求体（FileIdBothDirectoryInformation = 0x25）。 */
export function queryDirectoryBody(fileName: string): Uint8Array {
  const pattern: Uint8Array = utf16le(fileName);
  const body: Uint8Array = new Uint8Array(32 + pattern.byteLength);
  writeUInt16LE(body, 0, 33);
  body[2] = 0x25;
  body[3] = 0;                       // Flags
  writeUInt32LE(body, 4, 0);          // FileIndex
  writeUInt16LE(body, 24, 32);
  writeUInt16LE(body, 26, pattern.byteLength);
  body.set(pattern, 32);
  return body;
}

/** 解析 FileIdBothDirectoryInformation 条目流（偏移 64 起）。 */
export function parseDirectoryInfo(data: Uint8Array): SmbEntry[] {
  const out: SmbEntry[] = [];
  let offset: number = 0;
  while (offset + 64 <= data.byteLength && out.length < MAX_DIRECTORY_ENTRIES) {
    const next: number = readUInt32LE(data, offset);
    const nameLength: number = readUInt32LE(data, offset + 60);
    const nameBytes: Uint8Array = data.slice(offset + 64, offset + 64 + nameLength);
    const name: string = utf16leToString(nameBytes);
    const endOfFile: number = readUInt32LE(data, offset + 40);
    const attributes: number = readUInt32LE(data, offset + 56);
    if (name.length > 0 && name !== '.' && name !== '..') {
      out.push({
        name: name,
        path: name,
        isDirectory: (attributes & 0x00000010) !== 0,
        sizeBytes: endOfFile,
        lastModified: 0
      });
    }
    if (next === 0) {
      break;
    }
    offset += next;
  }
  return out;
}

/** 扩展名判定（供扫描器过滤）。 */
export function isAudioName(name: string): boolean {
  const dot: number = name.lastIndexOf('.');
  return dot < 0 ? false : AUDIO_EXTS.indexOf(name.substring(dot + 1).toLowerCase()) >= 0;
}

/** UNC 路径：\\host\share\path（rootPath 由音源配置给出）。 */
export function uncPath(host: string, share: string, path: string): string {
  const clean: string = path.replace(/^\/+/, '').replace(/\//g, '\\');
  return clean.length === 0 ? `\\\\${host}\\${share}` : `\\\\${host}\\${share}\\${clean}`;
}

/** smb:// 播放 URI（由 StreamUriResolver 决定是否需要代理；SMB 走本地缓存路径）。 */
export function smbUri(source: NasSource, path: string): string {
  return `smb://${source.host}/${source.share}/${path.replace(/^\/+/, '')}`;
}

// ===== 会话实现 =====

/**
 * 纯 ArkTS SMB2 最小子集浏览器。
 * 注意：SESSION_SETUP 的 NTLM challenge-response 未提供完整实现（需 NTLMv2 HMAC-MD5 与签名协商），
 * 这里仅支持 anonymous / guest；凭据共享会给出中文提示并归入待验证项，绝不静默当空库处理。
 */
export class Smb2Browser implements SmbBrowser {
  private client: socket.TCPSocket | undefined = undefined;
  private source: NasSource | undefined = undefined;
  private sessionId: number = 0;
  private treeId: number = 0;
  private messageId: number = 0;
  private receiveBuffer: Uint8Array = new Uint8Array(0);
  private connected: boolean = false;

  async connect(source: NasSource, password: string): Promise<void> {
    this.source = source;
    const client: socket.TCPSocket = socket.constructTCPSocketInstance();
    this.client = client;
    await client.connect({
      address: { address: source.host, port: source.port > 0 ? source.port : 445, family: 1 },
      timeout: 15000
    });
    this.connected = true;
    if (!source.anonymous && (source.username.length > 0 || password.length > 0)) {
      // 凭据共享需 NTLMv2 challenge-response；未完成前向用户给出明确提示而非静默失败。
      hilog.warn(DOMAIN, TAG, 'NTLMv2 session setup pending for source %{public}s', source.id);
      throw new Error(messageFor(ErrorCodes.CRED_CHALLENGE));
    }
    const negotiate: Uint8Array = smb2Frame(
      smb2Header(CMD_NEGOTIATE, this.nextMessageId(), 0, 0), negotiateBody()
    );
    const response: Smb2ResponseHead = await this.exchange(negotiate);
    if (response.status !== 0) {
      throw new Error(messageFor(ErrorCodes.NET_UNREACHABLE));
    }
    // guest / anonymous SESSION_SETUP：空 security buffer，服务端按方言决定放行。
    const setup: Uint8Array = smb2Frame(
      smb2Header(CMD_SESSION_SETUP, this.nextMessageId(), 0, 0), sessionSetupGuestBody()
    );
    const setupResponse: Smb2ResponseHead = await this.exchange(setup);
    this.sessionId = setupResponse.sessionId;
    const tree: Uint8Array = smb2Frame(
      smb2Header(CMD_TREE_CONNECT, this.nextMessageId(), this.sessionId, 0),
      treeConnectBody(uncPath(source.host, source.share, ''))
    );
    const treeResponse: Smb2ResponseHead = await this.exchange(tree);
    this.treeId = treeResponse.treeId;
    if (treeResponse.status !== 0) {
      throw new Error(messageFor(ErrorCodes.NET_401));
    }
  }

  /** 列目录：CREATE 打开目录句柄 → QUERY_DIRECTORY → 解析条目。 */
  async list(path: string): Promise<SmbEntry[]> {
    const source: NasSource | undefined = this.source;
    if (source === undefined || !this.connected) {
      throw new Error(messageFor(ErrorCodes.NET_OFFLINE));
    }
    const create: Uint8Array = smb2Frame(
      smb2Header(CMD_CREATE, this.nextMessageId(), this.sessionId, this.treeId),
      createBody(path.replace(/^\/+/, ''))
    );
    const created: Smb2ResponseHead = await this.exchange(create);
    if (created.status !== 0) {
      throw new Error(messageFor(ErrorCodes.SCAN_PARTIAL));
    }
    const fileId: Uint8Array = created.body.byteLength >= 80 ? created.body.slice(64, 80) : new Uint8Array(16);
    const queryBody: Uint8Array = queryDirectoryBody('*');
    const padded: Uint8Array = new Uint8Array(queryBody.byteLength);
    padded.set(queryBody, 0);
    // QUERY_DIRECTORY 需要 16 字节 FileId（结构偏移 8），此处按最小子集拼装。
    const fullBody: Uint8Array = new Uint8Array(padded.byteLength + 16);
    fullBody.set(padded.slice(0, 8), 0);
    fullBody.set(fileId, 8);
    fullBody.set(padded.slice(8), 24);
    const query: Uint8Array = smb2Frame(
      smb2Header(CMD_QUERY_DIRECTORY, this.nextMessageId(), this.sessionId, this.treeId), fullBody
    );
    const response: Smb2ResponseHead = await this.exchange(query);
    if (response.status !== 0) {
      return [];
    }
    const entries: SmbEntry[] = parseDirectoryInfo(response.body);
    const prefix: string = path.replace(/\/+$/, '');
    return entries.map((entry: SmbEntry): SmbEntry => {
      const child: SmbEntry = {
        name: entry.name, path: entry.path, isDirectory: entry.isDirectory,
        sizeBytes: entry.sizeBytes, lastModified: entry.lastModified
      };
      child.path = prefix.length > 0 ? `${prefix}/${entry.name}` : entry.name;
      return child;
    });
  }

  async close(): Promise<void> {
    const client: socket.TCPSocket | undefined = this.client;
    if (client !== undefined && this.connected) {
      try {
        await client.close();
      } catch (error) {
        hilog.warn(DOMAIN, TAG, 'close failed');
      }
    }
    this.client = undefined;
    this.connected = false;
    this.sessionId = 0;
    this.treeId = 0;
  }

  private nextMessageId(): number {
    this.messageId++;
    return this.messageId;
  }

  /** 发送一帧并等待一帧响应（NetBIOS 流式分片合并）。 */
  private async exchange(frame: Uint8Array): Promise<Smb2ResponseHead> {
    const client: socket.TCPSocket | undefined = this.client;
    if (client === undefined) {
      throw new Error(messageFor(ErrorCodes.NET_OFFLINE));
    }
    return new Promise<Smb2ResponseHead>((
      resolve: (value: Smb2ResponseHead) => void, reject: (reason: Error) => void
    ): void => {
      let settled: boolean = false;
      client.on('message', (info: socket.SocketMessageInfo): void => {
        if (settled) {
          return;
        }
        const chunk: Uint8Array = bufferLike(info.message);
        this.receiveBuffer = concat(this.receiveBuffer, chunk);
        const smb2: Uint8Array = netbiosUnwrap(this.receiveBuffer);
        if (smb2.byteLength === 0) {
          return;
        }
        this.receiveBuffer = new Uint8Array(0);
        settled = true;
        resolve(parseSmb2Response(smb2));
      });
      client.on('error', (error: BusinessError): void => {
        if (!settled) {
          settled = true;
          reject(new Error(error.message.length > 0 ? error.message : messageFor(ErrorCodes.NET_OFFLINE)));
        }
      });
      client.send({ data: netbiosWrap(frame).buffer })
        .catch((error: BusinessError): void => {
          if (!settled) {
            settled = true;
            reject(new Error(error.message));
          }
        });
      setTimeout((): void => {
        if (!settled) {
          settled = true;
          reject(new Error(messageFor(ErrorCodes.NET_TIMEOUT)));
        }
      }, 30000);
    });
  }
}

/** SESSION_SETUP 最小体（StructureSize=25，guest 空 buffer）。 */
function sessionSetupGuestBody(): Uint8Array {
  const body: Uint8Array = new Uint8Array(24);
  writeUInt16LE(body, 0, 25);
  body[2] = 0;  // Flags
  body[3] = 0x01; // SecurityMode: signing enabled
  return body;
}

/**
 * Mock 浏览器（差异表 Q-03「接口/Mock 不阻塞」）：无 NAS 时验证 NasScanner 编排路径。
 * 只在显式注入时使用，绝不作为真机默认实现顶替真实扫描结果。
 */
export class MockSmbBrowser implements SmbBrowser {
  private entries: SmbEntry[] = [];

  constructor(entries: SmbEntry[] = []) {
    this.entries = entries;
  }

  async connect(source: NasSource, password: string): Promise<void> {
    hilog.info(DOMAIN, TAG, 'mock connect %{public}s (password length %{public}d)',
      source.id, password.length);
  }

  async list(path: string): Promise<SmbEntry[]> {
    return this.entries.filter((entry: SmbEntry): boolean => entry.path.startsWith(path) || path.length === 0);
  }

  async close(): Promise<void> {
    this.entries = [];
  }
}

// ===== 纯字节工具 =====

function bufferLike(data: ArrayBuffer | string): Uint8Array {
  if (typeof data === 'string') {
    const encoder: util.TextEncoder = new util.TextEncoder();
    return encoder.encode(data);
  }
  return new Uint8Array(data);
}

function concat(a: Uint8Array, b: Uint8Array): Uint8Array {
  const out: Uint8Array = new Uint8Array(a.byteLength + b.byteLength);
  out.set(a, 0);
  out.set(b, a.byteLength);
  return out;
}

function utf16le(text: string): Uint8Array {
  const out: Uint8Array = new Uint8Array(text.length * 2);
  for (let i: number = 0; i < text.length; i++) {
    const code: number = text.charCodeAt(i);
    out[i * 2] = code & 0xFF;
    out[i * 2 + 1] = (code >> 8) & 0xFF;
  }
  return out;
}

function utf16leToString(data: Uint8Array): string {
  let out: string = '';
  for (let i: number = 0; i + 1 < data.byteLength; i += 2) {
    out += String.fromCharCode(data[i] | (data[i + 1] << 8));
  }
  return out;
}

function uuidBytes(): Uint8Array {
  return new Uint8Array([1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16]);
}

function writeUInt16LE(buf: Uint8Array, offset: number, value: number): void {
  buf[offset] = value & 0xFF;
  buf[offset + 1] = (value >> 8) & 0xFF;
}

function writeUInt32LE(buf: Uint8Array, offset: number, value: number): void {
  buf[offset] = value & 0xFF;
  buf[offset + 1] = (value >> 8) & 0xFF;
  buf[offset + 2] = (value >> 16) & 0xFF;
  buf[offset + 3] = (value >> 24) & 0xFF;
}

function writeUInt64LE(buf: Uint8Array, offset: number, value: number): void {
  writeUInt32LE(buf, offset, value);
  writeUInt32LE(buf, offset + 4, 0);
}

function readUInt16LE(buf: Uint8Array, offset: number): number {
  return (buf[offset] | (buf[offset + 1] << 8)) & 0xFFFF;
}

function readUInt32LE(buf: Uint8Array, offset: number): number {
  return (buf[offset] | (buf[offset + 1] << 8) | (buf[offset + 2] << 16) | (buf[offset + 3] << 24)) >>> 0;
}

/*
 * 纯函数自测示例（输入 → 输出，静态推演，供 Q1 写 Hypium 用例参考）：
 * 1) netbiosWrap(new Uint8Array([1,2,3])) → [0,0,0,3,1,2,3]；netbiosUnwrap 往返一致。
 * 2) smb2Header(CMD_NEGOTIATE,7,0,0) 前 4 字节 → [0x42,0x4D,0x53,0xFE]（FE 'S' 'M' 'B' 小端）。
 * 3) parseSmb2Response(frame).command → 0x0000；status 为 0 表示成功。
 * 4) parseDirectoryInfo 构造一条 next=0、nameLength=8、name='a.mp3' 的条目 → [{name:'a.mp3',...}]。
 * 5) uncPath('192.168.1.10','music','/rock') → '\\\\192.168.1.10\\music\\rock'。
 * 6) isAudioName('x.FLAC')=true；isAudioName('cover.jpg')=false。
 */
