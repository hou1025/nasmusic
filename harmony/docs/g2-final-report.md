# NasMusic 鸿蒙端 · 完整 G2 复核与关单判定（Q1 严复测）

> 角色：严复测（Q1）· 任务：Task #26 后半段「完整 G2 复核与关单判定」· 派工：团长陆衡之
> 取样：**2026-12-22 07:41**（`harmony/entry/src/main/ets/**/*.ets` 共 **69 个文件**；`docs/h1-third-batch-self-test.md` 07:41）
> 基准：`docs/test-matrix.md`（92 用例 / 12 DC / 冒烟 16 / RT-01~15 / 8.2 三级判定）、`docs/prd.md`（67 AC）、`docs/03-双端差异对照表.md`、CC-01/CC-02、`docs/spec/error-and-analytics.md`、`docs/00-versions.md`
> 冻结基线：**安卓最终版 + 三事实源 + CC-01 + CC-02**；本文不引用 07:31 及更早快照的旧结论，全部重新取样。
> 前置产物：`docs/g2-static-audit.md`（首轮与 07:28/07:31 取样留痕，第七节为历史记录）、`docs/h1-third-batch-self-test.md`（H1 自测）
> **收尾批复算与最终关单判定见 `docs/g2-final-verdict.md`（08:00 取样）；本报告 07:41 结论不外推。**

---

## 〇、纪律与快照声明

| 约束 | 落实 |
|---|---|
| 无 DevEco / 真机 / 真实 NAS | **只做静态源码核对 + Python 纯逻辑等价建模**；未编译、未跑 Hypium、未连真机/NAS，**不声称已编译或真机验证** |
| 每条"通过"须附证据 | 全部结论附 `文件:行号`；无实现证据一律不判通过 |
| 不改码/不改契约/不改矩阵 | 本轮只读源码与文档；新偏差登记缺陷单交团长裁决 |
| 被拒区段 | 安卓 `data/NasRepository.kt` 全篇、`ui/ViewModels.kt` 901–1400 未读取/未推断/未重建/未绕过（R-02 覆盖边界保留） |
| 缺陷双端同编号 | `BUG-20261221-1NN`；偶现须给出现条件与复现率，不直接关单 |
| 版本基线 | 不写死版本；以 `docs/00-versions.md` 为准 |
| 快照有效性 | 本轮取样时 H1 第三批已全量交付、`#19/#20/#21` 仍 `in_progress` 但源码 mtime 最晚 07:41；若源码再变动须重新取样复算 |

**纯逻辑建模**：Python 内存 SQLite 复刻 `RdbDatabase` 表结构与 `applyScanResults` / `onConnectivityFlip` 顺序语义，以及 `UrlNormalizer` 协议白名单纯函数；4 组（A 成功重扫集合不变 / B 重扫消失一首 / C 断连翻转 / D 四种协议输入）断言全通过，见 §2.6。**建模只证明"按该顺序语义执行会得到该结果"，不替代 DevEco 编译或真机 RDB 行为。**

---

## 一、6 条未关闭缺陷复测结论（逐条核 H1 修复证据）

| 编号 | 严重度 | 复测结论 | 证据（文件:行号） | 状态 |
|---|---|---|---|---|
| BUG-20261221-101 | 高 | **关闭（静态层）** | `entryability/EntryAbility.ets:96-102` `onBackground()` 调 `playbackLifecycle.flushOnBackground().catch(...)`；`:108-113` `onDestroy()` 调 `playbackLifecycle.beginShutdown(this.context)`，**已移除** `playbackService.release()`；`:70` `streamUriResolver.bindToController()`；`:63,65,73,77` setObserver / setEffectConfig / setCommandTarget / restorePlayback 均接线。全库固定串检索 `playbackLifecycle.` **4 处**（原 0）、`flushOnBackground(` 3 处、`beginShutdown(` 4 处、`bindToController(` 2 处。`playback/PlaybackLifecycle.ets:34-42`（退后台 await flush）、`:45-50`（幂等 beginShutdown）、`:57-75`（`runShutdown` 先 startKeepAlive → `await playbackController.shutdown(context)` → 释放代理/AVSession → stopKeepAlive）、`:78-97`（AUDIO 持续任务）、`:113-114`（模块级单例强持有 Promise）；`playback/PlaybackController.ets:376-379` `shutdown` 内 `await flushPendingSave()` 再 `await playbackCore.release()` | 已关闭（静态）；**真机行为待 RT-07**，另引出 BUG-110 |
| BUG-20261221-105 | 高 | **关闭（静态层）** | `repository/NasScanner.ets:274-306`：`:282` `songIdsBySourceId` 取旧快照 → `:283-286` 构造 newIds → `:288-292` `songsByIds(newIds)` 取旧 `isFavorite` 映射 → `:293-297` 合并后 `putSongs(merged)` upsert（**不再先删后插**）→ `:299-303` 只对差集清引用与删行；`services/store/RdbDatabase.ets:211-225` `putSongs` 为 `insertWithConflictResolution(ON_CONFLICT_REPLACE)`；`:273-287` `songIdsBySourceId`。建模 A：重扫前后曲目不变，收藏 2→2（不再清零） | 已关闭 |
| BUG-20261221-106 | 高 | **关闭（静态层）** | `repository/NasScanner.ets:299-303` 差集 `oldIds.filter(id => !newIds.has(id))` → `rdbDatabase.purgePlaylistSongsByIds(stale)` → `deleteSongsByIds(stale)`；`services/store/RdbDatabase.ets:307-316` `purgePlaylistSongsByIds` 只按显式 id 删 `playlist_songs`；`:289-305` `deleteSongsByIds` 只删差集曲目（含 `favorites` 行）；`:451-454` `purgeSourceFromPlaylists(sourceId, explicitIds?)` 支持显式快照。建模 A/B：仍在库曲目的歌单引用完整保留，仅消失曲目的引用被清 | 已关闭 |
| BUG-20261221-107 | 中 | **关闭（静态层）** | `repository/NasScanner.ets:358-368` 断连分支顺序为「`:361` 取旧 id 快照 → `:362` `purgeSourceFromPlaylists(sourceId, ids)` 按快照清引用 → `:363` `deleteSongsBySourceId`」，注释 `:359-360` 明示原顺序错误成因；`:364` 队列移除、`:367` 仅 hilog 静默。建模 C：断连后曲库空且悬挂引用 0。**TC-SRC-21-A 静态部分由"不通过"转"通过"** | 已关闭；真机"无 Toast"待 RT-03 |
| BUG-20261221-108 | 低 | **关闭（静态层）** | `core/UrlNormalizer.ets:16-18` `hasAnyScheme`、`:21-27` `isAllowedScheme`（只允许 http/https）、`:38-41` `normalizeBaseUrl` 对非法协议抛「在线音源地址格式不正确」、`:65-68` `isValidHost` 复用白名单；`services/OnlineMusicApi.ets:64-73` try/catch 统一 `messageFor(ErrorCodes.NET_BAD_HOST)`（E-NET-006 中文文案「服务器地址格式不正确」，`services/ErrorMapper.ets:53`）；`pages/SourceSettings.ets:90-95` 同口径。建模 D：`ftp://nas.example.com` 被拒绝，不再生成 `https://ftp://...` | 已关闭 |
| BUG-20261221-109 | 中 | **关闭（静态层）** | `services/SleepTimer.ets:41-50` 到期 `if (playbackStore.isPlaying) playbackStore.intentPause()`，else 仅提示；`state/PlaybackStore.ets:51-52` `IntentHandler.pause()`、`:183-192` `intentPause()` **直接取 handler 执行、不进 pending 缓冲**，且二次守 `!this.isPlaying` 时 no-op；`playback/PlaybackController.ets:323-328` `pause()` 幂等再守一次、`await playbackCore.pause()`。对照修正前的 `intentTogglePlayPause()` → `dispatch` 缓冲 → `toggle`，反向起播窗口已消除 | 已关闭；真机 10 轮边界待 RT-08 |

