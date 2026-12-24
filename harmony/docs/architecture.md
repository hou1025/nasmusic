# NasMusic 鸿蒙端 · 架构与契约（Phase 2 / G1 闸门产物）

> 角色：高见远（S1，双端一致性与架构）· 核验日期：2026-12-21 · 状态：**G1 待团长裁决**
> 本文与 `docs/03-双端差异对照表.md`、`docs/spec/error-and-analytics.md` 共同构成三个单一事实源；改动一律走变更单、双端同步。
> 需求基准：`docs/prd.md`（131 点）。版本基线：`docs/00-versions.md`（不写死版本号，API/SDK 以其当前值为准）。

---

## 〇、证据口径与硬约束（贯穿全文）

1. **本机无 DevEco SDK**：本文所有 ArkTS 能力结论均为**静态源码核对 + 平台能力推理**，编译通过与真机行为一律标注「待 DevEco 编译/真机验证」。任何成员不得声称「已编译/已真机验证」。
2. **平台等效而非字面照抄**：安卓 `audiofx` 音效链、前台服务通知、`smbj` 库在鸿蒙无直接同名对应，本文给出可执行的等效落地路径，差异逐条登记到 `03-双端差异对照表.md`。
3. **覆盖边界**：两处源码受工具层敏感内容拦截（`USER_DECISION=REJECTED_SENSITIVE_SHARING`）：`data/NasRepository.kt` 全篇、`ui/ViewModels.kt` 901–1400 行。本文**不重试、不推断、不重建、不转录**这些区段；架构决策基于可读部分与 PRD 已冻结的 131 点。若这些区段含未纳入行为，属 Q-10，需用户决定是否解除拒绝。
4. **严格 ArkTS**：禁 `any`/`unknown`，禁动态增删属性；Stage 模型、MVVM 单向数据流；状态装饰器选型见第五章。
5. **不写死版本号**：文中只写「以当前稳定版为准」，具体取值指向 `00-versions.md`。

---

## 一、模块分层与边界

### 1.1 安卓现状 → 鸿蒙映射

