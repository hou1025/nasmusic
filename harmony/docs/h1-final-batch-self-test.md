# H1 收尾批（静态层缺陷清零）自测报告 · 静态层

> 角色：何一多（H1）· 日期：2026-12-22 · 任务单：**收尾批（Phase 3 最后一批改动）**
> 契约版本：安卓最终版 + 三事实源 + CC-01（`04-团长裁决变更单.md`）+ CC-02（`05-变更单CC-02.md`）
> 派工依据：team-lead「派H1收尾批清零静态层缺陷」；缺陷证据 `docs/g2-final-report.md` §二、§四
> 验收基准：静态层 40/40、DC 12 点静态满足 12、XC-01~03 全过、6 个中/低缺陷有关闭结论；Q1 重新取样复算
> 纪律：本机**无 DevEco SDK / 真机 / 真实 NAS**，全部为**静态源码自查**；未编译、未执行 Hypium、未跑真机，
> **不声称已编译或真机验证**。不改契约文档，不改 `KuwoSource.ets` 通道定义（R-06 裁决）。

## 一、环境与范围

| 项 | 说明 |
|---|---|
| 环境 | Windows / 无 DevEco Studio、无 HarmonyOS SDK、无真机、无 NAS |
| 检查手段 | 源码静态走查 + 脚本核对（import 路径/符号/环、显式类型、`any`/`unknown`、V2 装饰器、编译验证标记、接线点调用数） |
| 工程规模 | `entry/src/main/ets/**/*.ets` **76** 个（收尾批新增 7 个、改造 13 个）；`main_pages.json` 仍为 11 页 |
| 新增文件 | `common/PageState.ets`、`services/NetworkMonitor.ets`、`services/AppSettingsNavigator.ets`、`services/DocumentFolderPicker.ets`、`services/SourceFileDeleter.ets`、`components/StatePlaceholder.ets`、`components/GlobalStateBanner.ets` |
| 版本口径 | 不写死版本号，以 `docs/00-versions.md` 为准 |

静态脚本核对结果：相对 import 路径缺失 **0**；具名 import 符号不存在 **0**；import 环 **0**（76 文件 / 293 边）；
`: any` / `: unknown` / `as any` / `as unknown` 命中 **0**；本批 20 个新增/改造文件**全部**带「待 DevEco 编译验证」标记；
本批文件局部常量无显式类型 **0**（`SourceFileDeleter.ets` 两处已补 `abilityAccessCtrl.PermissionRequestResult`
与 `promptAction.ShowDialogSuccessResponse`）；`{`/`}` 括号平衡 76/76 通过。
（`(`/`)` 计数差异来自注释文本，非语法错误，脚本已知误报。）

## 二、必修 5 条逐条修复结论

### 1. BUG-20261221-110（中）· RDB init 未 await，冷启动就绪竞态 → **已关闭（静态层）**

`entryability/EntryAbility.ets:53-60` 把 `rdbDatabase.init(context)` 纳入 `bootstrap()` 的 `await` 链，
try/catch 失败时给 `messageFor(ErrorCodes.SCAN_ABNORMAL)` 中文文案而非静默继续；
`:99-106` 给 `restorePlayback` 加 try/catch 兜底日志，`songsByIds` 失败不拖垮整个 bootstrap。
顺序保证：Context 注入 → `await rdbDatabase.init(context)`（内部 `await getRdbStore` 后才建表）
→ `await appSettingsStore.intentLoad()` → `await libraryStore.intentLoad()` → `rescanPersisted()`
→ 内核/AVSession → `await restorePlayback(...)`。静态可证 `requireStore()` 与 `songsByIds` 均在 init 完成后发生。
证据：`entryability/EntryAbility.ets:57,65-67,99-106`。剩余真机行为（初始化耗时/失败恢复）由 RT-01/RT-07 验证。

### 2. BUG-20261221-111（中）· 网络曲目在线歌词匹配缺 600ms 延后 → **已关闭（静态层）**

