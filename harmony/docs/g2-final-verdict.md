# NasMusic 鸿蒙端 · 收尾批最终静态层复算与关单判定（Q1 严复测）

> 角色：严复测（Q1）· 派工：团长陆衡之「派Q1最终静态层复算」· 定位：**汇编交付的最后一份 QA 依据**
> 取样：**2026-12-22 08:00**（`harmony/entry/src/main/ets/**/*.ets` **76 个文件**，收尾批新增 7 / 改造 13；`docs/h1-final-batch-self-test.md` 08:01）
> 基准：`docs/test-matrix.md`（92 用例 / 12 DC / 冒烟 16 / RT-01~15 / 8.2 三级判定）、`docs/g2-final-report.md`（07:41 取样 §7.4 七条条件）、`docs/prd.md`（67 AC）、`docs/03-双端差异对照表.md`、CC-01/CC-02、`docs/00-versions.md`
> 冻结基线：**安卓最终版 + 三事实源 + CC-01 + CC-02**；07:41 及更早快照结论**不外推**，全部重新取样。

---

## 〇、纪律与快照声明

| 约束 | 落实 |
|---|---|
| 无 DevEco / 真机 / 真实 NAS | **只做静态源码核对 + 工具检索回归抽查**；未编译、未跑 Hypium、未连真机/NAS，**不声称已编译或真机验证** |
| 每条"通过"须附证据 | 全部结论附 `文件:行号`；无实现证据一律不判通过 |
| 不改码/不改契约/不改矩阵 | 本轮只读源码与文档；未修改任何 `.ets`、契约、PRD、差异表、矩阵 |
| 被拒区段 | 安卓 `data/NasRepository.kt` 全篇、`ui/ViewModels.kt` 901–1400 未读取/未推断/未绕过（R-02 边界保留） |
| 缺陷双端同编号 | `BUG-20261221-1NN`；偶现须给出现条件与复现率，不直接关单 |
| 版本基线 | 不写死版本；兼容范围以 `docs/00-versions.md` 为准 |
| 快照有效性 | 结论仅对 08:00 取样成立；源码或基线再变更须重新取样复算 |

**本轮方法**：①按 H1 自测报告给的行号逐条核源码（"注释改了逻辑没改"专项）；②对 40 条静态用例关键证据做 20 点回归抽查（全部命中，见 §2.3）；③重算 8.2 五项条件；④核交付遗留项 8 类的源码证据。

---

## 一、5 条必修缺陷复测结论