**另核 H1 报告第三节的 102/103/104 三条**（此前已关闭，本轮重新取样确认未回退）：
- 102：`services/OnlineMusicApi.ets:62-68` / `core/UrlNormalizer.ets:33-49`，CC-02 口径保持；
- 103：`services/net/LocalStreamProxy.ets:123-140, 219-236, 256-272`，200/空 Content-Range 拒绝、回 502 + ErrorMapper 文案，仍按安卓 `requirePartialContent` 对齐；
- 104：`core/DedupeEngine.ets:575-578` 自测示例 6 覆盖 AC-DUP-01。

**6 条复测结论：全部关闭（静态层）**，其中 101/107/109 的真机行为分别挂 RT-07 / RT-03 / RT-08。H1 给出的修复证据逐条成立，未发现"注释改了逻辑没改"的情况。

---

## 二、本轮新发现（完整 G2 重新取样后）

> 均为**一条一现象**，带触发条件/期望/实际/日志证据/影响面/修复方向；本轮不改码，交团长裁决。编号续 `BUG-20261221-110` 起。

### BUG-20261221-110 · 中 · 启动装配 `rdbDatabase.init()` 未 await，冷启动曲库/播放记忆存在就绪竞态

- **影响端**：鸿蒙；**来源用例**：TC-PLAY-10 / TC-SRC-02 / RT-01 / RT-07；关联 BUG-101 修复引入的装配顺序
- **前置**：冷启动首次安装或 RDB 首次建表（`getRdbStore` + `CREATE_TABLES` 逐条 executeSql 耗时较长）
- **复现步骤**：① 冷启动 → ② `EntryAbility.bootstrap()` 执行 → ③ 观察曲库列表与播放记忆恢复
- **期望**：RDB 就绪后才读曲库与恢复队列；曲目/进度/模式完整恢复（AC-PLAY-10）
- **实际（静态证据）**：`entryability/EntryAbility.ets:50-52` `rdbDatabase.init(context).catch(...)` 为 **fire-and-forget，未 await**，是全库唯一 init 调用点；`services/store/RdbDatabase.ets:179-190` `init()` 中 `this.store = await relationalStore.getRdbStore(...)` 后才逐条建表，`:192-197` `requireStore()` 在 store 未赋值时抛「RdbDatabase 尚未初始化」。后续 `:59` `await libraryStore.intentLoad()` 读 `rdbDatabase.allSongs()`（`state/LibraryStore.ets:54-58` 吞异常回落 `all=[]` → `:59-61` 只做本地扫描），`:77-79` `restorePlayback` 的 `resolveByIds` 直接调 `rdbDatabase.songsByIds(ids)`，而 `playback/PlaybackController.ets:139-150` 的 `restorePlayback` **无 try/catch**，抛错会使 `bootstrap` 整体 reject、仅由 `:40-42` 打 `bootstrap failed` 日志。**`:50` 与 `:55`/`:77` 之间无 happens-before 保证**（中间虽有多段 await，但无对 init Promise 的等待关系）。
- **日志/证据**：`hilog` DOMAIN 0x4E4D；`EntryAbility.ets:41` 仅有 `bootstrap failed: ...`，`:80` `bootstrap done` 不会执行
- **影响面**：冷启动可能只显示本地曲目（NAS 曲库未加载）且播放记忆恢复失败，直接落在 AC-PLAY-10 主路径；**静态层只能证明"无顺序保证"，真机是否出现及复现率须 RT-01/RT-07 实测**，不得按"偶现"直接关单
- **修复方向（不改码）**：把 `init` 纳入 `bootstrap` 的 await 链（在首次读库前），或让读取方等待同一 init Promise
- **状态**：已复现（静态：无顺序保证）· 需真机才能定性行为

### BUG-20261221-111 · 中 · AC-LYRIC-16 网络曲目在线歌词匹配缺 600ms 延后

- **影响端**：鸿蒙；**来源用例**：**TC-LYRIC-16-A（静态+真机）静态部分 → 不通过**；AC-LYRIC-16（`prd.md:630`）
- **前置**：网络曲目正在缓冲、首块未完成，切歌触发歌词加载
- **复现步骤**：① 播放网络曲目 → ② 观察 `onSongChanged` 后在线歌词请求的发起时机
- **期望**：在线歌词匹配延后 600ms 给音频首块让路（安卓最终版行为）
- **实际（静态证据）**：`repository/LyricsRepository.ets:78-86` `onSongChanged` 直接 `this.load(song)` 无延后；`:88-105` `load()` 立即 `readLocalText` → `await loadByToken(song)` GET 全文；全库 `.ets` 检索 `600`/`延后`/`delay` 在歌词路径无命中（`services/FnosApi.ets:386` 的 `substring(0,600)` 与 `state/PlayerUiStore.ets:86` 的切歌重置均无关）。`TC-LYRIC-16-B`（失败可重试）已由 `:82-86` 正确实现，本条仅指 600ms 让路
- **日志/证据**：`hilog` 无任何歌词延后调度留痕；建模口径外，属实现缺口
- **影响面**：在线歌词请求可能与音频首块竞争带宽；AC-LYRIC-16 不满足，"与安卓最终版功能一样"判定受阻
- **修复方向（不改码）**：在网络曲目分支对在线匹配加 600ms 可取消延时，切歌时取消上一首任务
- **状态**：已复现（静态）· 待修复后复测