`repository/LyricsRepository.ets:80` 新增 `ONLINE_LYRICS_DELAY_MS = 600`；`:82-85` 新增
`generation` 切歌取消令牌与 `delayTimer`；`:94-116` `onSongChanged()` 分两路：
本地文本即时加载 `this.load(song, false)`（不发网络请求），`isNetworkSong(song)` 为真时用
`setTimeout(..., 600)` 延后 `this.load(song, true)`；`:118-123` `cancelPending()` 清定时器，
`:126-129` `dispose()` 自增 generation；`:135-155` `load()` 在 await 前后检查 `token !== this.generation`
直接返回 null，旧任务不得回写 UI。失败只写 warn 日志且不落「永久跳过」标记 → 下次可重试（TC-LYRIC-16-B 保持）；
网络曲目始终不发 Range 读内嵌标签（TC-LYRIC-17-B 保持）。
证据：`repository/LyricsRepository.ets:80,83-85,94-129,135-143`。
TC-LYRIC-16-A 静态部分预期由「不通过」转「通过」；实际 600ms 让路效果需真机 RT-09 定性。

### 3. BUG-20261221-112（低）· XC-03 六态逐页覆盖不全 → **已关闭（静态层）**

新增六态单一事实源与统一呈现组件：
- `common/PageState.ets:14` `enum PageState`（CONTENT/EMPTY/LOADING/FAILED/OFFLINE/PERMISSION_DENIED）；
  `:58` `resolvePageState()` 优先级；`:81` **`shouldKeepCached()` 无网且已有缓存 → 保留已缓存内容**；
  `:87` `allowOnlineAction()` 在线操作禁用；`:91` `stateMessage()` 用 ErrorMapper 统一中文文案。
- `components/StatePlaceholder.ets:10` V2 占位视图：加载指示、失败中文文案+重试、
  无网 `shouldKeepCached()` 副文案、权限被拒「去设置」按钮、空态引导按钮；**不覆盖页面内容列表**。
- `components/GlobalStateBanner.ets:14` 逐页统一挂载点（`:24` `viewOf()` 统一优先级）。
- `services/NetworkMonitor.ets:14` `@ObservedV2` + `:16` `@Trace online`；`:32` `netLost` 只翻标志，
  **绝不触发清空列表/重扫/清缓存**；`:58` `refresh()` 失败保留当前值。
- **「表单返回未保存二次确认」**：`pages/SourceSettings.ets:61-84` `onBackPress(): boolean` 拦截返回键，
  `dirty` 由 `:285,319,338` 的字段/Select/Toggle 变更置位，`:110` 编辑回填后复位、`:267` 保存成功后复位，
  确认框「放弃修改」→ `dirty=false` + `router.back()`；
  **「主 Tab 页返回键退出应用二次确认」**：`pages/Index.ets:66-90`。
- 逐页证据矩阵见第三节。

### 4. BUG-20261221-113（中）· DC-01 / SRC-03 `DocumentViewPicker + persistPermission` 无实现 → **已关闭（静态层）**

新增 `services/DocumentFolderPicker.ets`，完整等效链路：
`:145-177` `grantAndScan()` → `new picker.DocumentViewPicker(context)` + `:156` `DocumentSelectMode.FOLDER`
（选目录而非单文件，等效 SAF `ACTION_OPEN_DOCUMENT_TREE`）→ `:167` `fileShare.persistPermission([policy])`
→ `:168` `saveGrant()`（`:179-186` `await store.put` 后 **`await store.flush()` 完成才返回**，对齐 CC-01 第二节 / 安卓 BUG-01）
→ `:169` `scanGrantedFolder()`；
`:209-236` 递归读音频并 `rdbDatabase.putSongs()` 入库（稳定 id upsert，不删已有曲目、不断收藏/歌单引用）；
`:252-275` `walk()` 用 `fileIo.listFileSync` / `statSync` 递归，`MAX_DEPTH=8` / `MAX_FILES=5000` 超限走 E-SCAN-002 中文文案，
单文件 stat 失败跳过并给 E-SCAN-001 提示（PRD 6.3 保留上次曲库、不整源替换）；
`:126-140` `isPersisted()` 走 `checkPersistentPermission`；`:239-249` **`rescanPersisted()` 重启后复用已持久化授权**；
`:190-207` `revokeGrant()` 撤销授权同样 `await flush()`；
`:42-77` 长度前缀 uri 编解码（`encodeFolderUris`/`decodeFolderUris`），非法格式回落空数组不抛错。
接线：`pages/SourceSettings.ets:233-250,349`（本地音源表单内「选择本地目录并授权」入口）、
`pages/NasSourcesPage.ets:118-129,140`（音源管理页入口）、
`entryability/EntryAbility.ets:70,77-83`（Context 注入 + 启动时 `rescanPersisted()`，失败只记日志不拖垮 bootstrap）。
失败一律返回中文文案，不静默失败。SDK 签名与 URI 递归读的真机行为待 RT-12 验证。