| 编号 | 严重度 | 复测结论 | 证据（文件:行号） | 真机挂靠 |
|---|---|---|---|---|
| BUG-20261221-110 | 中 | **关闭（静态层）** | `entryability/EntryAbility.ets:54-63`：`await rdbDatabase.init(context)` **已纳入 `bootstrap()` 的 await 链**，catch 给 `playbackStore.setErrorMessage(messageFor(ErrorCodes.SCAN_ABNORMAL))` 中文文案，不静默继续；顺序为 `:57` init → `:72` `await appSettingsStore.intentLoad()` → `:74` `await libraryStore.intentLoad()` → `:76-81` `rescanPersisted()` try/catch → 内核/AVSession → `:100-107` `restorePlayback` 加 try/catch 兜底日志。`services/store/RdbDatabase.ets:179-197` `init()` 内 `await getRdbStore` 后才建表、`requireStore()` 抛错语义未变，故 `:57` 与 `:74`/`:102` 之间**已有 happens-before 保证**；`playback/PlaybackController.ets:139-150` restorePlayback 仍无内建 catch，但已被 `:100-107` 外层兜底 | RT-01 / RT-07（初始化耗时与失败恢复行为） |
| BUG-20261221-111 | 中 | **关闭（静态层）** | `repository/LyricsRepository.ets:80` `ONLINE_LYRICS_DELAY_MS = 600`；`:83-85` `generation` 切歌令牌 + `delayTimer`；`:94-116` `onSongChanged()` 先 `generation++` + `cancelPending()`，本地文本 `this.load(song, false)` 即时且 `allowOnline=false` 不发网络请求，`isNetworkSong(song)` 为真时 `setTimeout(..., 600)` 延后 `this.load(song, true)`；`:118-123` `cancelPending()` 清定时器；`:126-129` `dispose()` 自增 generation；`:135-143` `load()` 在 await 前后核 `token !== this.generation` 直接返回 null（旧任务不得回写 UI）；`:112-114` 失败仅 warn 且不落永久跳过标记 → TC-LYRIC-16-B 保持；`:52-72` `loadByToken` 仍 GET 全文无 Range → TC-LYRIC-17-B 保持。**TC-LYRIC-16-A 静态部分由「不通过」转「通过」** | RT-09（600ms 让路的实际效果） |
| BUG-20261221-112 | 低 | **关闭（静态层）** | `common/PageState.ets:14` `enum PageState`（CONTENT/EMPTY/LOADING/FAILED/OFFLINE/PERMISSION_DENIED）、`:58-71` `resolvePageState` 优先级、`:81-83` **`shouldKeepCached()` 无网有缓存→保留**、`:86-88` `allowOnlineAction`、`:91-100` `stateMessage` 统一中文文案；`services/NetworkMonitor.ets:32-35` `netLost` 只翻 `online` 标志、**不清空列表/重扫/清缓存**，`:51-58` `refresh()` 失败保留当前值；`components/StatePlaceholder.ets:10` V2 占位视图（加载/失败+重试/去设置/空态引导，不覆盖内容列表）；`components/GlobalStateBanner.ets:14,24-40` 逐页统一挂载与优先级。**11 个页面全部**出现 `GlobalStateBanner`/`StatePlaceholder`/`resolvePageState`/`networkMonitor` 引用（工具检索 11/11 命中）。**两个原缺失态已补齐**：`pages/SourceSettings.ets:61-84` `onBackPress(): boolean` + `dirty` 未保存二次确认（「放弃修改」→ `dirty=false` + `router.back()`）；`pages/Index.ets:66-90` 主 Tab 返回键退出二次确认。**XC-03 静态部分由「不通过」转「通过」** | RT-02 / RT-14（六态真机表现） |
| BUG-20261221-113 | 中 | **关闭（静态层）** | `services/DocumentFolderPicker.ets:145-177` `grantAndScan()`：`:152` `new picker.DocumentViewPicker(context)`、`:156` `options.selectMode = picker.DocumentSelectMode.FOLDER`（选目录，等效 SAF `ACTION_OPEN_DOCUMENT_TREE`）、`:167` `await fileShare.persistPermission([policy])`、`:168` `await saveGrant()`（`:179-186` `await store.put` 后 **`await store.flush()` 才返回**，对齐 CC-01 第二节 / 安卓 BUG-01）、`:169` `scanGrantedFolder()`；`:209-236` 递归读音频 + `rdbDatabase.putSongs()` 稳定 id upsert（不删已有曲目、不断收藏/歌单引用）；`:252-275` `walk()` `fileIo.listFileSync`/`statSync` 递归，`MAX_DEPTH=8`/`MAX_FILES=5000` 超限走 E-SCAN-002、单文件失败跳过给 E-SCAN-001（PRD 6.3 不整源替换）；`:126-140` `isPersisted()` 走 `checkPersistentPermission`；`:239-249` `rescanPersisted()` 重启复用；`:190-207` `revokeGrant()` 同样 `await flush()`；`:42-77` 长度前缀 uri 编解码容错。**界面一致双入口**：`pages/SourceSettings.ets:240-241`、`:349`、`pages/NasSourcesPage.ets:120-121,140`；启动接线 `EntryAbility.ets:70,76-81`（失败只记日志不拖垮 bootstrap）。**DC-01 能力等效 + 界面一致双条件静态满足** | RT-12（授权持久 + 递归读） |
| BUG-20261221-114 | 中 | **关闭（静态层）** | `services/SourceFileDeleter.ets:32` `enum DeleteScope { LIBRARY_ONLY, DELETE_SOURCE }`；`:110-129` `confirm()` 二次确认（取消/异常一律 false）；`:135-170` `deleteSongs()` 先 `dedupeRepository.removeFromLibrary(ids)` 只移库，`LIBRARY_ONLY` 直接回「源文件保留」，`DELETE_SOURCE` 在 `:172-181` `ensureDeletePermission()` 后才删源；`:183-197` `deleteOne()` 沙箱 `fileIo.unlinkSync` / 媒体库 `:199-222` `MediaAssetChangeRequest.deleteAssets`（等效 MediaStore 删除授权模型）；`:82-99` `requestMediaDeletePermission()` 仅在用户确认删源且需媒体库授权时申请一次（`:90` 已授权直接 true）；`:102-104` `openSettings()` 复用 `openAppSettings()`；被拒不反复弹系统框，回 `messageFor(ErrorCodes.PERM_DELETE)` 中文文案 + 去设置引导；`:50` `canDeleteSource()` 保证 NAS/ONLINE 曲目永不误删远端文件。接线 `pages/DedupePage.ets:85,90,62,142/144`、`pages/NasSourcesPage.ets:96-113`、`EntryAbility.ets:71`；权限声明 `entry/src/main/module.json5:36-44` 新增 `ohos.permission.WRITE_IMAGEVIDEO`(user_grant，仅删源时申请) + `resources/base/element/string.json:20` `write_imagevideo_reason`。**DC-12 双条件静态满足** | RT-15（删除授权模型） |