### BUG-20261221-112 · 低 · XC-03 六态逐页覆盖不全

- **影响端**：鸿蒙；**来源用例**：**XC-03（静态+真机）静态部分 → 不通过**；PRD 6.2
- **期望**：空态/加载/失败/无网/权限被拒/返回键六态**逐页**符合：空态有引导、失败有中文文案+重试、无网保留已缓存、被拒不反复弹框、表单返回有未保存二次确认
- **实际（静态证据）**：已覆盖 3 态——加载（`pages/Index.ets:41,66,84,211`「扫描中…」、`pages/SearchOverlay.ets:90`）、失败/重试（`pages/DownloadsPage.ets:54,63`、`pages/SourceSettings.ets:176`）、权限被拒不反复弹框（`pages/Index.ets:43,97-100,234,239` + `module.json5` READ_MEDIA）。**缺失**：「无网保留已缓存」无对应实现；「表单返回有未保存二次确认」全库 `pages/` 检索 `onBackPress|AlertDialog|二次确认|未保存` 命中 0；空态仅 `pages/PlayerPage.ets:47`「暂无歌词」一处，非逐页
- **影响面**：状态机完整性/体验层，不阻断核心播放闭环
- **修复方向（不改码）**：补六态矩阵逐页实现或由团长裁决按"界面一致"口径降级
- **状态**：已复现（静态）· 待裁决/修复

### BUG-20261221-113 · 中 · DC-01（SRC-03）`DocumentViewPicker + persistPermission` 无实现

- **影响端**：鸿蒙；**来源用例**：DC-01（真机）；差异表 Q-04 / SEC-03 等效裁决
- **期望**：`DocumentViewPicker.select` 选目录 + `persistPermission` 持久化，重启后授权仍有效、递归读到音频（等效安卓 SAF）
- **实际（静态证据）**：全库 `.ets` / 配置检索 `DocumentViewPicker|persistPermission|uriPermission|目录授权` 无命中；`core/PathSanitizer.ets:68` 仅有"默认目录在 SAF 场景"注释。**能力等效与界面一致双条件在源码层均无证据**
- **影响面**：DC-01 未满足 → 按 test-matrix 8.2 条件 ② 不构成完全对齐
- **修复方向（不改码）**：补 picker + 持久化授权接线；真机 RT-12 验"授权持久"
- **状态**：已复现（静态：无实现证据）· 待补实现 + 真机

### BUG-20261221-114 · 中 · DC-12（SEC-03）删除授权等效「fs/mediaLibrary 删除 + 被拒去设置引导」无实现

- **影响端**：鸿蒙；**来源用例**：DC-12（真机）；`03-双端差异对照表.md:203,228,239`
- **期望**：沙箱 `fs.unlink`/mediaLibrary 删除 + 被拒去设置引导，等效安卓 MediaStore 删除授权模型
- **实际（静态证据）**：仅有 `repository/CoverFetcher.ets:155` 缓存 `fileIo.unlinkSync`、`repository/DedupeRepository.ets:98` → `services/store/RdbDatabase.ets:317-330` `deleteSongById`（**只移库不删源文件**，DUP-08 设计）、`repository/PlaylistRepository.ets:35` 歌单移除；全库无「被拒去设置引导」实现，无 mediaLibrary 删除调用
- **影响面**：DC-12 未满足；注意「只移库不删源文件」是 DUP-08 契约允许的等效方向，但 DC-12 要求的"删除权限模型 + 被拒引导"仍无对应面
- **修复方向（不改码）**：补删除授权等效路径与引导；或由团长裁决 DC-12 判定口径按"只移库"重述（**Q1 不替产品改口径**）
- **状态**：已复现（静态：无实现证据）· 待裁决/补实现 + 真机

### R-06 · 合规口径疑点（**待团长裁决，不计缺陷单**）

`services/online/sources/KuwoSource.ets:3-5, 30-63, 161-190` 内嵌 3 条公网第三方直链解析通道 `THIRD_CHANNELS`（`music.nxinxz.com` / `musicapi.haitangw.net` / `music-api.gdstudio.xyz`），注释称「对齐 _parsewiththirdpartapis 的 l2_parser_funcs 语义」，并在 resolveUrl 中作为官方接口失败后的 fallback。
- 两种读法：① CC-01-Q07 原文「**不内置任何商业平台非官方接口**」+ test-matrix 8.2「不对齐（阻断）」触发条件含"内置商业非官方接口" → 可能构成红线；② 差异表 Q-07「走官方/第三方直连，不内置非官方服务」「用户自担合规」且酷我本身被列为合规源 → 属允许范围。
- **Q1 不擅自判定阻断**，提请团长裁决是否属红线；**若裁决为"是"，本报告的关单判定须由「部分对齐」升级为「不对齐（阻断）」**。

---

## 三、92 条用例静态层执行结果

### 3.1 口径与统计

| 口径 | 数量 | 本轮结果 |
|---|---|---|
| 核心用例总数 | **92** = TC 77 + DC 12 + XC 3 | — |
| **纯静态可判定**（执行方式=`静态`） | **15**（TC 12 + DC 2 + XC 1） | **15 通过 / 0 不通过 = 100%** |
| **组合用例静态部分**（执行方式=`静态+真机`） | **25**（TC 21 + DC 2 + XC 2） | **23 通过 / 2 不通过 = 92%** |
| **静态层合计可判定** | **40** | **38 通过 / 2 不通过 = 95%** |
| 需真机/真机+NAS/编译的**纯真机层用例** | **52**（TC 真机 33 + 真机+NAS 11 + DC 真机 8） | **52 条全部未执行** |
| 组合用例的**真机部分** | 25 项 | **25 项未执行** |
| 真机层未执行合计 | **77 项判定**（对应 RT-01~15 共 15 组） | 0 项执行 |

> **两种口径都列出**：严格静态口径 15/15=100%；含组合静态部分的口径 38/40=95%。**均不得推导为真机通过**（矩阵 8.4）。AC 覆盖 67/67 是**用例编制覆盖**，非执行通过。