### 5. BUG-20261221-114（中）· DC-12 / SEC-03 删除授权等效无实现 → **已关闭（静态层）**

新增 `services/SourceFileDeleter.ets`：
`:32` `enum DeleteScope { LIBRARY_ONLY, DELETE_SOURCE }`，对齐 DUP-08 两种选择；
`:110-129` `confirm()` 删除前**二次确认**（取消/异常一律 false）；
`:135-170` `deleteSongs()` 先 `dedupeRepository.removeFromLibrary(ids)` 只移库，
`LIBRARY_ONLY` 直接返回「源文件保留」；`DELETE_SOURCE` 在 `:172-181` `ensureDeletePermission()` 后才删源；
`:183-197` `deleteOne()` 沙箱内走 `fileIo.unlinkSync`，媒体库/授权 uri 走 `:199-222` `deleteMediaAsset()`
（`photoAccessHelper.MediaAssetChangeRequest.deleteAssets`，等效 MediaStore 删除授权模型）；
`:82-99` `requestMediaDeletePermission()` 仅在用户确认「删源」且 uri 需要媒体库授权时申请一次；
`:102` `openSettings()` 复用 `openAppSettings()`；被拒不反复弹系统框，回
`messageFor(ErrorCodes.PERM_DELETE)` 中文文案 + 「去设置」引导；
`:50` `canDeleteSource()` 保证 NAS/ONLINE 曲目永不被误删远端文件。
接线：`pages/DedupePage.ets:85`（二次确认）、`:142/144`（两组按钮走两种 scope）、`:62`（被拒态去设置）、
`pages/NasSourcesPage.ets:96-113`（移除音源二次确认）、
`entryability/EntryAbility.ets:71`（Context 注入）。
权限声明：`entry/src/main/module.json5` 新增 `ohos.permission.WRITE_IMAGEVIDEO`（user_grant，仅在删源时申请），
`resources/base/element/string.json` 补 `write_imagevideo_reason`；**最小权限声明 + 控制申请时机**红线保持。

## 三、XC-03 六态逐页证据矩阵（静态层可核）

| 页面 | 空态引导 | 加载 | 失败中文文案+重试 | 无网保留已缓存 | 权限被拒去设置 | 返回键 |
|---|---|---|---|---|---|---|
| `Index.ets` | `:289-291` 去添加音源 | `:253` 扫描中… | `:420` `stateView(FAILED)`+重试 | `:93,412` `globalStateView()` 保留 `libraryStore.songs` | `:276-278` StatePlaceholder + `openAppSettings` | `:66-90` 主 Tab 退出二次确认 |
| `SourceSettings.ets` | `:301` StatePlaceholder | `testing` 按钮态 | `:301` + `pageError` | `:148,301` `stateView(OFFLINE)` 表单不清空 | `:308` `openAppSettings` via StatePlaceholder | `:61-84` **表单未保存二次确认** |
| `SearchOverlay.ets` | `:58` 换关键词 | `:46` LOADING | `:46` FAILED+重试 | `:46` 保留三源结果、`:38` 禁用在线搜索/点播 | `GlobalStateBanner` 统一 | `:112` 返回上一级 |
| `NasSourcesPage.ets` | `:75` 空态文案 + `:145` | `:64` LOADING | `:64` + `pageError` | `:64,145` 保留 `sources`、`:88` 禁用探测/扫描 | `:155` `openAppSettings` | `:142` 返回上一级 |
| `DedupePage.ets` | `:34` 空态引导 | `:34` LOADING | `:34` FAILED+重试 | `:43` 保留 `groups` | `:36` PERMISSION_DENIED + 去设置 | `:101` 返回上一级 |
| `DownloadsPage.ets` | `:54` EMPTY+去搜索 | `:43` LOADING | `:43` FAILED+重试 | `:48` 保留 `tasks`、`:63` 禁用重试/下载 | `:91` StatePlaceholder | `:86` 返回上一级 |
| `PlaylistPage.ets` | `:39` `GlobalStateBanner` 空态引导 | 统一 | 统一+onRetry | `:39` 保留 `playlists` | 统一+`openAppSettings` | `:46` `router.back()` |
| `SettingsPage.ets` | 设置项恒存在 | 统一 | 统一+onRetry | `:56` 保留设置 | 统一+`openAppSettings` | `:59` `router.back()` |
| `PlayerPage.ets` | `:127` 无播放曲目引导 | 统一 | 统一 | `:127` 保留封面/歌词/播放状态 | 统一+`openAppSettings` | `:133` `router.back()` |
| `SoundEffectPage.ets` | 配置恒存在 | 统一 | 统一 | `:79` 不清空配置 | 统一+`openAppSettings` | `:83` `router.back()` |
| `AboutPage.ets` | 静态内容 | 统一 | 统一 | `:27` | 统一+`openAppSettings` | `:30` `router.back()` |