**汇总**：**5 条全部关闭（静态层）**，H1 给的修复证据逐条成立；未发现"注释改了逻辑没改"。其中 110 的 init 失败分支为「给中文文案后继续降级」（`EntryAbility.ets:58-63` 未 return/throw），静态层无致命后果（下游 `intentLoad` 吞异常回落、`restorePlayback` 有外层 catch），**真机 RT-01 需验证失败恢复行为**，作为观察项登记、不重开缺陷单。

---

## 二、静态层重算（原 38/40）

### 2.1 两条转通过

| 用例ID | 07:41 | **08:00** | 依据 |
|---|---|---|---|
| TC-LYRIC-16-A | 不通过（BUG-111） | **静态通过** | `repository/LyricsRepository.ets:80,94-116,135-143`（600ms 延后 + 切歌取消令牌） |
| XC-03 | 不通过（BUG-112） | **静态通过** | `common/PageState.ets:14,58,81,87,91` + `components/StatePlaceholder.ets:10` + `components/GlobalStateBanner.ets:14,24` + `services/NetworkMonitor.ets:32,51` + 11 页矩阵 + `SourceSettings.ets:61-84` / `Index.ets:66-90` |

### 2.2 最终口径

| 指标 | 07:41 | **08:00（最终）** |
|---|---|---|
| 纯静态 15 条（TC12+DC2+XC1） | 15/15 | **15/15 = 100%** |
| 组合用例静态部分 25 条（TC21+DC2+XC2） | 23/25 | **25/25 = 100%** |
| **静态层合计 40 条** | 38/40 = 95% | **40/40 = 100%** |
| **DC-01~12 静态层满足数** | 10 | **12/12**（DC-01→BUG-113、DC-12→BUG-114 关闭，双条件均有源码证据） |
| XC-01~03 静态层 | XC-03 不通过 | **3/3 通过** |
| 遗留高/致命缺陷 | 0 | **0**（5 条中/低缺陷全部关闭；R-06 已裁决不构成红线，见 §3） |
| **真机层未执行** | 77 项 / RT-01~15 全未执行 | **77 项 / RT-01~15 仍全未执行（收尾批未改变此事实）** |

### 2.3 40 条静态用例回归抽查（防"修新增改坏既有"）

对 20 个关键证据点做固定串回归检索，**全部命中、无丢失**：TC-SRC-15(`FnosApi.ets:5ddd.com`)、TC-SRC-17(`UrlNormalizer.ets:isAllowedScheme`)、TC-PLAY-20-B(`OnlinePlaybackResolver.ets:FALLBACK_NOISE`)、TC-PLAY-20b-B(:resolve failed silently)、TC-LYRIC-01(`PlayerUiStore.ets:offsetMs 叠加`)、TC-LYRIC-02(`LrcParser.ets:fromPlain`)、TC-LYRIC-16-B(`LyricsRepository.ets:retry allowed`)、TC-LYRIC-17-B(:isNetworkSong)、TC-DUP-01/04(`DedupeEngine.ets` 自测示例)、TC-DL-05(`PathSanitizer.ets:ILLEGAL_RE`)、TC-UI-13-B(`SearchStore.ets:DEBOUNCE_MS`)、DC-07(`AudioEffectEngine.ets:V4A_NOT_SUPPORTED_TEXT`)、DC-09(`OnlineSearchService.ets:register`)、XC-02(`ErrorMapper.ets:isSilent`)、TC-SRC-21-A(`NasScanner.ets:purgeSourceFromPlaylists`)、TC-PLAY-19-B(`PlaybackStore.ets:intentPause`)、TC-UI-13-A(`SearchStore.ets:CACHE_TTL_MS`)、TC-SEC-07(`LocalStreamProxy.ets:blocked cross-host redirect`)、XC-01(`ErrorMapper.ets:messageFor`)。另有 6 条首轮缺陷（101/102/103/104/105/106/107/108/109）证据文件 mtime 均早于收尾批，未被改动。