### 3.2 纯静态 15 条逐条结果

| 用例ID | 结论 | 证据（文件:行号） |
|---|---|---|
| TC-SRC-15 | 通过 | `services/FnosApi.ets:182-187`（FN ID → `https://<id>.5ddd.com` + isConnect/isFnId） |
| TC-SRC-17 | 通过 | `core/UrlNormalizer.ets:33-49`（显式 http 保留、缺省补 https）+ `services/OnlineMusicApi.ets:62-73`；BUG-108 边界亦已闭合 |
| TC-PLAY-20-B | 通过 | `repository/OnlinePlaybackResolver.ets:20-23,25-36,38-41`（`FALLBACK_NOISE` / `isFallbackCandidate` / `pickFallback`） |
| TC-PLAY-20b-B | 通过 | `repository/OnlinePlaybackResolver.ets:61-90`（全程 try/catch 仅日志、不写 errorMessage）；`services/ErrorMapper.ets:66-67` 静默文案 |
| TC-LYRIC-01 | 通过 | `core/LrcParser.ets:75-130`；`state/PlayerUiStore.ets:40-49` offset 叠加；`repository/LyricsRepository.ets:86,93-105` |
| TC-LYRIC-02 | 通过 | `core/LrcParser.ets:111-125`；`repository/LyricsRepository.ets:98-100` |
| TC-LYRIC-16-B | 通过 | `repository/LyricsRepository.ets:78-86,117`（失败不写永久跳过标记） |
| TC-LYRIC-17-B | 通过 | `repository/LyricsRepository.ets:25-28,52-72`（网络曲目判定 + GET 全文不带 Range） |
| TC-DUP-01 | 通过 | `core/DedupeEngine.ets:240-247,575-578` |
| TC-DUP-04 | 通过 | `core/DedupeEngine.ets:122-130,445-457,572` |
| TC-DL-05 | 通过 | `core/PathSanitizer.ets:38-47,76,78` |
| TC-UI-13-B | 通过 | `state/SearchStore.ets:19,66-76,177-181`（`DEBOUNCE_MS=250`） |
| DC-07 | 通过 | `playback/AudioEffectEngine.ets:129-130` 固定文案 + `pages/SoundEffectPage.ets:145`、`pages/AboutPage.ets:38`；CC-01-Q08 其余 FX 不阻塞 |
| DC-09 | 通过（**待 R-06 裁决**） | `services/online/OnlineSearchService.ets:36-49,51-57`（register 扩展点、默认 Migu+Kuwo）、`services/online/OnlineKeyStore.ets:17-22,28-48`（白名单）；合规疑点见 R-06 |
| XC-02 | 通过 | 全库 `.ets` 检索无 `EV-*` 埋点实现、无 `emit`/第三方统计 SDK、无外部上报路径（仅 `hilog` 与业务 HTTP 请求）；符合"禁止外部上报"边界 |

### 3.3 组合用例 25 条「静态部分」逐条结果

| 用例ID | 静态结论 | 证据（文件:行号） |
|---|---|---|
| TC-SRC-09 | 通过 | `core/LibraryFilter.ets:25,71-75,85`（`minDurationSec=20`；`durationMs=0` 保守保留） |
| TC-SRC-10 | 通过 | `core/LibraryFilter.ets:33-35,45-62,87`（归一化 + CONTAINS/EXACT 语义） |
| TC-SRC-11 | 通过 | `repository/NasScanner.ets:98-112`（单源异常 catch → E-SCAN-001、保留上次曲库）、`:274-306`（空结果/取消不写回、差集 upsert） |
| TC-SRC-14 | 通过 | `services/MusicLibrary.ets:7,40-49,62-90`（HUKS AES-256 加密）；`repository/StreamUriResolver.ets:46-55` 仅存/解 `passwordEncrypted`，无明文落库字段 |
| TC-SRC-21-A | 通过 | `repository/NasScanner.ets:358-368`（旧 id 快照 → 清引用 → 删库 → 队列移除 → 静默 hilog）；BUG-107 已关闭 |
| TC-SRC-22 | 通过（**等效实现**） | `repository/NasScanner.ets:324-353` 每次探测新建 `FnosApi` / `WebDavClient` / `Smb2Browser`（无缓存浏览器，故无需"销毁重建"）；`services/FnosApi.ets:408-420` `probe()` 只请求 `/initialization/state` 不拉全库。注：安卓"重试一次"在鸿蒙为单次探测，非同型重试 |
| TC-PLAY-11 | 通过 | `model/SavedPlayback.ets:20-59,63-65`（长度前缀 `nasmusic_ids_v1:<len>:<id>`，兼容旧 `\n`）；`playback/PlaybackController.ets:51,67` |
| TC-PLAY-19-A | 通过 | `services/SleepTimer.ets:41-46`（到期只发暂停 + 「已暂停播放」） |
| TC-PLAY-19-B | 通过 | `services/SleepTimer.ets:43-50`、`state/PlaybackStore.ets:183-192`、`playback/PlaybackController.ets:323-328`（BUG-109 已关闭） |
| **TC-LYRIC-16-A** | **不通过（BUG-111）** | 全库无 600ms 延后；`repository/LyricsRepository.ets:78-105` 立即加载 |
| TC-FX-01 | 通过 | `playback/AudioEffectEngine.ets:2-3,56-89`（Noop 保底、配置层对齐 Q-01） |
| TC-FX-04 | 通过 | `core/EqCodec.ets:177-203,216-241,249`；`pages/SoundEffectPage.ets:123-131,138-140` |
| TC-FX-05 | 通过（**按 Q-01 分层裁决**） | `playback/AudioEffectEngine.ets:42-49,89-121`（三档接口，实装仅 Noop）、`playback/PlaybackCore.ets:42,59-63,80-82,193`；判定为"配置生效 + Noop 保底 + 不崩"，**DSP 还原度待用户确认**（R-04 / RT-10） |
| TC-FX-10 | 通过 | `pages/SoundEffectPage.ets:45-70,123-140,145`（模式/预设/8 模块/10 段 EQ/强度/恢复默认，均持久化 + V4A 固定文案） |
| TC-DUP-05 | 通过 | `core/DedupeEngine.ets:463-464,573`（`buildGroups` 只 `pairs.filter`，不二次 `analyze`） |
| TC-SET-01 | 通过 | `pages/SettingsPage.ets:59`、`services/store/SettingsStore.ets:22-23,144-148`、`model/SettingsState.ets:22-24` |
| TC-SET-11-A | 通过 | `services/online/OnlineKeyStore.ets:44-49,107-112`（`ensureAtLeastOne` / 关闭最后一个回落默认集合） |
| TC-SET-11-B | 通过 | `pages/SourceSettings.ets:121-155`（`testConnection` 失败 `toast(result.message)` / `e.message`，**不清空 `this.baseUrl`**）、`:90-95` 协议校验 |
| TC-UI-06 | 通过（轻微文案差异） | `pages/SearchOverlay.ets:106-112`（受限弱化 + `maxQuality` 音质串）；`repository/OnlinePlaybackResolver.ets:26-28,63-66`（受限不尝试解析/播放）。注：音质显示原始 `flac` 串而非 `qualityLabel()` 中文映射，非阻断 |
| TC-UI-13-A | 通过 | `state/SearchStore.ets:20,37-38,86-90,173-174`（`CACHE_TTL_MS=30000`、关键词+时间复用、不发新请求） |
| TC-SEC-07 | 通过 | `services/net/LocalStreamProxy.ets:212-220,249-257`（跨主机 302 拒绝、502 + 中文文案、不携凭证跳转）；`services/ErrorMapper.ets:74` E-CRED-006 |
| DC-04 | 通过（静态部分） | `state/PlaybackStore.ets:81,101-109,114-119`、`playback/PlaybackController.ets:126-130`（pending 缓冲 + ready flush） |
| DC-05 | 通过（按 Q-01 裁决，静态部分） | 同 TC-FX-05；R-04 已登记"配置层对齐、DSP 还原度待用户确认" |
| XC-01 | 通过（静态部分） | `services/ErrorMapper.ets:9-42,96,105-124,139-143`（40+ 文案与 `spec/error-and-analytics.md` 一致、`isSilent`、兜底文案、不显示空白/英文堆栈） |
| **XC-03** | **不通过（BUG-112）** | 仅 3 态有证据；无"无网保留已缓存"、无"表单返回未保存二次确认" |