组件/服务层证据：`common/PageState.ets:14,58,81,87,91,111`、`components/StatePlaceholder.ets:10,31`、
`components/GlobalStateBanner.ets:14,24`、`services/NetworkMonitor.ets:14,16,32,51,60`、
`services/AppSettingsNavigator.ets:25`。**「无网保留已缓存」与「表单返回未保存二次确认」两个原缺失态已补齐。**

## 四、DC-01 / DC-12 双条件静态满足复核

| DC | 能力等效（源码证据） | 界面一致（源码证据） | 静态结论 |
|---|---|---|---|
| DC-01 (SRC-03) | `DocumentViewPicker.select(FOLDER)` + `persistPermission` + `checkPersistentPermission` + 递归 `listFileSync` 读音频 + `putSongs` 入库 + `rescanPersisted()` 重启复用 | 两个入口（`SourceSettings` 本地音源表单、`NasSourcesPage` 音源管理）+ 授权结果中文提示与失败引导 | **满足（真机 RT-12 待验）** |
| DC-12 (SEC-03) | `fileIo.unlinkSync` + `MediaAssetChangeRequest.deleteAssets` + `WRITE_IMAGEVIDEO` 运行时申请 + `DeleteScope` 两种选择 + 二次确认 | 被拒 `E-PERM-002` 中文文案 + 「去设置」按钮 + `openAppSettings` + 从设置返回 `onPageShow` 重检 | **满足（真机 RT-15 待验）** |

预期 Q1 复算：静态层 **38/40 → 40/40**（TC-LYRIC-16-A、XC-03 两条由不通过转通过）；
12 个 DC 静态满足 **10 → 12**；XC-01~03 全过。**本结论为 H1 静态走查预期，最终以 Q1 重新取样为准。**

## 五、静态自查风险与待 DevEco / 真机验证项（不声称通过）

1. `picker.DocumentSelectMode.FOLDER`、`fileShare.PolicyInfo/OperationMode.READ_MODE/checkPersistentPermission/revokePermission`
   与 `fileIo.listFileSync(uri)` 对授权 URI 的递归读，SDK 签名/行为需 DevEco 编译 + RT-12 真机核对。
2. `photoAccessHelper.FetchResult<PhotoAsset>` / `getAssets({fetchColumns,predicates})` /
   `MediaAssetChangeRequest.deleteAssets` 与 `WRITE_IMAGEVIDEO` 授权模型需 DevEco 编译 + RT-15 核对。
3. `promptAction.ShowDialogSuccessResponse`、`abilityAccessCtrl.PermissionRequestResult` 类型名按 API 12 标准写法，小版本差异待编译确认。
4. `connection.createNetConnection()` 的 `netAvailable/netLost/register/unregister` 回调签名与 `hasDefaultNet()` 需真机核对。
5. `common.UIAbilityContext.terminateSelf()` 与系统设置应用包名/Ability 名（`com.huawei.hmos.settings`）需真机核对。
6. `@ComponentV2` 上的 `onBackPress()`、组件字段初始化时 `getContext()`（与既有 `Index.ets` 同写法）、
   `@Event` 默认值与 `@Param` 默认值需 DevEco 编译确认。