---

## 三、H1 口径订正确认、R-06 裁决状态

1. **口径订正已核对一致**：`docs/h1-third-batch-self-test.md:43-45` 已改为「上表 16/16 仅为**源码链路存在性走查闭环**，不是矩阵 8.3/8.4 的『用例通过』……执行方式含真机/真机+NAS/编译的 11 项仍按 RT-01~15 全部未执行；Q1 独立判定为『冒烟静态通过 5 / 需真机 11 / 不通过 0』。**交付与回传中不得表述为"冒烟全过"**」。与 `docs/g2-final-report.md` §5 判定**逐字口径一致**，`docs/h1-final-batch-self-test.md:148-153` §6 亦重申。
2. **冒烟集 16 条结论不变**：静态通过 5（TC-SRC-14、TC-PLAY-19-A/B、TC-LYRIC-01、XC-01）/ 需真机 11 / 不通过 0。收尾批清的是静态层缺陷，**未把任何真机项变成"已执行"**。
3. **R-06 合规裁决状态**：据 `docs/h1-final-batch-self-test.md:154-156` §6 转述**团长裁决**，`services/online/sources/KuwoSource.ets` 的 3 条第三方直链通道**不构成红线**（安卓最终版 Python/Kotlin 侧内置同类通道，鸿蒙 1:1 复刻），本批未改通道定义（该文件 mtime 仍 07:38）。披露前提保持：不新增安卓没有的通道、不带用户 Cookie、不绕付费墙、受限曲目 `restricted=true`。因此 **8.2 的「不对齐（阻断）」合规红线条件当前不成立**；仍须列入交付报告合规披露章节。

---

## 四、最终关单判定（严格按 test-matrix 8.2）

### 4.1 五项条件逐条对照

| 完全对齐条件 | 08:00 状态 | 是否满足 |
|---|---|---|
| ① 67 AC 派生用例全部执行且通过（静态层全过 + 真机层全过） | **静态层 40/40 全过**；真机层 **52 条纯真机用例 + 25 项组合真机部分 = 77 项判定全部未执行** | **否**（仅静态半边达成） |
| ② 12 等效点 DC-01~12 全部满足判定口径 | **静态层双条件 12/12 满足**；但 DC-01「重启后授权仍有效、递归读到音频」、DC-12「删除授权生效」等**真机层 10 项确认未执行**，判定口径含真机行为 | **否**（静态半边达成） |
| ③ 横切 XC-01~03 通过 | 静态层 3/3 通过；XC-01 真机文案抽检（RT-13）、XC-03 六态真机表现（RT-02/14）未执行 | **否**（静态半边达成） |
| ④ 无遗留高/致命缺陷（中危须有裁决与规避说明） | 5 条中/低缺陷全部关闭、R-06 已裁决不构成红线、**0 高 / 0 致命** | **是** |
| ⑤ P0 冒烟集 16 条全过 | 静态通过 5 / 需真机 11 / 不通过 0 | **否** |

### 4.2 三级判定结论

> **最终判定：部分对齐（不可交付）**
> 理由：①/②/③/⑤ 的真机半边全部未执行，符合 8.2「部分对齐」触发条件之一「真机项未完成但有静态结论」；同时 ⑤ 冒烟未全过。
> **不判「不对齐（阻断）」**：核心闭环（冒烟集）静态层 5 条通过、11 条为"未执行"而非"失败"，无失败证据；无致命缺陷；R-06 已裁决不构成合规红线。

### 4.3 本环境最高可判级数