### 3.4 52 条纯真机层用例（全部未执行）

按矩阵执行方式分档：**TC 真机 33 条 / TC 真机+NAS 11 条 / DC 真机 8 条**。用例 ID 由工具按矩阵表格第一列精确提取（41 条 `真机` + 11 条 `真机+NAS`），与 `docs/test-matrix.md` 第六章 RT-01~15 归并对应；本轮**一条都未执行**，不得由静态结论推导通过（8.4）。真机项操作步骤与通过标准见 §8。

<details>
<summary>52 条未执行用例 ID 清单（工具提取，逐条可核）</summary>

**`真机` 41 条**：TC-SRC-02, TC-SRC-12, TC-SRC-13, TC-SRC-21-B, TC-PLAY-01, TC-PLAY-02, TC-PLAY-03, TC-PLAY-05, TC-PLAY-06, TC-PLAY-07, TC-PLAY-08-A, TC-PLAY-08-B, TC-PLAY-10, TC-PLAY-12, TC-PLAY-15, TC-PLAY-18, TC-PLAY-21-A, TC-PLAY-21-B, TC-LYRIC-09, TC-FAV-01, TC-FAV-03, TC-FAV-07, TC-DUP-08, TC-DL-04, TC-DL-07, TC-SET-05, TC-SET-07, TC-CAR-01, TC-CAR-05, TC-UI-03, TC-UI-05, TC-SEC-04-A, TC-SEC-04-B, DC-01, DC-02, DC-03, DC-06, DC-08, DC-10, DC-11, DC-12。

**`真机+NAS` 11 条**：TC-SRC-04, TC-SRC-05, TC-SRC-06, TC-SRC-07, TC-SRC-21-C, TC-PLAY-20-A, TC-PLAY-20b-A, TC-LYRIC-12, TC-LYRIC-17-A, TC-LYRIC-18, TC-DL-01。

</details>

---

## 四、12 个等效点 DC-01~12 双条件判定

> 判据：test-matrix 8.3「能力等效 + 界面一致」双条件；安卓/鸿蒙原生样式差异可接受，但**信息项、可操作性、跳转结果必须一致**。

| DC | 等效点 | 能力等效（源码层） | 界面一致（源码层） | 判定 | 依据（文件:行号） |
|---|---|---|---|---|---|
| DC-01 | SRC-03 | ✗ 无 `DocumentViewPicker.select` / `persistPermission` | ✗ 无目录授权 UI/引导 | **不满足（BUG-113）** | 全库检索无命中；差异表 Q-04、`:239` |
| DC-02 | PLAY-04 | ✓ AUDIO 持续任务 + AVSession | 不适用（能力等效点） | **静态层满足，真机待 RT-05** | `playback/PlaybackCore.ets:328-330`；`entryability/EntryAbility.ets:72-74`；`playback/PlaybackLifecycle.ets:78-97` |
| DC-03 | PLAY-12 | ✓ 元数据/播放态/命令回调/wantAgent | ✓ 信息项齐（displayArtist 含来源标识） | **静态层满足，真机待 RT-05** | `playback/AvSessionBridge.ets:41,103-115,130-158`；`EntryAbility.ets:73` |
| DC-04 | PLAY-14 | ✓ 命令缓冲 + ready flush | 不适用 | **静态层满足（组合用例静态部分通过），真机待验** | `state/PlaybackStore.ets:81,101-119`；`playback/PlaybackController.ets:126-130` |
| DC-05 | FX-05 | ✓ 配置层全对齐 + Noop 保底；增强档未实装 | ✓ 设置页控件齐 | **按 Q-01 分层裁决满足（静态层），DSP 还原度待用户确认 / RT-10** | `playback/AudioEffectEngine.ets:2-3,42-49,89-121`；`pages/SoundEffectPage.ets`；R-04 |
| DC-06 | FX-06 | ✓ 设备变更监听 + `speakerEqRemap` 纯算法 | 不适用 | **静态层满足，真机待 RT-10** | `playback/PlaybackCore.ets:258-266,275-288`；`playback/AudioEffectEngine.ets:133-137` |
| DC-07 | FX-07 | ✓ CC-01-Q08 裁剪，固定文案 | ✓ 音效页/关于页固定展示 | **满足（静态）** | `playback/AudioEffectEngine.ets:129-130`；`pages/SoundEffectPage.ets:145`；`pages/AboutPage.ets:38` |
| DC-08 | FX-09 | ✓ `attach()` / `apply()` 调用点闭合 | 不适用 | **静态层满足，真机待 RT-10** | `playback/PlaybackCore.ets:59-63,80-82,193`；`playback/AudioEffectEngine.ets:45-49` |
| DC-09 | UI-11 | ✓ 插件 `register` + 默认合规源 + key 白名单 | ✓ 在线胶囊切换 | **静态层满足（R-06 合规口径待裁决）** | `services/online/OnlineSearchService.ets:36-49`；`services/online/OnlineKeyStore.ets:17-22,44-49`；`services/online/sources/KuwoSource.ets:34-63` |
| DC-10 | SEC-01 | ✓ `READ_MEDIA`(user_grant) + 单次弹框守卫 | ✓ 被拒引导文案 | **静态层满足，真机待 RT-02** | `module.json5:16-27`；`pages/Index.ets:43,95-114,234,239,392-400` |
| DC-11 | SEC-02 | ✓ 无同名权限申请，通知由 AVSession 达成 | ✓ 不需权限弹窗 | **静态层满足（"无需申请"），"通知可见"待 RT-05** | `module.json5` requestPermissions 仅 INTERNET/READ_MEDIA/KEEP_BACKGROUND_RUNNING；`playback/AvSessionBridge.ets:103-115` |
| DC-12 | SEC-03 | ✗ 无 mediaLibrary 删除 / 被拒去设置引导（仅缓存 unlink 与只移库） | ✗ 无删除授权引导 | **不满足（BUG-114）** | `repository/CoverFetcher.ets:155`；`services/store/RdbDatabase.ets:317-330`；差异表 `:203,228` |