7. 第三批既有真机待验项全部保留：V2 装饰器组合、WebDAV method override、SMB2 NTLMv2/签名、socket SDK 差异、
   AVPlayer 焦点/耳机拔出、DSP 还原度、DL-07 媒体库登记、通知冷启动参数、封面取色、Hypium 用例可执行断言。

## 六、口径边界（按 Q1 07:41 提醒纠正）

- 第三批自测报告「16/16 静态闭环」仅为**源码链路存在性走查闭环**，与矩阵 8.3/8.4 的「用例通过」口径不同；
  已在该报告第 43 行订正。Q1 独立判定为**冒烟静态通过 5 / 需真机 11 / 不通过 0**，**不得表述为「冒烟全过」**。
- 真机层 77 项判定、12 个 DC 真机层 10 项确认、RT-01~15 全部未执行；
  按 test-matrix 8.2，本环境最高结论仍是**部分对齐（不可交付）**，收尾批只清静态层，不改变关单级别。
- **R-06 合规披露项**：按团长裁决，`services/online/sources/KuwoSource.ets` 的 3 条第三方直链通道不构成红线
  （安卓最终版 Python/Kotlin 侧内置同类通道，鸿蒙 1:1 复刻），本批**未改通道定义**。披露前提保持：
  不新增安卓没有的通道、不带用户 Cookie、不绕付费墙、受限曲目 `restricted=true`。列入交付报告合规披露章节。

## 七、自主决策说明（契约未覆盖的技术细节）

1. **六态载体**：选择「`common/PageState.ets` 纯函数状态模型 + `StatePlaceholder` V2 组件 + `GlobalStateBanner` 逐页挂载」，
   而非每页各写一套 if/else，避免 XC-01 文案漂移；页面内容列表一律不因无网/失败被清空。
2. **网络监听**：`@ObservedV2` 单例 + `@Trace online`，V2 观察驱动、无轮询；默认 `online=true` 防冷启动误判挡住本地内容。
3. **授权 uri 持久化**：独立 preferences store `nasmusic_folder_grants`，长度前缀编码（复用 `SavedPlayback.encodeIds` 口径），
   不侵入 `SettingsStore` 的既有 key 空间；所有写入 `await flush()` 完成才返回。
4. **删除权限**：`WRITE_IMAGEVIDEO` 只在用户确认删源且 uri 属媒体库/授权目录时申请；沙箱内文件用 `fileIo.unlinkSync`
   不需额外权限，符合权限最小化；被拒不反复弹框而走「去设置」引导。
5. **DC-12 与 DUP-08 的边界**：`LIBRARY_ONLY` 保持既有「只移库不删源」契约不动，新增 `DELETE_SOURCE` 作为第二选择，
   不降低「与安卓最终版一样」的标准（团长裁决不走变更单改判定口径）。
6. **DC-01 扫描入库**：按稳定 id upsert、不删已有曲目，与 `NasScanner.applyScanResults` 的收藏保真口径一致；
   超限/单文件失败走中文提示，不整源替换（PRD 6.3）。
7. **`rescanPersisted()` 放 bootstrap**：在 `await libraryStore.intentLoad()` 之后、内核装配之前，且 try/catch 兜底，
   不影响 BUG-110 的 RDB init happens-before 保证。

## 八、签名打包说明（要点，待用户 DevEco 环境执行）

1. DevEco Studio 打开 `harmony/`，`hvigorw assembleHap`（或 Build → Build Hap）产出未签名 HAP；
2. AppGallery Connect 创建应用（bundleName 采用 CC-01 定稿 `com.nasmusic.harmony`）、生成证书与 p7b Profile，
   将证书/Profile/keystore 配到 `build-profile.json5` 的 signingConfigs；
3. 重新打签名 HAP；`module.json5` 现声明 INTERNET / READ_MEDIA(user_grant) / KEEP_BACKGROUND_RUNNING /
   WRITE_IMAGEVIDEO(user_grant) 最小权限；权限说明须覆盖新增的删除用途；
4. 上架材料清单：签名 HAP、应用图标与截图、隐私政策与权限说明、软件著作权、版本说明与分级信息；
5. 本批不代替用户提交审核、不注册账号、不承诺过审时间。