- 本机无 DevEco / 真机 / 真实 NAS，RT-01~15 在本环境**永远无法执行**；按 8.2 条件 ①「真机层全过」与 ⑤，**本环境无论如何不能判「完全对齐」**。
- 本环境能达到的最高结论是：**「静态层 40/40 全通过 + DC 静态 12/12 满足 + XC 静态 3/3 通过 + 冒烟静态 5/5 通过 + 遗留高/致命缺陷 0」**，对应三级中的**部分对齐（不可交付）**。
- **静态层已达该环境的满分状态**；剩余的差距**全部在真机层**，不是代码缺陷层面的差距。

### 4.4 「宣布与安卓最终版一样」的可执行条件（复用 §7.4 七条，按收尾批结果更新）

1. **静态层保持不回退**：40/40、DC 12/12、XC 3/3、冒烟静态 5/5 已达成；源码或基线再变更须 Q1 重新取样复算并在 `test-matrix.md` 回填证据（8.4）。〔原第 1 条"清零 BUG-111/112/113/114"**已完成**〕
2. **BUG-110 真机定性**：静态已关闭；RT-01/RT-07 仍须确认 `await init` 串行链的实际初始化耗时与失败恢复行为；若出现偶现，给出现条件与 N 次中 M 次复现率，**不得按偶现直接关单**。
3. **R-06 合规披露**：团长已裁决不构成红线；交付报告合规披露章节列明"安卓最终版同类通道 1:1 复刻、不新增通道、不带 Cookie、不绕付费墙、受限曲目 restricted=true"，**保持 `KuwoSource.ets` 通道定义不再变更**。
4. **中危裁决/关闭已完成**：5 条中/低缺陷有关闭结论、无遗留高/致命；保持不新增高/致命缺陷。
5. **真机层全过**：用户在 DevEco + 真机 + 真实 NAS 环境执行 **RT-01~15 共 15 组全过**，覆盖 **77 项真机判定**，逐条留步骤、实际观察、日志/截图证据；优先 P0 5 组（RT-01 编译 / RT-07 播放记忆 10 轮 / RT-05 后台锁屏 / RT-03 四类音源扫描与收藏歌单保真 / RT-08 睡眠定时 10 轮）。
6. **冒烟 16 条全过**（含 11 条真机项）、**12 DC 真机层 10 项确认**、**XC-01/03 真机部分通过**、**DSP 还原度按 Q-01 由用户明确确认**（R-04 / RT-10）。
7. Q1 在 `test-matrix.md` 回填证据、复算通过率，**团长确认后进 G2 一次性交付**（8.4）。

---

## 五、交付报告必须披露的遗留项（8 类 · 均附源码/文档证据）