**汇总**：静态层满足 **10**（其中 9 项真机层待验、DC-07 为纯静态满足）、静态层不满足 **2**（DC-01 / DC-12）；真机层待执行 **10** 个 DC。按 8.2 条件 ②「12 等效点全部满足」**当前不成立**。

---

## 五、冒烟集 16 条复核（对 H1 自测结论的独立判定）

> H1 报告第二节的「16/16 静态闭环全通」是**源码链路走查闭环**，与 test-matrix 8.3 的"用例通过"不是同一口径：其中 11 条执行方式为 `真机`/`真机+NAS`，须真机行为观察 + 日志/截图证据，**不得由链路存在推导通过**（8.4）。

| # | 用例ID | 执行方式 | Q1 判定 | 依据 / 待验项 |
|---|---|---|---|---|
| 1 | TC-SRC-02 | 真机 | **需真机** | 静态链路齐（`pages/Index.ets:79-99,135,283`），RT-02 |
| 2 | TC-SRC-04 | 真机+NAS | **需真机** | `repository/NasScanner.ets:158-193`；SMB2 NTLMv2/方言细节 RT-03 |
| 3 | TC-SRC-13 | 真机 | **需真机** | `pages/SourceSettings.ets:39,99,143`；RT-03 |
| 4 | TC-SRC-14 | 静态+真机 | **静态通过** | `services/MusicLibrary.ets:40-90` HUKS 密文；真机查沙箱无明文待验 |
| 5 | TC-PLAY-01 | 真机 | **需真机** | `PlaybackCore.ets:328-330` + `AvSessionBridge.activate`；RT-05 |
| 6 | TC-PLAY-05 | 真机 | **需真机** | `state/PlaybackStore.ets:164-174` 传 `secondValue=positionMs`；RT-04 |
| 7 | TC-PLAY-10 | 真机 | **需真机（重点）** | 退出双闸门已闭合（BUG-101 关闭），但 BUG-110 就绪竞态须专门验证；RT-07 |
| 8 | TC-PLAY-12 | 真机 | **需真机** | `AvSessionBridge.ets:41,103-158`；RT-05 |
| 9 | TC-PLAY-19-A/B | 静态+真机 | **静态通过** | `SleepTimer.ets:41-50` + `PlaybackStore.ets:183-192` + `PlaybackController.ets:323-328`（BUG-109 关闭）；真机 10 轮边界 RT-08 |
| 10 | TC-LYRIC-01 | 静态 | **静态通过** | `LrcParser.ets:75-130`、`PlayerUiStore.ets:40-49` |
| 11 | TC-FAV-03 | 真机 | **需真机** | 静态层由 BUG-105 修复支撑（`NasScanner.ets:288-298`）；RT-07 |
| 12 | TC-UI-05 | 真机 | **需真机** | `pages/SearchOverlay.ets:95-115`、`state/SearchStore.ets`；RT-14 |
| 13 | TC-CAR-05 | 真机 | **需真机** | `common/Routes.ets:3`、`AvSessionBridge.ets:103-115`；RT-12 |
| 14 | TC-SEC-04-A/B | 真机 | **需真机** | `pages/Index.ets:43,97-100,234,239`；RT-02 |
| 15 | DC-03 | 真机 | **需真机** | 静态层满足（见 §4）；RT-05 |
| 16 | XC-01 | 静态+真机 | **静态通过** | `ErrorMapper.ets:9-42,96,105-124`；真机文案抽检 RT-13 |

**汇总**：**静态通过 5 / 需真机 11 / 不通过 0**。按 8.2 条件 ⑤「冒烟集 16 条全过」**当前不成立**（11 条未执行）。

---

## 六、安卓复测 9 条缺陷 · 鸿蒙侧最终规避状态