| 安卓层 | 职责 | 鸿蒙现状目录 | G1 裁决 |
|---|---|---|---|
| `core/` | 纯数据模型、音效参数模型、去重算法、拼音、过滤器、设置状态 | `model/`（仅 Song/NasSource/OnlineTrack） | **扩充**：新增 `model/` 领域模型 + `core/` 纯算法模块（去重、LRC 解析、EQ 序列化、路径清洗） |
| `data/` | 仓库、扫描器、网络客户端、下载、DB、歌词/封面 | `services/`（MusicLibrary/FnosApi/OnlineMusicApi/online/*） | **扩充并分层**：`services/repository/`（聚合）、`services/net/`（协议客户端）、`services/store/`（持久化） |
| `playback/` | 播放内核、控制器、音效链、数据源 | `services/PlaybackService.ets`（AVPlayer 单例） | **拆分**：`playback/` 独立承载 Player/Core/Controller/EffectChain/Session/AudioSource |
| `ui/` | Compose 页面 + ViewModel | `pages/`、`components/`（骨架） | **扩充**：页面按 `pages/`、状态按 `state/`（ViewModel 等效）、通用控件按 `components/` |

### 1.2 鸿蒙目标分层（文字版分层图）

```
┌───────────────────────────────────────────────────────────────┐
│  pages/（UI 层 · @ComponentV2，只发事件、只渲染状态）            │
│  Index / Library / Search / Player / Playlist / SoundEffect /   │
│  Dedupe / Settings / NasSources / NasBrowser / Downloads        │
├───────────────────────────────────────────────────────────────┤
│  components/（无状态/受控通用控件）                              │
│  PlayerBar / SongList / SearchOverlay / LrcView / EqSlider ...  │
├───────────────────────────────────────────────────────────────┤
│  state/（单向数据流状态仓 · ViewModel 等效，V2 @ObservedV2）     │
│  PlaybackStore / LibraryStore / PlayerUiStore / SearchStore /    │
│  SettingsStore / DedupeStore / DownloadStore                     │
├───────────────────────────────────────────────────────────────┤
│  playback/（播放内核，唯一写 PlaybackStore 的模块）              │
│  PlaybackCore(AVPlayer) / PlaybackController / AudioEffectEngine │
│  AvSessionBridge / AudioFocusHandler / AudioSourceResolver       │
├───────────────────────────────────────────────────────────────┤
│  services/repository/（领域聚合：扫描编排/连通翻转/歌词封面编排） │
│  services/net/（协议客户端：Subsonic/Fnos/WebDav/Smb/Online）    │
│  services/store/（持久化：RDBDatabase/Preferences/HuksCipher）   │
├───────────────────────────────────────────────────────────────┤
│  core/（纯算法，无 IO、无平台依赖）                              │
│  DedupeEngine / LrcParser / EqCodec / PathSanitizer / Pinyin     │
├───────────────────────────────────────────────────────────────┤
│  model/（数据契约，见第二章；全端共用类型）                       │
└───────────────────────────────────────────────────────────────┘
```

### 1.3 依赖方向（单向，禁止反向与跨层直接写）

```
pages → components → state → playback / services/repository → services/net|store → core → model
```
- `model/`、`core/` 不得依赖任何上层或平台 kit。
- `state/` 是 UI 与内核之间**唯一的双向通道**：UI 只调用 Store 的 intent 方法，Store 只订阅内核推送的状态；UI **不得直接持有 PlaybackCore 实例**。
- `playback/` 是 `PlaybackStore` 的唯一写入方；其余模块通过 intent 间接改变状态（单向数据流，杜绝当前 `Index.ets` 直接改 `playbackService.state.*` 的写法）。

### 1.4 鸿蒙需新增的模块（H1 开工清单）

| 模块 | 用途 | 对应安卓 | 阻塞 H1？ |
|---|---|---|---|
| `core/DedupeEngine.ets` | 三级去重 + UnionFind + keeper 排序 | core/DedupeEngine.kt | 否（契约已定即可写） |
| `core/LrcParser.ets` | LRC/纯文本时间轴解析 | data/Lyrics.kt | 否 |
| `core/EqCodec.ets` | 10 段 EQ 序列化/预设模型 | core/AudioModels.kt | 否 |
| `core/PathSanitizer.ets` | 下载文件名/目录清洗 | core/DownloadFolder.kt | 否 |
| `model/Playlist.ets`、`PlayHistory.ets`、`DownloadTask.ets`、`DedupeResult.ets`、`SettingsState.ets` | 补齐领域模型 | core/Models.kt、data/db/Entities.kt | 否 |
| `playback/AudioEffectEngine.ets` | 音效引擎抽象 + 分档实现 | playback/AudioEffectChain.kt | **部分（配置层不阻塞，DSP 层待产品决策 Q-01）** |
| `playback/AvSessionBridge.ets` | 锁屏/通知栏控制 | PlaybackService(MediaSession) | 否（方案已定，待验证） |
| `playback/AudioFocusHandler.ets` | 音频焦点/耳机拔出 | PlaybackService.kt | 否 |
| `services/net/LocalStreamProxy.ets` | FNOS 签名流本地代理 | NasDataSource.kt | 否（方案已定，待验证） |
| `services/net/WebDavClient.ets` | PROPFIND 枚举 + Range | NasClients.kt | 否 |
| `services/net/SmbClient.ets` | SMB2 枚举（纯 ArkTS 或原生） | NasClients.kt(smbj) | **需产品决策 Q-03（成本/路径）** |
| `services/store/RdbDatabase.ets` | 结构化持久化 | data/db/AppDatabase.kt | 否 |
| `services/repository/*` | 扫描/翻转/歌词封面编排 | data/*Repository.kt | 否 |

> **G1 结论**：除 `SmbClient` 的实现路径（Q-03）与音效 DSP 还原度（Q-01）外，其余模块契约均已定稿，**不阻塞 H1 按契约开工**；两处待定项均给出「不阻塞的保底实现 + 待验证增强路径」（见第五、六章）。

---

## 二、数据模型契约

> 跨平台 nullable 策略：安卓可空字段（`artworkUri`/`lyricsUri` 等）在鸿蒙统一用**空串 `''`** 表示「无」，避免 ArkTS 严格空值分支扩散；表名/字段名与安卓保持一致以便对账。arkts 侧全部 `interface` + 工厂函数，禁用 `any`/`unknown`。

### 2.1 Song（对齐 core/Models.kt / data/db/Entities.kt）

| 字段 | ArkTS 类型 | 安卓类型 | nullable 处理 | 对齐结论 |
|---|---|---|---|---|
| id | `string` | `String` | 非空 | 已一致（model/Song.ets） |
| title | `string` | `String` | 非空 | 已一致 |
| uri | `string` | `String` | 非空 | 已一致 |
| sourceType | `SourceType` | `SourceType` | 枚举 | 已一致（五类） |
| artist / album | `string` | `String` | 非空（安卓默认空串） | 已一致 |
| durationMs | `number` | `Long` | 非空 | 已一致（注意 JS number 精度，见 §2.9） |
| sourceId | `string` | `String` | 非空 | 已一致 |
| folder | `string` | `String` | 非空 | 已一致 |
| artworkUri | `string` | `String?` | **空串=无** | 已一致（鸿蒙侧语义已声明） |
| lyricsUri | `string` | `String?` | **空串=无** | 已一致 |
| sizeBytes / lastModified | `number` | `Long` | 非空 | 已一致 |
| mimeType | `string` | `String` | 非空 | 已一致 |
| sampleRate / bitrate / channels | `number` | `Int` | 非空，未知=0 | 已一致 |
| isFavorite | `boolean` | `Boolean` | 非空 | 已一致 |
| addedAt（**新增**） | `number` | `Long`（仅 Entity） | 非空 | **待补**：鸿蒙 Song 缺 addedAt，排序/最近播放需补 |

> 补充契约：`sourceLabel`/`displayArtist`/`isNas`/`toPlaybackUri` 已在 `model/Song.ets` 对齐安卓；鸿蒙 `isNas` 当前含 ONLINE，与安卓 `isNas`（仅 SMB/WEBDAV/FNOS）**语义不一致**，统一以安卓为准：`isNas = type ∈ {SMB, WEBDAV, FNOS}`——登记为差异，H1 修正。

### 2.2 NasSource（对齐 core/Models.kt NasSource / NasSourceEntity）

| 字段 | ArkTS 类型 | 安卓 | 说明 |
|---|---|---|---|
| id / name / type | `string`/`string`/`SourceType` | 同名 | 已一致 |
| host / share / rootPath / baseUrl / username | `string` | 同名 | 已一致 |
| port | `number` | `Int` | 已一致 |
| passwordEncrypted | `string` | `passwordEnc: String` | **命名差异**：鸿蒙 `passwordEncrypted` vs 安卓 `passwordEnc`；存密文语义一致。契约裁定：内部字段名允许不同，但持久化 key 与迁移脚本必须固定，映射写进 `MusicLibrary`（已实现 HUKS） |
| anonymous | `boolean` | `Boolean` | 已一致 |
| lastScanAt | `number` | `Long` | 已一致 |

### 2.3 SourceType（枚举，五类）
`LOCAL | SMB | WEBDAV | FNOS | ONLINE`——两端一致，禁止新增第六类而不走变更单。

### 2.4 歌单 / 收藏（新增，对齐 FAV 组）

```ts
// model/Playlist.ets —— 对齐 core/Models.kt Playlist / PlaylistEntity
export interface Playlist {
  id: string;
  name: string;
  createdAt: number;   // 安卓 Long
}
// model/PlaylistSong.ets —— 对齐 PlaylistSongEntity（联合主键）
export interface PlaylistSong {
  playlistId: string;
  songId: string;
  position: number;    // 安卓 Int
}
```
- 收藏（`FAV-03`）：不建独立表，落在 `Song.isFavorite`，与安卓一致。
- 播放记录（`FAV-04`）：新增 `PlayHistory { songId: string; playedAt: number }`，安卓由 PlaybackController 写历史、UI 读，鸿蒙由 `PlaybackCore` 写 `RdbDatabase`。

### 2.5 下载任务（新增，对齐 DL 组）

```ts
// model/DownloadTask.ets
export enum DownloadStatus { PENDING, RUNNING, PAUSED, DONE, FAILED }
export interface DownloadTask {
  id: string;
  songId: string;
  title: string;
  source: string;       // SMB/WEBDAV/FNOS/ONLINE/搜索源 key
  targetPath: string;
  totalBytes: number;
  downloadedBytes: number;
  status: DownloadStatus;
  error: string;        // 空串=无，中文文案
  createdAt: number;
}
```
- 对齐安卓 `SongDownloader`/`OnlineMusicDownloader` 的进度与完整性校验口径；分块 96KB→512KB 渐进（DL-03）在 `services/repository/DownloadRepository` 实现。

### 2.6 去重结果（新增，对齐 DUP 组）

```ts
// model/DedupeResult.ets —— 对齐 core/DedupeEngine.kt
export enum DuplicateLevel { EXACT, SAME_AUDIO, SAME_RECORDING }
export interface DedupeItem { songId: string; score: number; bitrate: number; }
export interface DedupeGroup {
  id: string;
  level: DuplicateLevel;
  items: DedupeItem[];  // keeper 为 items[0]（按音质分排序）
  ignored: boolean;
}
```
- UnionFind 分组、阈值即时重分组（只重分不重扫）在 `core/DedupeEngine.ets`，纯算法无 IO。

### 2.7 设置状态（新增，对齐 core/Preferences.kt SettingsState）

`SettingsState` 全字段（主题色板/模式/定时、缓存上限、播放记忆、自动扫描、歌词偏移、最短时长、排除文件夹与匹配模式、歌词源、自动下载开关、封面取色、色源、水波纹、下载目录、音效全部字段、一次性迁移标记）**逐字段照搬**，仅类型映射：`Set<String> → string[]`、`Long → number`、`Int → number`。落 `@ohos.data.preferences` + 迁移标记（见第七章）。

### 2.8 音效参数模型（对齐 core/AudioModels.kt）
- `SoundMode OFF/VIPER/CAR`、`ViperModules` 8 模块 bitmask（用 `number` 位运算）、12 `ViperPreset`、6 `CarPreset`、`CarSeat`、`CarNoise`、`SoundEffectState`（10 段 EQ `number[]`、有效值计算）。
- 移植 `parseEq/toEqString`、`effectiveEqDb/effectiveBass/...` 为纯函数，`core/EqCodec.ets` 与 `core/AudioModels.ets` 承载；这部分**是纯计算，不依赖平台音效 API，可 100% 对齐**（Q-01 裁决依据）。

### 2.9 数值精度与序列化契约
- **时间戳/大小**：安卓 `Long` → 鸿蒙 `number`（JS 安全整数 2^53，音乐文件大小/时间戳远低于上限，安全）；禁止用字符串存数值。
- **队列 id 序列化**（PLAY-11）：安卓用 `nasmusic_ids_v1:` + `<len>:<id>` 长度前缀（兼容旧 `\n` 格式，防 id 含换行损坏）。鸿蒙 RDB 以 TEXT 逐行存储，**无需长度前缀即可天然容纳换行**；但为跨端迁移兼容，`services/store/RdbDatabase` 导入安卓备份时须能解析该前缀格式——列为契约，H1 实现迁移函数。
- **URI 编码**：所有 query 参数统一 `encodeURIComponent`，与安卓 `URLEncoder.encode(..., UTF-8)` 对齐。

---

## 三、网络协议契约

> 复用原则：`OnlineMusicApi.ets`（Subsonic）、`FnosApi.ets`（FNOS）已有骨架**保留并补齐**，不重写协议语义；改动只增不改字段，避免破坏与安卓服务端/服务端验签的一致性。

### 3.1 Subsonic（`services/net/SubsonicClient.ets` ← 复用 `OnlineMusicApi.ets`）

| 项 | 契约 |
|---|---|
| 请求 | `GET {base}/rest/{view}.view?u&p&v&c&f=json&...` |
| view | `ping` / `search3` / `stream` / `getCoverArt` / `getMusicDirectory`（**新增**，供 SRC-07 listRoot/分页扫描） |
| 鉴权 | 明文 `u/p`（Subsonic 协议允许，需 HTTPS）；与安卓一致 |
| 响应 | `subsonic-response` 包络：`status: ok\|failed`、`error:{code,message}`、`searchResult3.song[]` |
| 歌曲映射 | `uri = streamUrl(id)`、`durationMs = duration*1000`、`artworkUri = coverUrl(coverArt ?? parent)`；音质字段填 0（与安卓一致） |
| 错误码 | 10/20/30/40/50/60/70/80 → 中文文案（见 `error-and-analytics.md`）；已在 `describeError()` 实现，保留 |
| 复用/新增 | **复用** ping/testConnection/search3/streamUrl/coverUrl/describeError；**新增** getMusicDirectory 分页扫描与 listRoot 编排、`expectPartialContent` 206 校验工具 |

### 3.2 FNOS 飞牛音乐（`services/net/FnosClient.ets` ← 复用 `FnosApi.ets`）

| 项 | 契约 |
|---|---|
| 地址解析 | `resolveFnosEndpoint()`：局域网 `IP:5666` / FN ID→`*.5ddd.com` / Connect 域名 / 自定义域名，去尾 `/music`——**已实现，保留** |
| 签名 | `authx = nonce&timestamp&sign`，`sign = MD5(SALT + path + nonce + timestamp + payloadHash + CLIENT_KEY)`；GET 用 canonicalQuery（解码后按 key 排序）、POST 用 body；`X-Music-API:v1`。**已实现，保留；SALT/CLIENT_KEY 是跨端共享密钥，改动必须双端同步变更单** |
| 登录 | `POST /music/api/v1/user/password-login`，`password=SHA256(明文)`、`deviceId=stableUuid(baseUrl\|username)`（对齐安卓 UUID v3）；token 仅内存（`FnosSession`），**已实现** |
| 中继 | Connect 域名加 `Cookie: mode=relay; music-token=...`；**重定向保护**：跨主机 302 一律拒绝（防内网凭证泄露）——**已实现，保留** |
| 曲目分页 | `GET /track/list?page&size` → `data.list[] + data.total`；字段兼容多版本（guid/title/artists/album/coverId/duration/size）——**已实现** |
| 封面 | `GET /static/cover?coverId&size` → `ArrayBuffer`（带签名），写沙箱再交 Image——**已实现** |
| 流地址 | `streamUrl(guid)` 生成 URL，但**缺 authx/Cookie 头，AVPlayer 不可直接播放**；`streamHeaders(guid,token)` 供代理/自定义数据源使用；`streamLength(guid)` 用 `Range: bytes=0-0` 探测总长并校验 206——**已实现** |
| 错误码 | HTTP 401/403、业务 code 120001→`FnosAuthException`（重新登录）；HTML 校验页→引导完成设备校验。已在 `callJson`/`probe` 实现，保留 |
| 复用/新增 | **复用全部已实现逻辑**；**新增**：签名流本地代理（§6.1）、token 失效自动重登后的队列恢复、`coverId` 去重与总数统计（SRC-06 接入曲库） |

### 3.3 WebDAV（`services/net/WebDavClient.ets`，新增）

| 项 | 契约 |
|---|---|
| 枚举 | `PROPFIND {base}/{path}`、`Depth: 1`，解析 `multistatus → response[].href + propstat.prop.resourcetype` 递归列目录；与安卓 `WebDavBrowser` 语义一致 |
| 读取 | `GET` + `Range: bytes=start-end`；响应 206 + `Content-Range` 校验（`requirePartialContent` 等效） |
| 鉴权 | Basic（用户名/密码，凭据来自 HUKS 解密）；可选 HTTPS |
| 错误码 | 401/403→凭据错误；207 但 XML 解析失败→「目录结构异常」；404→「路径不存在」（见错误码表） |
| 落地 | 基于 `@ohos.net.http`（自定义 method `PROPFIND` 需 DevEco 验证是否支持；不支持则用原始 socket 构造请求）——**待 DevEco 验证** |

### 3.4 SMB/CIFS（`services/net/SmbClient.ets`，新增 — Q-03）

| 项 | 契约 |
|---|---|
| 能力 | 安卓用 `smbj` 递归列共享/目录/文件 + 凭据连接 + 流读取；鸿蒙**无 smbj 直接对应** |
| 路径 A（推荐评估） | 纯 ArkTS 实现 SMB2 最小子集：`NEGOTIATE → SESSION_SETUP(NTLM) → TREE_CONNECT → CREATE(目录/文件) → QUERY_DIRECTORY → READ → CLOSE`，仅需枚举与流式读，不需要写入/锁。**工作量大，需 DevEco 验证 socket/TCP 权限** |
| 路径 B（保底） | 通过 WebDAV/HTTP 网关或 NAS 自带 HTTP 服务间接访问；若无网关则无法等效 → **需产品决策** |
| 契约裁定 | 对外暴露 `SmbBrowser` 接口（listShares/listDirectory/openReadStream）与安卓 `SmbBrowser` 签名一致；H1 先写接口 + Mock 实现（不阻塞其他模块），真实实现待 Q-03 用户拍板路径后开工 |

### 3.5 在线音源（咪咕/酷我 ← 复用 `services/online/*`）

| 项 | 契约 |
|---|---|
| 插件接口 | `SearchSource { key; search(keyword); resolveUrl(track); lyric(target) }`——**已实现**，`register()` 扩展点已在 |
| 阶段1 | 咪咕（`MiguSource`）+ 酷我（`KuwoSource`）， crypto 在 `MiguCipher`/`KuwoCipher`——**已实现** |
| 编排 | 并发搜索 + 单源 35s 超时 + 去重 + 音质分层 + 来源轮转（`arrangeOnlineResults`）——**已实现（UI-12）** |
| 合规 | 只访问公开接口、不携带用户 Cookie、不绕过付费墙、不内置商业非官方接口；受限曲目 `restricted=true` 弱化——**已声明，保留** |
| 待补（UI-13） | 输入停顿 250ms、30s 重复搜索缓存（上限 12）、渐进上屏、异常兜底保流存活、切词取消旧请求、搜索历史去重置顶（上限 20） |
| 待补（LYRIC-14） | 统一 `lyricUrl/streamUrl` 契约（baseUrl + `/api/lyric`、`/api/stream` + token），搜索源 token 映射落 RDB 而非内存 |
| Q-07 技术结论 | 插件架构**支持扩展到安卓八大源 + MusicDL 而无需重构**；阶段1 开两源是范围/合规问题（**需用户确认**），非架构阻塞 |

### 3.6 协议复用总表

| 契约 | 复用现有 | 需新增 | 待验证 |
|---|---|---|---|
| Subsonic | ping/search3/stream/cover/错误码 | getMusicDirectory 分页、206 校验 | 无 |
| FNOS | 地址解析/签名/登录/中继保护/分页/封面/流头 | 本地代理、接入曲库去重 | 代理可用、真机验签 |
| WebDAV | — | PROPFIND 枚举、Range | 自定义 method 支持 |
| SMB | — | SmbBrowser 接口 + 实现 | 路径 A 可行性（Q-03） |
| 在线音源 | 两源 + 编排 | UI-13 编排、token 落库 | 无（阶段1） |

---

## 四、状态管理方案（V1/V2 选型）

### 4.1 现状问题
`Index.ets` 用 `@State` 复制 `isPlaying/positionMs/durationMs`，再以 `setInterval(300ms)` 轮询 `playbackService.state.*`。这是**拉模式反模式**：刷新不及时（歌词 100ms 要求达不到）、实例多份状态易漂移、UI 直接写内核 state 破坏单向数据流。

### 4.2 选型裁决：**首选 V2**（@ObservedV2 + @Trace + @ComponentV2），保留 V1 回退预案

| 维度 | V1（@Observed/@ObjectLink/@State） | V2（@ObservedV2/@Trace/@ComponentV2） | 裁决 |
|---|---|---|---|
| 细粒度更新 | 对象级 | 字段级（@Trace），歌词/进度高频更新更省 | V2 优 |
| 跨页面共享 | AppStorage + @StorageLink | AppStorageV2 + @Monitor | V2 优 |
| 单向数据流 | 需手工约束 | @Param 只读 + @Event 回调天然单向 | V2 优 |
| API 12 成熟度 | 稳定 | 以当前稳定版为准，**待 DevEco 验证 V2 在目标 SDK 正式可用** | 验证项 |

- **决策**：新代码统一 V2；PlaybackStore 用 `@ObservedV2 class` + `@Trace` 字段；组件用 `@ComponentV2`；跨页用 `AppStorageV2.connect` + `@Monitor` 监听派生状态。
- **回退预案**：若 DevEco 验证 V2 在目标 SDK 不可用，全量回退 V1（`@Observed` + `@ObjectLink` + `AppStorage`/`@StorageLink` + `@Watch`），**契约不变、仅装饰器替换**——因此本文的模型/Store 接口设计与装饰器解耦。

### 4.3 跨页面播放状态共享（替换 setInterval）

```
AVPlayer 回调(timeUpdate/stateChange)  ──push──▶  PlaybackCore
        ──唯一写入──▶  PlaybackStore(@ObservedV2, @Trace: song/isPlaying/positionMs/durationMs/queue/repeat/shuffle/currentId)
        ──AppStorageV2.connect──▶  所有页面 @ComponentV2 直接读取 @Trace 字段（字段变更自动刷新，无需轮询）
UI 事件(play/pause/next/seek/...)  ──intent──▶  PlaybackStore 方法  ──命令──▶  PlaybackController → PlaybackCore
```
- 歌词位置流（PLAY-15，100ms）：由 `PlaybackCore` 的 `timeUpdate` 直接驱动 `@Trace positionMs`，`@Monitor` 触发 LrcView 高亮；**取消 300ms 轮询**。
- `PlaybackStore` 全局单例，替代安卓 `PlaybackController` 的"控制层"角色；`pendingActions`（PLAY-14）等效为 Store 内的**本地命令缓冲队列**：内核未就绪时入队，就绪后 flush（见 §6.4）。

---

## 五、关键技术方案（选型理由 + 待验证点）

### 5.1 FNOS 签名流播放（Q-02 / SRC-18 / PLAY-01）— 选本地代理

- **问题**：`AVPlayer.url` 只能设地址，无法注入 `authx` 头与 `music-token` Cookie；FNOS 流必须带签名头，且需 206/重定向保护。
- **方案（推荐）**：`services/net/LocalStreamProxy.ets` 在应用沙箱内起本机 HTTP 服务（127.0.0.1:随机端口）：
  1. `AVPlayer.url = http://127.0.0.1:{port}/stream?guid=...`；
  2. 代理收到请求 → 调 `FnosClient.streamHeaders()` 注入签名头/Cookie → 向上游发 `Range` 请求 → 校验 206/`Content-Range` → 转发字节流给 AVPlayer；
  3. 跨主机 302 一律拒绝（复用 FnosApi 的重定向保护逻辑）；
  4. 生命周期随播放启停，退出释放端口。
- **备选**：若 DevEco 提供自定义数据源/带 header 的播放接口，优先用原生（省一层代理）——**待验证**。
- **待 DevEco 编译/真机验证**：本机 socket server 权限与稳定性、AVPlayer 指向 localhost 的播放、Range 透传与拖动进度、代理与后台保活共存。
- **理由**：不改服务端协议、与安卓 `NasDataSource`（自定义 DataSource 注入头）语义等效，且无需 root/系统签名。

### 5.2 音效链（Q-01 / FX-05/06/07/09）— 配置层全对齐 + DSP 分档

- **分层裁决**：
  - **配置层（FX-01/02/03/04/08/10，不阻塞 H1）**：模式三态、8 模块 bitmask、12+6 预设、10 段 EQ 序列化、有效性抽象、设置页——全部为纯模型/UI/持久化，**100% 对齐安卓**，H1 按 §2.8 契约实现。
  - **DSP 处理层（FX-05/06/09，需封装 + 待验证）**：安卓 `audiofx` 六类效果器在鸿蒙**无同名公开 API**。定义 `AudioEffectEngine` 抽象：`attach(sessionId|等效句柄, state)` / `apply(state)` / `release()` / `availability`。三档实现：
    1. `NoopEffectEngine`（默认保底）：配置保留、不处理音频，保证播放不受影响；
    2. `ArktsDspEffectEngine`：基于 `@ohos.multimedia.audio` 的音频数据回调做自研 biquad EQ / 低音 / 限幅（需放弃 AVPlayer 自带解码、改用 AudioRenderer + 自行解码，代价大）——**待验证可行性**；
    3. `NativeDspEffectEngine`：C++/OHAudio 原生链（还原度最高，工程量最大）——**待验证 + 需产品决策**。
- **FX-06 输出设备检测**：用 `@ohos.multimedia.audio` 的设备变更监听等效安卓 `AudioManager.getDevices`，外放重映射策略（`speakerEqRemap`）作为纯算法移植（安卓已有，逻辑可复用）——待验证监听可用。
- **FX-07 V4A 检测（Q-08）**：鸿蒙生态无 ViPER4Android，安卓该检测是为"避免双重叠加"；鸿蒙建议**裁剪该提示**（无意义），UI 隐藏相关项；若产品坚持保留，改为固定文案「本平台不支持外部 V4A 检测」。**需用户确认**（Q-08）。
- **FX-09 实时提交**：安卓靠 `setAudioSessionId` 绑定 EffectChain；鸿蒙等效为 `PlaybackCore` 在播放句柄就绪时调用 `AudioEffectEngine.attach()`，调参时 `apply()`——抽象已定义，具体句柄语义待验证。
- **理由**：把"平台差异最大的 DSP 层"隔离在单一抽象后，H1 可先交付配置完整 + Noop 保底（满足"设置可用、播放不受影响"），DSP 还原度作为独立可插拔增强，避免阻塞 P0 其他模块。
- **待 DevEco 编译/真机验证**：AudioRenderer 音频回调实时 DSP 可行性、句柄绑定语义、设备变更监听、Noop 之外各档的实际听感与性能。

### 5.3 AVSession / 通知栏锁屏（Q-05 / PLAY-12 / CAR）

- **方案**：用 `@ohos.multimedia.avsession` 创建 `AVSession`（audio 类型），`setAVMetadata`（标题/艺人含来源标识，对齐安卓 `toMediaItem` 的 displayArtist）、`setAVPlaybackState`（播放状态/进度）、`activate()` 后由系统生成锁屏与通知栏控制；注册 `on('play'|'pause'|'next'|'prev'|'seek'|'playNext')` 命令回调 → 转发到 `PlaybackController`。点击通知打开播放页用 `wantAgent`（骨架已有雏形）。
- **能力差异**：安卓 `MediaSession` 通知栏可自定义动作/样式；鸿蒙 AVSession 由系统统一渲染，自定义程度低——差异登记为「可接受（系统等效）」，验收以"可见曲目信息 + 播放/暂停/上下曲/seek + 点击打开播放页"为准（对齐 AC-PLAY-12）。
- **待 DevEco 编译/真机验证**：AVSession 创建/激活、命令回调、锁屏展示、后台与持续任务共存。

### 5.4 控制层异步连接 / pendingActions（Q-06 / PLAY-14）

- **问题**：安卓 `MediaController` 异步连 `MediaSessionService`，未连上时操作入 `pendingActions`；鸿蒙单进程无此 C/S 模型。
- **方案**：等效为 `PlaybackStore` 内的**命令缓冲**：`enqueue(intent)`，若 `PlaybackCore.ready=false` 则入队；内核就绪后 `flush()` 顺序执行。UI 始终只调 Store，不感知内核是否就绪。语义与 `pendingActions` 一致（连接后执行、不丢操作）。
- **理由**：单进程下无需 IPC，命令缓冲既满足"未就绪不丢操作"又简化架构；差异登记为「需封装（以 Store 缓冲等效）」。
- **待验证**：内核就绪事件时序、缓冲 flush 与断点恢复的竞态。

### 5.5 后台保活 / WakeLock（PLAY-04 / PLAY-01）

- **方案**：复用骨架 `backgroundTaskManager.startBackgroundRunning(..., BackgroundMode.AUDIO, wantAgent)` 等效安卓 WakeLock + 前台服务；`stopBackgroundRunning` 在停止/退出时调用；配合 AVSession 使系统识别为媒体播放。
- **差异**：安卓 WakeLock 防 CPU 休眠；鸿蒙靠持续任务 + 音频焦点，机制不同但目标一致（切后台继续播）——登记「需封装（持续任务等效）」。
- **待验证（硬约束）**：真机切后台/锁屏保活、厂商省电策略、持续任务弹窗与权限（KEEP_BACKGROUND_RUNNING 已在 module.json5 声明）。

### 5.6 音频焦点 / 耳机拔出 / 系统事件（Q-09 / PLAY-02/03/16/19）

| 能力 | 安卓 | 鸿蒙等效 | 待验证 |
|---|---|---|---|
| 音频焦点（PLAY-02） | `AudioManager.requestAudioFocus` + 监听抢占 | `@ohos.multimedia.audio` 焦点请求/监听，抢占时 pause | 焦点 API 行为 |
| 耳机拔出（PLAY-03） | 广播监听 | 音频设备变更监听（`deviceChange`），类型为有线/蓝牙且从有到无 → pause | 事件可用性与类型判定 |
| 音量读写（PLAY-16） | MediaController.setVolume | `AVPlayer.setVolume` 或系统音量管理 | API 归属（应用音量 vs 系统音量） |
| 睡眠定时（PLAY-19） | `countDownTimer` | `setTimeout`/计时器 + 到点判断 `isPlaying`（**严格避免安卓"误开始播放"缺陷**） | 后台计时精度 |

> 裁决：均为「需封装」+「待验证」，不阻塞 H1（先按接口写，真机回调在 Q1 阶段验证）。

### 5.7 文件访问授权（Q-04 / SRC-03 / SEC-03）

- **SRC-03 SAF 添加文件夹**：鸿蒙无 SAF 目录树授权模型；等效为系统文件选择器（`@ohos.file.picker` 的 `DocumentViewPicker.select`）拿到目录 URI 并**持久化授权**（`persistPermission`），递归读取该目录下音频纳入曲库——「需封装」，待验证持久化授权有效期。
- **SEC-03 删除授权**：安卓走 MediaStore 删除授权；鸿蒙等效为：沙箱内 `fileAccess`/`fs.unlink`，媒体库内经 `mediaLibrary` 删除并申请相应权限；被拒时提示"去设置"——「需封装」，待验证删除权限模型。

---

## 六、数据持久化映射

| 安卓 | 鸿蒙 | 落地方案 | 对齐状态 |
|---|---|---|---|
| Room `songs` | `RdbDatabase.songs` | `@ohos.data.relationalStore`，字段同 §2.1（含 addedAt） | 新增，契约已定 |
| Room `playlists` / `playlist_songs` | `RdbDatabase.playlists` / `playlist_songs` | 表结构与联合主键同安卓 | 新增 |
| Room `nas_sources` | preferences `nas_sources_v1`（现状）→ 可保留 | 音源数量少，preferences JSON 足够；密码字段存 HUKS 密文 | 已实现，保留 |
| 播放历史 | `RdbDatabase.play_history` | 由 PlaybackCore 写入 | 新增 |
| 下载任务 | `RdbDatabase.download_tasks` | 断点续传进度落库 | 新增 |
| DataStore `nasmusic_settings`（SettingsState） | preferences `nasmusic_settings` | 逐字段映射 + 一次性迁移标记（EFFECT_ENHANCED_V348 等） | 新增（现状仅音源） |
| SharedPreferences `playback_state`（SavedPlayback） | preferences `playback_state` | ids/index/position/repeat/shuffle/currentId；含 id 含换行兼容 | 新增（PLAY-09/10/11） |
| Keystore（密码 AES-GCM） | **HUKS**（`HuksCredentialCipher`，AES-256/CBC/PKCS7，TEE 持久化） | 已实现；密文格式 `base64(iv):base64(cipher)` | 已实现，保留 |
| 歌词私有目录 / 封面缓存 | 应用沙箱 `filesDir` + `RdbDatabase` 索引 | 冷却/缓存策略落内存 + 索引落库 | 新增 |

> 迁移契约：鸿蒙导入安卓备份时，须解析 `nasmusic_ids_v1:` 长度前缀格式与 `passwordEnc` 字段命名；反向导出按安卓格式写。写进变更单受控。

---

## 七、G1 闸门结论（摘要，详见 03-双端差异对照表）

- **架构分层、数据模型、网络协议、状态管理、持久化**：已定稿，H1 可按契约开工。
- **不阻塞 H1**：125/131 点契约明确（96 可接受 + 29 需封装；含 12 个等效点中除 SMB 路径、DSP 还原度外的保底方案）；余 6 点需用户拍板但接口/Mock 可先行。
- **需用户拍板才能动（不阻塞其他模块先行）**：Q-03 SMB 实现路径（成本）、Q-07 在线音源范围（合规/预期）、Q-08 V4A 裁剪、Q-11 bundleName/图标、Q-13 验收口径。
- **需 DevEco 验证（不阻塞静态实现，阻塞真机验收）**：Q-01 DSP 层、Q-02 代理、Q-05 AVSession、Q-09 系统事件、WebDAV method、后台保活等——**全部标注「待 DevEco 编译/真机验证」，无人可声称已验证**。