| # | 遗留项 | 状态与证据 | 归属 |
|---|---|---|---|
| 1 | **SDK 签名待验证** | 收尾批自测 `docs/h1-final-batch-self-test.md:134-146` §5 共 7 项：`picker.DocumentSelectMode.FOLDER` / `fileShare.PolicyInfo·checkPersistentPermission` / `photoAccessHelper.MediaAssetChangeRequest.deleteAssets` / `promptAction.ShowDialogSuccessResponse` / `abilityAccessCtrl.PermissionRequestResult` / `connection.createNetConnection` 回调 / `common.UIAbilityContext.terminateSelf`；另含第三批既有 V2 装饰器组合、WebDAV `POST + X-HTTP-Method-Override: PROPFIND`、socket SDK 差异、AVPlayer 焦点/耳机拔出回调 | **RT-01 编译 + RT-03/12/15 真机** |
| 2 | **Hypium 可执行用例未替代纯函数注释** | `core/DedupeEngine.ets:569`、`core/EqCodec.ets:244`、`core/LibraryFilter.ets:84`、`core/LrcParser.ets:128`、`common/PageState.ets:130` 等均为「纯函数自测示例（静态推演，供 Q1 写 Hypium 用例参考）」注释；全库 `.ets` 无 `describe(`/`it(`/`@ohos/hypium` 可执行断言；鸿蒙与安卓两端均无自动化测试源码 | 用户 DevEco 环境补 Hypium；静态层不因此判失败 |
| 3 | **DSP 还原度待用户确认** | `playback/AudioEffectEngine.ets:2-3,92-121`：`ArktsDspEffectEngine`/`NativeDspEffectEngine` 仅接口骨架未实装，接线仅 `noopEffectEngine`（`EntryAbility.ets:84`）；按 Q-01/R-04 分层裁决"配置层对齐、DSP 还原度待用户确认" | **RT-10 + 用户明确确认** |
| 4 | **封面取色未实装** | `repository/CoverFetcher.ets:5,53,89` 明示「标注待 DevEco 验证，默认 0（跟随主题色），不伪造取色结果」；`state/PlayerUiStore.ets:24-25,76-78` `artworkColor` 只留插槽；`pages/PlayerPage.ets:201` 回落 `0xFF1B1B2F`；`pages/SettingsPage.ets:67` 开关存在但无像素解码实现 | 待 DevEco/真机；不列功能阻断（按 ENH/R-04 同类处理） |
| 5 | **SMB2 NTLMv2 未完成** | `services/net/SmbClient.ets:5-6,226-227,247-259`：`SESSION_SETUP` 的 NTLM challenge-response 未完整实现，仅支持 anonymous/guest；凭据共享 `:250` 抛 `messageFor(ErrorCodes.CRED_CHALLENGE)` 中文提示，**不静默当空库**；`:387` guest 空 security buffer | **RT-03 真机抓包** |
| 6 | **R-06 合规披露** | 团长裁决不构成红线（见 §3）；交付报告须列明 3 条第三方直链通道与四条披露前提；`services/online/sources/KuwoSource.ets:3-5,34-63,161-190` | 交付报告合规章节 |
| 7 | **安卓 9 缺陷规避状态** | 最终：`已规避 8`（01/02/03/04/05/07/08/09，其中 01/04/08 挂 RT-07/03/08 真机确认）、**仍需复核 1**（BUG-06 歌词手势用整屏高度，`pages/PlayerPage.ets` 无窗口高度约束实现，RT-09/12）；另有 R-02 被拒区段覆盖边界须在交付总报告披露 | `g2-final-report.md` §6、RT-09/12 |
| 8 | **真机清单 P0 5 组** | **RT-01**（`hvigorw assembleHap` BUILD SUCCESSFUL）、**RT-07**（播到第 4 首 90 秒→杀进程→重开 10/10 恢复，含 3 次节流窗口内杀进程 + hilog 落盘日志）、**RT-05**（锁屏/后台 5 分钟 + 通知栏三控件 + 点击回播放页）、**RT-03**（SMB/WebDAV/FNOS/Subsonic 配源→扫描→断网/恢复→探测，收藏与歌单引用重扫后保留、全程无 Toast）、**RT-08**（睡眠定时已暂停场景 10 轮无反向起播）；全部**未执行** | `g2-final-report.md` §8（15 组：P0 5 / P1 7 / P2 3） |

---

## 六、编制声明与口径边界

- 本轮**只做静态源码核对 + 工具检索回归抽查**，未连接 DevEco / 真机 / NAS，未编译、未执行任何真机或 Hypium 用例，**不声称已编译或真机验证**。
- 每条"通过"附 `文件:行号`；无实现证据一律不判通过；5 条缺陷逐条核过 H1 给的行号，未发现注释与逻辑脱节。
- 未修改任何代码、契约、PRD、差异表或矩阵；`KuwoSource.ets` 通道定义按团长裁决未动。
- 本报告结论仅对 **2026-12-22 08:00 取样**成立；源码或基线变更须重新取样并复算。
- 遗留覆盖边界 R-02（安卓两处被拒区段）、R-04（DSP 还原度）、R-06（已裁决合规披露）按矩阵第九章与 CC-01/CC-02 处理，未由本报告擅自消解。
- **最终结论：部分对齐（不可交付）**；静态层已 40/40 满分，差距全部在真机层（77 项判定 + RT-01~15 15 组）。不得据「静态层 100%」「DC 12/12」「冒烟静态 5/5」「5 条缺陷关闭」对外称"鸿蒙端已与安卓最终版功能一样"。
- 前置报告：`docs/g2-final-report.md`（07:41 完整 G2 复核）、`docs/g2-static-audit.md`（历史快照留痕）；本报告为**汇编交付的最后一份 QA 依据**。