| 安卓缺陷 | 07:31 结论 | **最终结论** | 依据 |
|---|---|---|---|
| BUG-01 高（兜底写盘被 cancel） | 存在风险（101 未关闭） | **已规避（静态层），真机待 RT-07** | BUG-101 关闭；`PlaybackLifecycle.ets:34-97`、`EntryAbility.ets:96-113`、`PlaybackController.ets:376-379`；CC-01 第二节满足。注：新增 BUG-110 为同链路另一竞态，已单列 |
| BUG-02 中（过期前缀错、曲库腐化） | 部分规避 + 3 偏差 | **已规避（静态层）** | BUG-105/106/107 全部关闭；`NasScanner.ets:274-306,358-368` 空结果/异常/取消保护 + 旧 id 快照 + 差集清理；`stableSongId` 保证 id 跨扫描稳定 |
| BUG-03 中（最近播放逗号拆条） | 已规避 | **已规避** | `model/SavedPlayback.ets:20-59`；`services/store/RdbDatabase.ets` `play_history` 表 |
| BUG-04 中（长度未知音源 EOF 抛错不切歌） | 已规避（静态层） | **已规避（静态层），真机待 RT-03** | `services/net/LocalStreamProxy.ets:219-236,249-272` 200/空 Content-Range 拒绝、回 502；无 `NasDataSource` 等价读尾路径 |
| BUG-05 低（Manifest 注释与行为不符） | 已规避（附带 108） | **已规避** | `core/UrlNormalizer.ets:16-49,65-77` 协议白名单；CC-02 双端同步闭合 |
| BUG-06 低（歌词手势用整屏高度） | 需第三批-C 复核 | **仍需真机/UI 复核** | `pages/PlayerPage.ets` 无歌词展开页手势/窗口高度约束实现（RT-09/RT-12） |
| BUG-07 低（effectChain.release 竞态） | 已规避 | **已规避** | `playback/AudioEffectEngine.ets:45-49,63-74,96-102,115-121` attach/apply/release 全同步 void |
| BUG-08 低（睡眠定时 isPlaying TOCTOU） | 存在风险（109） | **已规避（静态层），真机待 RT-08** | BUG-109 关闭；`SleepTimer.ets:41-50` + `PlaybackStore.ets:183-192` + `PlaybackController.ets:323-328`；AC-PLAY-19 已暂停不反播 |
| BUG-09 低/待真机（共享 browser 互关） | 已规避 | **已规避（静态层）** | `services/net/LocalStreamProxy.ets:197,243-245` 每请求独立 `createHttp()` + `finally destroy()`；无共享 browser 结构 |

**汇总**：已规避 8（其中 4 条挂真机项确认）、仍需复核 1（BUG-06）；此前"需第三批-B/C 实现后复核"的 BUG-02/04/08 现在均可判定。

---

## 七、关单判定（严格按 test-matrix 8.2）

### 7.1 五级条件逐条对照

| 完全对齐条件 | 当前状态 | 是否满足 |
|---|---|---|
| ① 67 AC 派生用例全部执行且通过（静态层全过 + 真机层全过） | 静态层 38/40 通过（2 不通过：TC-LYRIC-16-A / XC-03）；真机层 **52 条纯真机用例 + 25 项组合真机部分 = 77 项判定全部未执行** | **否** |
| ② 12 等效点 DC-01~12 全部满足判定口径 | DC-01 / DC-12 静态层不满足（BUG-113/114）；另 10 点真机层待验 | **否** |
| ③ 横切 XC-01~03 通过 | XC-01 静态通过、XC-02 通过、**XC-03 静态不通过** | **否** |
| ④ 无遗留高/致命缺陷（中危须有裁决与规避说明） | 首轮 6 条 + 追加 3 条全部关闭；本轮新增 **0 高 / 0 致命 / 4 中（110/111/113/114）/ 1 低（112）**，中危**尚无裁决与规避说明** | **否（高/致命为 0，但中危待裁决）** |
| ⑤ P0 冒烟集 16 条全过 | 静态通过 5 / 需真机 11 / 不通过 0 | **否** |

### 7.2 三级判定结论

> **判定：部分对齐（不可交付）**
> 理由：完全对齐五项条件全部不满足；真机项未完成但有静态结论，符合 8.2「部分对齐」的触发条件之一「真机项未完成但有静态结论」；同时存在 2 条未通过静态用例与 2 个未满足等效点。
> **不判「不对齐（阻断）」**：核心闭环（冒烟集）静态层 5 条通过、11 条未执行而非"失败"，无失败证据；无致命缺陷；合规红线 R-06 尚未裁决。**但须明确**：若团长裁决 KuwoSource `THIRD_CHANNELS` 属"内置商业非官方接口"红线，判定立即升级为**不对齐（阻断）**。

### 7.3 本环境最高可判级数

- 本机无 DevEco / 真机 / 真实 NAS，RT-01~15 在本环境**永远无法执行**；按 8.2 条件 ① "真机层全过" 与条件 ⑤，**本环境无论如何都不能判定"完全对齐"**。
- 本环境能达到的最高结论是：**「静态层部分对齐（38/40 = 95%）+ 冒烟静态层 5/5 通过 + 6 条遗留缺陷关闭」**，对应三级中的**部分对齐（不可交付）**。
- H1 自测的「16/16 静态闭环」与 Q1 的「静态通过 5 / 需真机 11」不矛盾：前者是源码链路存在性走查，后者是按矩阵 8.3/8.4 的用例通过判定；**交付报告中不得把 16/16 表述为"冒烟全过"**。

### 7.4 「宣布与安卓最终版一样」的可执行条件

满足下列全部条件后，Q1 复算通过率并由团长确认，即可出具"与安卓最终版功能一样"（完全对齐·可交付）结论：

1. **静态层清零**：BUG-111（TC-LYRIC-16-A 600ms 延后）与 BUG-112（XC-03 六态）修复并经 Q1 复测通过；BUG-113/114（DC-01/DC-12）补实现或经团长裁决变更判定口径（须走变更单同步矩阵），使 40/40 静态层通过、12 个 DC 双条件满足、XC-01~03 全过。
2. **BUG-110 定性**：在 RT-01/RT-07 给出冷启动竞态的出现条件与复现率；若复现则修复后复测，**不得按"偶现"直接关单**。
3. **合规裁决**：团长对 R-06 书面裁决不构成"内置商业非官方接口"红线（否则判定为不对齐/阻断）。
4. **中危裁决**：本轮 4 中 1 低缺陷按 8.2 条件 ④ 由团长给出裁决与规避说明（或全部关闭）。
5. **真机层全过**：用户在 DevEco + 真机 + 真实 NAS 环境执行 RT-01~15 **15 组全过**，逐条留步骤、实际观察、日志/截图证据；偶现项给复现率。
6. **冒烟集 16 条全过**（含 11 条真机项）、**92 条用例真机层 77 项判定全过**、**12 等效点真机层 10 项确认**。
7. Q1 在 `test-matrix.md` 回填证据、复算通过率，团长确认后进 G2 一次性交付（8.4）。

---

## 八、真机验收清单（RT-01~15 · 用户可照做 · 按优先级排序）

> 15 组，全部未执行。优先级 P0 = 编译与核心闭环前置；P1 = 主路径行为；P2 = 边界/增强。执行前备好：DevEco Studio、HarmonyOS 真机、真实 NAS（SMB / WebDAV / FNOS / Subsonic 至少各一）、`docs/00-versions.md` 版本基线、hilog DOMAIN 0x4E4D 抓日志。

| 优先 | 编号 | 操作步骤（可照做） | 通过标准 | 关联用例/缺陷 |
|---|---|---|---|---|
| **P0** | RT-01 | DevEco 打开 `harmony/` → 配 `build-profile.json5` signingConfigs → `hvigorw assembleHap` → 安装到真机 | BUILD SUCCESSFUL；无 ArkTS 类型/API/资源错误；`icon`/`startWindowIcon` 引用存在；启动不闪退 | 全部编译项；BUG-110（启动竞态日志） |
| **P0** | RT-07 | 播放到队列第 4 首 90 秒、设为循环 → 上划杀进程 → 重开；重复 10 次，其中至少 3 次在 1s 节流窗口内杀进程；**每次记录 hilog `flushOnBackground`/`shutdown: flush completed before core release`** | 曲目/进度/循环模式/收藏全部恢复；10/10 无丢失；无 `bootstrap failed` 日志；若出现偶现，给出出现条件与 N 次中 M 次复现率 | TC-PLAY-10, TC-SET-05, TC-FAV-03；BUG-101/110 |
| **P0** | RT-05 | 播放 → 锁屏/切后台 5 分钟 → 通知栏与锁屏查看元数据 → 点播放/暂停/下一首 → 点击通知 | 音频不中断；锁屏/通知可见曲目、歌手（含来源标识）、进度与三个控件；点击正确打开播放页 | TC-PLAY-01/12, DC-02/03/11 |
| **P0** | RT-03 | 依次配 SMB / WebDAV / FNOS / Subsonic 音源 → 扫描 → 断网 → 恢复 → 进入网络音源列表触发探测；比对服务端曲目数；收藏 1 首、加入歌单 1 首后重扫再查 | 数量与服务端一致；断连清库且**全程无 Toast**、歌单引用与队列同步移除、重扫后收藏与歌单引用**保留**；首次探测失败不误删；恢复连通自动重扫 | TC-SRC-04/05/06/07/13/21-A/B/C/22；BUG-105/106/107 |
| **P0** | RT-08 | 播放中设 1 分钟定时到期；已暂停设 1 分钟到期；**已暂停场景做 10 轮** | 前者暂停 + 「已暂停播放」；后者仅「睡眠定时结束」且**绝不开始播放**；10/10 无反向起播；记录复现率 | TC-PLAY-19-A/B；BUG-109 |
| **P1** | RT-02 | 首次进入授权 → 拒绝 → 去设置开启 → 返回 | 空态+引导正确、不反复弹框；开启后自动扫描出本机歌曲 | TC-SRC-02, SEC-04-A/B, DC-10 |
| **P1** | RT-04 | 从第 3 首 30 秒起播 → 插入下一首 → 按 sourceId 移除 → 拖到 80% → 触发换源 | 索引/进度/插入点精确；换源出声；拖动续播；Live/翻唱/伴奏不作为候选 | TC-PLAY-05/06/07/18/20-A |
| **P1** | RT-13 | 逐一触发各 `E-*` 场景（断网/凭据错/302 跨主机/200 全量/在线直链失效/权限被拒） | 中文文案与 `spec/error-and-analytics.md` 逐字一致；静默类不弹 UI；302 不携凭证跳转；200 回 502 且 AVPlayer 表现正常 | XC-01, TC-PLAY-20b-B, TC-SEC-07 |
| **P1** | RT-14 | 连续快速输入字符；30s 内重复搜索同关键词；切换在线音源胶囊 | 连续输入停顿 250ms 后才发起；30s 内复用无新请求；胶囊只过滤不重发 | TC-UI-13-A, TC-UI-05 |
| **P1** | RT-10 | 切音效模式 → 调 10 段 EQ → 保存重进 → 切换外放/耳机 → 观察配置与听感 | 配置生效、档位可达、设备切换 EQ 重映射；**DSP 增强档还原度需用户明确确认（Q-01）**；V4A 位固定文案 | TC-FX-01/04/05/10, DC-05/06/08 |
| **P1** | RT-12 | 横竖屏往返、通知冷启动、循环模式切换、**目录授权后重启** | 双栏/单页按朝向对齐无错向；模式四态/三态轮换正确；授权持久有效；wantAgent 路由正确 | TC-CAR-01/05, TC-PLAY-21-A/B, DC-01；BUG-113 |
| **P1** | RT-15 | 设缓存上限后清理缓存；删除歌曲 | 缓存降到上限内且保留当前播放；删除走被拒引导 | TC-SET-07, DC-12；BUG-114 |
| **P2** | RT-06 | 播放中被其他应用抢占音频焦点；播放中拔耳机 | 均暂停 | TC-PLAY-02/03 |
| **P2** | RT-09 | 切歌触发歌词自动匹配 → 播放观察高亮 → 候选失败 → 再播该曲 | 封面展示+缓存命中；**在线匹配延后 600ms**（BUG-111 修复后）；失败不标记永久跳过、下次可重试；网络曲目不发 Range 读内嵌标签 | TC-LYRIC-09/12/16-A/16-B/17-A/17-B/18；BUG-111 |
| **P2** | RT-11 | 去重分析 → 删除（仅移库）→ 下载一首 → 查下载列表与本地曲库 | 源文件保留；进度 0→100；完成后入本地列表并登记媒体库 | TC-DUP-08, TC-DL-01/04/07 |

**规模**：15 组，覆盖 52 条纯真机用例 + 25 项组合真机部分 = 77 项真机层判定；优先级 P0 5 组 / P1 7 组 / P2 3 组。

---

## 九、编制声明与口径边界

- 本轮**只做静态源码核对 + 纯逻辑建模**，未连接 DevEco / 真机 / NAS，未编译、未执行任何真机或 Hypium 用例，**不声称已编译或真机验证**。
- 每条"通过"附 `文件:行号`；无实现证据一律不判通过；零调用点、差集顺序、协议白名单均以工具检索与建模复核。
- 未修改任何代码、契约、PRD、差异表或矩阵；新偏差登记为双端同编号缺陷单，偶现不直接关单。
- 本报告结论仅对 **2026-12-22 07:41 取样**成立；源码或基线变更须重新取样并复算通过率。
- 遗留覆盖边界 R-02（安卓两处被拒区段）、R-04（DSP 还原度）、R-06（待裁决合规口径）按矩阵第九章与 CC-01/CC-02 处理，未由本报告擅自消解。
- **最终结论：部分对齐（不可交付）**。不得据「静态层 38/40」「冒烟静态 5/5」「6 条缺陷关闭」对外称"鸿蒙端已与安卓最终版功能一样"。
