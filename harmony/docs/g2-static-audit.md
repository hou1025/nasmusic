# NasMusic 鸿蒙端 · G2 静态层预核对报告（Q1 严复测）

> 角色：严复测（Q1）· 日期：2026-12-21 · 状态：**G2 前置，静态层结论，非最终验收**
> 派工：团长陆衡之「G2 静态层预核对」；第三批（UI 与网络客户端）仍在写，本轮不等它
> 基准：`docs/test-matrix.md`（92 用例）、`docs/prd.md`（67 AC）、`docs/03-双端差异对照表.md`、`docs/04-团长裁决变更单.md`(CC-01)、`docs/05-变更单CC-02.md`(CC-02)、`docs/spec/error-and-analytics.md`
> 冻结基线：**安卓最终版 + 三事实源 + CC-01 + CC-02**（CC-02 已订正 AC-SRC-17，本轮按订正口径核对）
> **复核回填：见第七节「第二轮复测回填（Q1 · 第三批落地快照）」；第二节～第六节为首轮结论留痕，数值冲突以第七节为准。**
> **完整 G2 复核与关单判定已另出报告：`docs/g2-final-report.md`（07:41 取样，本文全部历史快照结论均不外推至该报告）。**

---

## 一、范围与方法声明

### 1.1 纪律（与安卓复测报告、测试矩阵一致）

| 约束 | 落实 |
|---|---|
| 无 DevEco / 真机 / NAS | **只做静态源码核对**；未编译、未跑真机、未连 NAS，**不声称已编译/真机验证** |
| 每条"通过"须附证据 | 全部结论附 `文件:行号`；无证据一律不判通过（本文"待第三批"项即无实现证据） |
| 不改码/不改契约 | 本轮只读源码与文档，未修改任何文件；偏差登记缺陷单交团长裁决 |
| 被拒区段 | 安卓 `NasRepository.kt` 全篇、`ViewModels.kt` 901–1400 未读取/未推断/未绕过 |
| 缺陷单双端同编号 | 本文缺陷编号 `BUG-20261221-1NN`，影响端按模板标注；偶现不直接关单 |
| 版本基线 | 不写死版本；以 `docs/00-versions.md`（2026-12-21 核定）为准 |

### 1.2 执行口径

- 核对对象：`harmony/entry/src/main/ets/` 下 **46 个 .ets 文件、约 6482 行**（第一/二批已交付）。
- 12 条静态用例来自 test-matrix 中「执行方式=静态」的 TC 用例（工具提取核对：12 条，见 1.3）。
- 结论三态：**通过**（有代码证据且符合判定口径）/ **不通过**（有代码证据且违背口径）/ **待补**（源码中无对应实现，不计入本轮失败，须第三批后复核）。
- 第三批归属：A 网络客户端、B 领域服务编排(repository/)、C UI 页面、D 工程收尾(EntryAbility/接线)。

### 1.3 本轮 12 条静态用例清单（工具提取）

`TC-SRC-15`、`TC-SRC-17`、`TC-PLAY-20-B`、`TC-PLAY-20b-B`、`TC-LYRIC-01`、`TC-LYRIC-02`、`TC-LYRIC-16-B`、`TC-LYRIC-17-B`、`TC-DUP-01`、`TC-DUP-04`、`TC-DL-05`、`TC-UI-13-B`

---

## 二、12 条静态用例逐条核对

| 用例ID | 判定口径（矩阵） | 结论 | 证据（文件:行号） | 说明 |
|---|---|---|---|---|
| TC-SRC-15 | FN ID "mynas" → https://mynas.5ddd.com + 标记中继 | **通过** | `services/FnosApi.ets:182-187` | `!text.includes('.')` 且合法 ID 正则命中 → `host = ${text}.5ddd.com`、`baseUrl = https://${host}`、`isConnect:true`、`isFnId:true`；`CONNECT_SUFFIXES` 见 `:12`，`isConnectUrl` 见 `:147-155`。与 AC-SRC-15 逐字一致 |
| TC-SRC-17 | 用户显式 http 保留不强制升级；未填协议缺省补 https（CC-02 订正口径） | **部分通过 → 待补（SF-02）** | 符合：`services/FnosApi.ets:163-173`（`startsWith('http://')` 时 `baseUrl:url` 原样）、`:196-199`（无协议域名 `https://${text}`）；偏差：`services/OnlineMusicApi.ets:60` | FNOS 路径完全符合 CC-02；**Subsonic 客户端构造函数只做 trim/去尾斜杠，无"缺省补 https"与 scheme 校验**，CC-02 明文要求"FNOS/Subsonic 地址解析时按订正口径"。登记 SF-02 |
| TC-PLAY-20-B | Live/翻唱/伴奏不作为换源候选 | **待补（第三批-B）** | 全库检索无换源候选过滤实现；`core/DedupeEngine.ets:39-42` 的 live/伴奏词属去重噪音词，非换源语义 | 换源编排属第三批-B repository/，当前无代码证据，按纪律不判通过 |
| TC-PLAY-20b-B | 解析/缓存失败全程静默、仅日志 | **待补（第三批-B）** | 无换源静默策略实现；`services/ErrorMapper.ets:66-67` 已把 E-PLAY-005/006 文案置空（静默契约就绪） | 契约层就绪、实现层缺；第三批-B 后复核 |
| TC-LYRIC-01 | [offset:500] + 一行双时间戳均生成、整体偏移 500ms | **通过（纯函数层）** | `core/LrcParser.ets:75-78`（offset 大小写不敏感、':' 取值去 ']'）、`:81-98`（TIME_RE `g` 标志 + while 收集全部时间戳 + 逐个 push）、`:103`（按时间排序）、`:129-130`（自测示例 1 直接覆盖本 AC） | 返回 `offsetMs=500`；`indexAt` `:25-39` 以 `p = positionMs - offsetMs` 消费偏移。**遗留**：安卓"文件 offset + 用户手动 offset 叠加"由后续 LyricsRepository 负责（`:3` 明示），需第三批-B 复核 |
| TC-LYRIC-02 | 纯文本 10 行/200s → 每行约 20s 近似时间轴 | **通过** | `core/LrcParser.ets:111-125`（`total=durationMs`、`step=max(total-1000, rows*1000)/rows`）、`:133`（自测示例 4 覆盖算法） | 与安卓 `Lyrics.kt:82` 及矩阵判定口径一致；10 行 200s → step=19900ms（约 20s，AC 为约数） |
| TC-LYRIC-16-B | 自动匹配失败后下次播放可再次尝试（无永久跳过标记） | **待补（第三批-B）** | 无歌词自动匹配/失败重试实现 | 属第三批-B 编排层 |
| TC-LYRIC-17-B | 网络曲目不发 Range 读内嵌标签 | **待补（第三批-B）** | 无内嵌标签读取路径实现；`services/net/LocalStreamProxy.ets:204-206` 的 Range 透传是代理给 AVPlayer 的签名流，语义不同 | 属第三批-B；第三批实现后须专门核对网络曲目不触发额外 Range |
| TC-DUP-01 | 同名同大小同码率 → SAME_AUDIO 组 | **通过** | `core/DedupeEngine.ets:240-247`（`sizeSame&&durSame → SAME_AUDIO(0.97)`；`durSame&&mimeType同&&bitrate同&&标题≥0.90 → SAME_AUDIO(0.95)`）、`model/DedupeResult.ets:43`（`ceiling=0.35`，0.95/0.97 均可输出） | 逻辑与安卓一致。**覆盖缺口**：`:568-576` 自测示例未直接列出本 AC（示例 3 是 DUP-04），见 SF-04 |
| TC-DUP-04 | 128k/320k 组 keeper 为 320k | **通过** | `core/DedupeEngine.ets:122-130`（`qualityScore` 含 kbps 项）、`:445-457`（`keeperCompare` 以 `qualityScore(b)-qualityScore(a)` 降序）、`:572`（自测示例 3 明确 AC-DUP-04） | 证据链完整 |
| TC-DL-05 | 含非法字符/.. 的下载目录清洗后合法且不含 ".." | **通过** | `core/PathSanitizer.ets:38-47`（分段 + ILLEGAL_RE 转空格 + `filter(s!=='.' && s!=='..')` + 层级/长度限制 + 回落默认）、`:21-31`（trimDotsAndSpaces 去首尾点）、`:76`、`:78`（自测示例 2/4 直接覆盖 `../secret/..//x → secret/x`） | 与安卓 `DownloadFolder.sanitize` 口径一致；E-DL-003 文案在 ErrorMapper 就位 |
| TC-UI-13-B | 连续输入停顿 250ms 后才发起搜索 | **待补（第三批-C）** | 全库无 250ms 防抖实现（仅 `pages/Index.ets:42` 的 Toast duration=2500，`services/net/LocalStreamProxy.ets:189` 的 30000 超时，均无关） | 属第三批-C UI 搜索编排 |

### 2.1 静态用例统计

| 指标 | 数量 |
|---|---|
| 静态用例总数 | 12 |
| **通过** | **6**（TC-SRC-15 / LYRIC-01 / LYRIC-02 / DUP-01 / DUP-04 / DL-05） |
| **不通过** | **0**（无"有代码且违背口径"的用例） |
| **待补** | **6** = 部分通过 1（TC-SRC-17，SF-02）+ 无实现 5（PLAY-20-B / PLAY-20b-B / LYRIC-16-B / LYRIC-17-B / UI-13-B） |
| 本轮可静态判定项 | 7 条 → 6 通过、1 存在偏差 |
| 静态层通过率 | 严格口径 **6/12 = 50%**；本轮可判定口径 **6/7 ≈ 85.7%**。两种口径都列出，不合并粉饰 |

> 5 条"无实现"项**不计为本轮失败**：其对应功能点均属第三批交付范围，按矩阵 8.2/8.4"不得由未经执行的用例推导通过"判"待补"，第三批后逐条复核。

---

## 三、契约符合性抽查（H1 前两批）

### 3.1 core/ 六个纯算法模块自测示例覆盖核对

| 抽查点 | 自测示例覆盖 | 证据 | 结论 |
|---|---|---|---|
| AC-DUP-04（320k 为 keeper） | ✅ 明确列出 | `core/DedupeEngine.ets:572`（示例 3） | 符合 |
| AC-DUP-05（只重分组不重扫） | ✅ 明确列出 | `core/DedupeEngine.ets:573`（示例 4）；`buildGroups` `:463-464` 只 `pairs.filter`，不调用 `analyze` | 符合 |
| AC-DL-05（.. 剔除） | ✅ 明确列出 | `core/PathSanitizer.ets:76`（示例 2）、`:78`（示例 4） | 符合 |
| AC-LYRIC-01（offset + 双时间戳） | ✅ 明确列出 | `core/LrcParser.ets:129-130`（示例 1） | 符合（叠加语义待第三批，见 2 表备注） |
| AC-SRC-10（EXACT 不误伤） | ✅ 明确列出 | `core/LibraryFilter.ets:87`（示例 3）；`isExcludedFolder` `:54-62` EXACT 只判 `path===rule \|\| startsWith(rule+'/')` | 符合 |
| AC-FX-04（EQ 保存还原） | ✅ 明确列出 | `core/EqCodec.ets:249`（示例 5）；`parseEq` `:177-194` / `toEqString` `:197-203` / `effectiveEqDb` `:216-241` | 符合 |

**补充**：六个模块（DedupeEngine / EqCodec / LibraryFilter / LrcParser / PathSanitizer / Pinyin）**均带"纯函数自测示例"注释块**（`Pinyin.ets:164-172` 并声明 romanize 全拼为受限近似、精确全拼需变更单，与差异表平台等效登记一致）。自测示例为静态推演注释，**非可执行 Hypium 用例**；鸿蒙与安卓两端目前均无自动化测试源码，此为覆盖率缺口（沿用安卓复测结论）。

### 3.2 PlaybackController 落盘链路是否避开安卓 BUG-01

| 检查项 | 结论 | 证据 |
|---|---|---|
| save 是否 await 到真正落盘 | ✅ 是 | `playback/PlaybackController.ets:48-58`：`await store.put(...)` ×6 后 `await store.flush()`，注释 `:48` 明示"返回时数据已在磁盘"；类头 `:31`、`:3` 标注 "BUG-01 防护" |
| 节流合并 | ✅ 是 | `:333-344`（`scheduleSave` 1s 去抖，对齐安卓 SAVE_DEBOUNCE_MS=1000）；`:346-356` 抓快照 |
| release 前是否先落盘 | ✅ 类内是 | `:362-373`（`flushPendingSave` 取消定时器 + `await stateStore.save`）；`:375-379`（`shutdown` 先 `await flushPendingSave()` 再 `await playbackCore.release()`，注释"顺序不可颠倒"） |
| **生命周期接线是否闭合** | ❌ **否 → SF-01** | `shutdown`/`flushPendingSave` **零外部调用点**（工具检索仅定义与内部节流调用）；`entryability/EntryAbility.ets:43-46` 的 `onDestroy(): void` 只调 `playbackService.release()`；`services/PlaybackService.ets:195-208` 的 `release(): void` 为同步 fire-and-forget，内部只 `stopBackgroundTask().catch` 与 `player.release().catch`，**不触发任何落盘** |

**结论**：BUG-01 的**规避设计在 PlaybackController 类内完整正确**（await flush 后才 release，与安卓"saveState() 后立刻 scope.cancel()"相反），但**规避未在生命周期接线闭合**——退出路径没有调用 `shutdown()`，最终状态仍依赖 1s 节流定时器，进程被立即终止时定时器不会执行。这与安卓 BUG-01 属同类风险，登记 SF-01（高）。属第三批-D「EntryAbility/接线」范围，正是团长要求的"重点核落盘链路"发现。

### 3.3 LocalStreamProxy 的 206 起始校验与跨主机 302 拒绝

| 检查项 | 结论 | 证据 |
|---|---|---|
| Content-Range 起始校验 | ✅ 是 | `services/net/LocalStreamProxy.ets:239-249`（正则 `/bytes\s+(\d+)-/` 取起始，`return actual === expectedStart`）；`:130-139` 不匹配即回 502 + 关闭连接；`:118` `rangeStart()` 取请求位置 |
| 跨主机 302 拒绝 | ✅ 是 | `:210-218`：3xx 时取 `Location` 的 host 与 `stream.upstreamHost` 比较，不同则 `accepted:false`；`:122-128` 回 502 且**不携带凭证跳转**（`:123` 注释 SEC-07）；`:24` 定义 upstreamHost；`services/ErrorMapper.ets:74` 有 E-CRED-006 文案 |
| 请求资源释放 | ✅ 是 | `:233-235` `finally { request.destroy(); }` |
| **200 全量放行与响应头自相矛盾** | ❌ **→ SF-03** | `:219-220` 明确允许 `code===200`（"部分源无 Range 能力时回 200 全量，仍可播放"）；但 `:143-148` **无条件**写 `HTTP/1.1 206 Partial Content` 并带 `Content-Range: ${contentRange}`（200 时该值为空串），`:240-241` 对空 contentRange 放行。即谎报 206 + 空 Content-Range 头 |

**结论**：206 起始校验与跨主机 302 拒绝**均正确实现且符合契约**（TC-SEC-07 静态层可判支持、E-CRED-006/E-PLAY-004 文案就位）；但 200 放行分支存在响应头构造矛盾，登记 SF-03（中）。另注：安卓 `requirePartialContent`（NasClients.kt:180-195）对 200 是**拒绝**的，鸿蒙主动放宽为兼容设计，属"能力等效"口径下的行为差异，建议团长裁决是否需变更单登记该放宽。

### 3.4 ErrorMapper 与错误码单一事实源（XC-01 静态层）

- `services/ErrorMapper.ets:9-42` 定义 40+ 个 `E-*` 常量，覆盖网络 7 / 扫描 5 / 播放 6 / 凭据 7 / 下载 5 / 权限 3 类，与 `spec/error-and-analytics.md` 逐字一致（抽查 `:48-77` 文案全部匹配）。
- 静默类 E-PLAY-005/006 文案为空串（`:66-67`），符合"不弹 UI、仅日志"契约。
- **XC-01 静态层通过**；真机文案抽检列为 RT-13 待验（不属本轮静态范围）。

---

## 四、安卓复测 9 条缺陷在鸿蒙侧的规避状态

| 安卓缺陷 | 规避状态 | 依据（鸿蒙源码 文件:行号） | 说明 |
|---|---|---|---|
| BUG-01（高）onDestroy 兜底写盘被 cancel | **存在风险（SF-01）** | `playback/PlaybackController.ets:48-58, 362-379`（设计正确）；`entryability/EntryAbility.ets:43-46`、`services/PlaybackService.ets:195-208`（接线未闭合） | 类内 await flush 已规避，但 shutdown 零调用；须第三批-D 接线后复核。CC-01 第二节已明令"不得重蹈覆辙" |
| BUG-02（中）scanLocal 过期记录前缀错、曲库腐化 | **需第三批-B 实现后复核** | 全库无 `deleteStale`/过期清理逻辑（`services/store/RdbDatabase.ets` 的 `deleteByIds` `:401` 附近仅为通用删除）；曲库编排属第三批-B repository/ | 鸿蒙用 RDB 而非 SharedPreferences，无同型"前缀错配"结构，但**无实现即无证据**，按纪律不判已规避；第三批-B 须专门核对整源替换/过期删除是否保留已有曲目 |
| BUG-03（中）最近播放逗号拆条 | **已规避（结构性）** | `model/SavedPlayback.ets:20-59`（长度前缀 `nasmusic_ids_v1:` + `<len>:<id>`，兼容旧 `\n` 格式）；`playback/PlaybackController.ets:51`（`encodeIds`）、`:67`（`decodeIds`）；`services/store/RdbDatabase.ets:426-439` 最近播放走 `play_history` 表而非逗号拼接 | 含逗号/冒号/换行的 id 均不会被拆条；与安卓 #9 已修口径一致 |
| BUG-04（中）长度未知音源读尾抛 IOException 不切歌 | **需第三批-B 实现后复核** | 鸿蒙播放走 AVPlayer + 本地代理，无 `NasDataSource` 等价物；`services/net/LocalStreamProxy.ets:219-220` 允许 200 全量（对应"长度未知"场景），但 `:143-148` 响应头矛盾（SF-03） | 与安卓缺陷非同型路径；200 分支正是需重点复核处，第三批-B 后判定 |
| BUG-05（低）Manifest 注释与 #5 行为不符 | **已规避（无对应面）** | 鸿蒙 `module.json5` 无同类注释；`services/FnosApi.ets:163-173` 保留显式 http，符合 CC-02；`services/OnlineMusicApi.ets:60` 缺缺省补 https（SF-02） | 文档层不适用；但 CC-02 口径在 Subsonic 侧未完全落地，见 SF-02 |
| BUG-06（低）歌词手势用整屏高度 | **需第三批-C 实现后复核** | 当前 UI 仅 `pages/Index.ets` / `pages/SourceSettings.ets` 骨架，无歌词展开页与手势 | 第三批-C 后按 BoxWithConstraints 窗口高度核对 |
| BUG-07（低）effectChain.release 未持锁竞态 | **已规避（结构性）** | `playback/AudioEffectEngine.ets:45-49, 63-74, 96-102, 115-121`：`attach`/`apply`/`release` 全为同步 `void`，三档引擎无异步任务投递；默认 Noop 保底（`:167` 示例） | 无"IO 线程排队 attach 与 release 竞态"的结构前提；DSP 增强档还原度仍待 Q-01 用户确认 |
| BUG-08（低）睡眠定时 isPlaying TOCTOU | **需第三批-C 实现后复核** | 全库无睡眠定时器实现（仅 `playback/PlaybackController.ets:98` 的 `saveTimer` 为写盘节流，无关）；`playback/AvSessionBridge.ets:77,81` 有 `playbackStore.isPlaying` 守卫但属 AVSession 命令处理 | 第三批-C 实现定时器后须核"只暂停不反播"守卫的原子性 |
| BUG-09（低/待真机）并发缓存互关共享 browser | **已规避（结构性）** | `services/net/LocalStreamProxy.ets:195, 233-235` 每请求 `http.createHttp()` + `finally request.destroy()`，无共享 browser 实例；`services/FnosApi.ets` 无 browserFor 缓存概念 | 鸿蒙无"共享 NasBrowser 被多方 close"的结构前提；真机并发项仍列 RT-03/RT-11 |

**汇总**：已规避 4 条（BUG-03/05/07/09，结构性）、存在风险 1 条（BUG-01 → SF-01）、需第三批实现后复核 4 条（BUG-02/04/06/08）。

---

## 五、遗留静态缺陷单（双端同编号）

> 编号 `BUG-20261221-1NN`；影响端按模板标注；本轮**不改码**，交团长裁决/第三批修复。状态均为"待确认→已复现（静态证据）"，未执行复测。

### BUG-20261221-101 · 高 · 退出路径未触发播放记忆落盘，BUG-01 规避接线未闭合

- **影响端**：鸿蒙（安卓侧对应 BUG-01，双端同现象不同编号语义，此处按双端同编号规则登记为鸿蒙侧新缺陷）
- **来源用例**：TC-PLAY-10 / TC-SET-05 / DC-04；对应 AC-PLAY-10 / AC-SET-05；CC-01 第二节
- **前置**：播放进行中、节流窗口（1s）内应用退出/进程被终止
- **复现步骤**：① 播放到非零点 → ② 在 1s 节流窗口内上划终止应用 → ③ 重新打开
- **期望**：队列、位置、循环/随机模式、当前曲目完整恢复（最终状态已落盘）
- **实际（静态证据）**：`PlaybackController.shutdown()`（`:376-379`）先 await flush 再 release，设计正确，但工具检索确认 `shutdown`/`flushPendingSave` **零外部调用点**；`EntryAbility.onDestroy(): void`（`:43-46`）仅调 `playbackService.release()`；`PlaybackService.release(): void`（`:195-208`）同步 fire-and-forget 且不触发落盘。最终落盘仅由 `scheduleSave` 的 `setTimeout`（`:338-343`）保证，进程立即终止时不执行。
- **日志/证据**：源码行号如上；`hilog` DOMAIN 0x4E4D（无任何 shutdown 相关调用日志）
- **影响面**：所有用户的播放记忆；"与安卓最终版功能一样"判定中 AC-PLAY-10/SET-05 无法满足
- **修复方向（不改码）**：第三批-D 在退出/销毁生命周期接入 `await playbackController.shutdown(context)`；若回调签名限制无法 await，需在 `onDestroy` 前同步落盘或使用可持续任务保证异步完成
- **状态**：已复现（静态）· 待第三批-D 修复后复测

### BUG-20261221-102 · 中 · Subsonic 地址解析缺"缺省补 https"，未完成 CC-02 双端同步

- **影响端**：鸿蒙（CC-02 订正口径落地项）
- **来源用例**：TC-SRC-17；AC-SRC-17（CC-02 订正版）；`05-变更单CC-02.md:17`
- **前置**：用户在在线音源设置中只填主机名/IP 不带协议
- **复现步骤**：① `pages/SourceSettings.ets:47` 构造 `new OnlineMusicApi(this.baseUrl, ...)` → ② `OnlineMusicApi.ets:60` 仅 trim/去尾斜杠 → ③ 发请求
- **期望**：未填协议时缺省补 https（CC-02）；显式 http 保留
- **实际（静态证据）**：`services/OnlineMusicApi.ets:53-65` 构造函数**无任何 scheme 归一化/校验**；无 `http://`/`https://` 时 `endpoint()`（`:68-70`）拼出的 URL 缺协议。FNOS 路径 `services/FnosApi.ets:163-173,196-199` 已符合 CC-02，仅 Subsonic 侧未落地。
- **影响面**：公网/局域网 Subsonic 音源地址无协议时无法连接；CC-02"双端同步"未闭合
- **修复方向（不改码）**：第三批-A 网络客户端接线时，为 Subsonic 增加与 FNOS 一致的协议归一化（显式保留、缺省补 https、scheme 校验），并回填差异表 SRC-17 同步状态
- **状态**：已复现（静态）· 待第三批-A 修复后复测

### BUG-20261221-103 · 中 · LocalStreamProxy 对 200 全量放行却硬编码 206 状态行与空 Content-Range

- **影响端**：鸿蒙
- **来源用例**：TC-SEC-07 / DC-02（间接）；对应 E-PLAY-004、安卓 `requirePartialContent` 行为对照
- **前置**：上游 FNOS/中继忽略 Range、返回 `200` 全量且无 `Content-Range` 头
- **复现步骤**：① `fetchUpstream` `:219-220` 允许 `code===200` → ② `contentRange=''` → ③ `validateContentRange` `:240-241` 对空值放行 → ④ `:143-148` 构造 `HTTP/1.1 206 Partial Content` + `Content-Range: \r\n`（空）
- **期望**：要么按 200 全量语义回 `HTTP/1.1 200 OK` 且不带 Content-Range；要么按安卓口径拒绝 200 并给出"不支持拖动播放"提示
- **实际（静态证据）**：状态行谎报 206 且携带空 `Content-Range` 头，AVPlayer 可能按 206 语义解析失败或错位
- **影响面**：无 Range 能力音源的播放可用性（静态层定性，真机表现待 RT-03/RT-13）
- **修复方向（不改码）**：按上游实际 code 分支构造响应头；200 全量时省略 Content-Range 并使用 200 状态行。另请团长裁决"放宽 200"是否需变更单登记为平台等效差异
- **状态**：已复现（静态）· 待第三批-A/真机复核

### BUG-20261221-104 · 低 · core/ 自测示例未直接覆盖 AC-DUP-01（覆盖缺口，非功能缺陷）

- **影响端**：鸿蒙（测试资产）
- **来源用例**：TC-DUP-01
- **期望**：六个 core 模块自测示例覆盖团长抽查点及 AC-DUP-01 判定
- **实际（静态证据）**：`core/DedupeEngine.ets:568-576` 示例 1/2 覆盖 EXACT、示例 3 覆盖 AC-DUP-04、示例 4 覆盖 AC-DUP-05，**未列出"同名同大小同码率 → SAME_AUDIO"**；但代码 `:240-247` 逻辑完整且 `model/DedupeResult.ets:43` ceiling=0.35 允许输出，故 TC-DUP-01 判通过
- **影响面**：仅测试资产覆盖度，不影响功能判定
- **修复方向（不改码）**：补一条自测示例/Hypium 用例；或由 Q1 在 G2 完整复核时补充
- **状态**：待补（低，不阻断）

---

## 六、G2 静态层结论

### 6.1 静态层通过率

| 口径 | 数值 |
|---|---|
| 12 条静态用例 | **通过 6 / 不通过 0 / 待补 6** |
| 严格通过率 | **6/12 = 50%** |
| 本轮可判定项（7 条，排除 5 条第三批未实现） | **6/7 ≈ 85.7%** |
| 契约符合性抽查 | 6 个 AC 自测示例覆盖点**全部符合**；PlaybackController 落盘**设计符合、接线不符合**；LocalStreamProxy 206/302**符合**、200 分支**存在矛盾**；XC-01 错误码文案**符合** |

> 说明：50% 并非"一半失败"——其中 5 条是第三批尚未交付的功能点（矩阵中已标"静态"是因纯逻辑可判，但实现归第三批），按纪律判"待补"而非"不通过"；团长要求"哪些必须等第三批完成后才能判定"即此 5 条 + 6.3 各项。

### 6.2 遗留静态缺陷清单

| 编号 | 严重度 | 摘要 | 归属 |
|---|---|---|---|
| BUG-20261221-101 | 高 | 退出路径未触发落盘，BUG-01 规避接线未闭合 | 第三批-D |
| BUG-20261221-102 | 中 | Subsonic 缺缺省补 https，CC-02 未双端同步 | 第三批-A |
| BUG-20261221-103 | 中 | LocalStreamProxy 200 放行却谎报 206 + 空 Content-Range | 第三批-A / 真机 |
| BUG-20261221-104 | 低 | 自测示例未直接覆盖 AC-DUP-01 | Q1 G2 复核时补 |

**另需团长裁决**：鸿蒙 `LocalStreamProxy.ets:219-220` 主动放宽 200 全量（安卓 `requirePartialContent` 拒绝 200），属"能力等效"下的行为差异，是否需变更单登记并同步差异表/安卓侧说明。

### 6.3 必须等第三批完成后才能判定的项

| 项 | 关联 | 第三批归属 |
|---|---|---|
| 5 条待补静态用例（PLAY-20-B / PLAY-20b-B / LYRIC-16-B / LYRIC-17-B / UI-13-B） | 换源策略、静默策略、歌词重试、网络曲目不发 Range、250ms 防抖 | B（编排）/ C（UI） |
| BUG-20261221-101 落盘接线 | EntryAbility/接线 | D |
| BUG-20261221-102 Subsonic 协议归一化 | 网络客户端接线 | A |
| BUG-20261221-103 200 分支响应头 | 网络客户端 + 真机 | A + RT-03 |
| 安卓 BUG-02 曲库过期清理 / BUG-04 长度未知 EOF / BUG-06 歌词窗口手势 / BUG-08 睡眠定时守卫 | 规避状态复核 | B / C |
| TC-LYRIC-01「文件 offset + 用户 offset 叠加」 | LyricsRepository | B |
| 差异表 Q-01 DSP 还原度、AC 真机项 15 组 RT-01~15 | 真机验收 | 用户 DevEco 环境 |

### 6.4 静态层整体结论

- **已完成**：第一/二批交付的 core 六纯算法模块、PlaybackController 落盘模型、LocalStreamProxy 206/302 校验、ErrorMapper 错误码，静态核对**主体符合契约**，六个 AC 抽查点全部有自测示例覆盖且逻辑正确。
- **静态层不可判"通过"**：存在 1 条高危接线缺口（BUG-20261221-101），直接触及"与安卓最终版功能一样"的播放记忆主路径；2 条中危偏差需第三批-A 落地；4 条安卓缺陷规避状态需第三批后复核。
- **按 test-matrix 8.2 判定规则**：当前属**部分对齐（不可交付）**——静态层存在未通过/待补项与未关闭高危缺陷，且真机项（RT-01~15）全部未执行。**不得据本报告称"鸿蒙端已与安卓最终版功能一样"**。
- 第三批完成后团长再派完整 G2 复核，届时逐条回填证据并复算通过率。

---

### 编制声明

- 本轮**只做静态源码核对**，未连接 DevEco / 真机 / NAS，未编译、未执行任何真机用例，**不声称已编译或真机验证**。
- 每条"通过"均附 `文件:行号`；无实现证据的项一律判"待补"，未由未经执行的用例推导通过。
- 未修改任何代码、契约或文档；4 条偏差登记为双端同编号缺陷单，偶现不直接关单。
- 冻结基线含 CC-02；后续契约变更须走 CC-03 并同步 PRD/契约/差异表/矩阵后重新判定。

---

## 七、第二轮复测回填（Q1 · 第三批落地快照）

> 本节为**新增复核记录**，第二节～第六节为 2026-12-21 首轮结论，保留不改以留痕；若数值冲突，**以本节为准**。
> 触发：H1 第三批-A/B 已落地一批文件并针对首轮缺陷单做了修复；Q1 依 Task #26 前半段执行静态缺陷修复验证。
> 纪律不变：只做静态源码核对 + 纯逻辑等价建模，未连 DevEco/真机/NAS，不声称已编译或真机验证；不改任何代码、契约、矩阵；每条结论附 `文件:行号`。

### 7.1 快照声明与范围

| 项 | 值 |
|---|---|
| 快照时间 | 2026-12-22 07:28（本机文件 mtime 最晚值） |
| 源码规模 | `harmony/entry/src/main/ets/` **48 个 .ets**（首轮 46 个） |
| 本轮新增/改动文件 | `core/UrlNormalizer.ets`(07:24)、`services/net/WebDavClient.ets`(07:25)、`services/net/SmbClient.ets`(07:25)、`services/net/LocalStreamProxy.ets`(07:26)、`playback/PlaybackLifecycle.ets`(07:27)、`repository/StreamUriResolver.ets`(07:27)、`core/DedupeEngine.ets`(07:27)、`services/OnlineMusicApi.ets`(07:28)、`playback/PlaybackCore.ets`(07:28)、`repository/NasScanner.ets`(07:28) |
| **快照有效性边界** | 第三批任务 #19/#20/#21 仍 `in_progress`、#22/#23 `pending`，H1 正在写；本节结论**仅对该时间点的源码成立**，文件再变动须重新取样。**取样期间 H1 持续写入（07:29–07:31 又新增 11 个文件），最新补充取样见 7.9，7.3/7.7/7.8 的数值以 7.9 为准** |
| 未覆盖 | 安卓 `data/NasRepository.kt` 全篇、`ui/ViewModels.kt` 901–1400 仍为被拒区段，未读取/未推断/未绕过 |

### 7.2 首轮 4 条缺陷单复测结论

| 编号 | 严重度 | 复测结论 | 证据（文件:行号） | 复测判定 |
|---|---|---|---|---|
| BUG-20261221-101 | 高 | **部分修复，缺陷未关闭** | 修复侧：`playback/PlaybackLifecycle.ets:28-114` 新增应用级单例，`:34-42` `flushOnBackground()` 退后台前置落盘、`:45-50` `beginShutdown()` 同步触发、`:57-75` `runShutdown()` 先 `startKeepAlive` 再 `await playbackController.shutdown(context)`、`:78-97` AUDIO 持续任务保活、`:113-114` 模块级 `export const` 强持有 Promise；设计完整且注释直接引用本缺陷号 `:1`。<br>缺口侧：全库固定串检索 `playbackLifecycle.` / `flushOnBackground(` / `beginShutdown(` / `shutdownPromise(` **外部调用点均为 0**；`entryability/EntryAbility.ets:34-37` `onBackground()` 仅有日志、`:43-46` `onDestroy()` 仍只调 `playbackService.release()`（该文件 mtime 2026-11-24，未改动）；`services/PlaybackService.ets:195-208` `release(): void` 同步 fire-and-forget，不触发落盘。另 `repository/StreamUriResolver.ets:70` `bindToController()` 亦为**零外部调用点** | **未关闭（高）**，归属第三批-D 接线；设计层已满足"不把正确性寄托在 timer 上"，但退出链路仍不通，AC-PLAY-10 / AC-SET-05 静态层不能判通过 |
| BUG-20261221-102 | 中 | **主口径已修复** | `core/UrlNormalizer.ets:19-31` `normalizeBaseUrl` 显式 http/https 保留（`:10-13` `hasExplicitScheme`）、缺省补 https（`:24-26`）、去尾斜杠；`:47-56` `isValidHost`；`services/OnlineMusicApi.ets:7` 引入、`:62-68` 构造函数调用并做 `E-NET-006` 校验（`:66` `messageFor(ErrorCodes.NET_BAD_HOST)`）；`services/net/WebDavClient.ets:12,153` 复用同一口径；`services/net/WebDavClient.ets:268` 自测示例明示 CC-02 显式 http 不升级 | **已关闭（静态层主口径）**；附带边界偏差 BUG-20261221-108；真机连接行为列 RT-03 |
| BUG-20261221-103 | 中 | **已修复且按团长裁决对齐安卓** | `services/net/LocalStreamProxy.ets:5-6` 注释明示"对齐而非放宽"；`:221-226` 上游 `200` 一律 `reject(E-PLAY-004 文案)`；`:227-230` 非 206 拒绝；`:232-234` 空 `Content-Range` 拒绝；`:125-132` 拒绝时走 `writeProxyError`（`:249-257` 回 `HTTP/1.1 502 Bad Gateway`，不含空 Content-Range）；`:260-270` `validateContentRange` 空值返回 false；`:143-150` 响应头只在 accepted 分支构造 206；跨主机 302 拒绝 `:212-220` 保留；`:243-245` `finally request.destroy()` 保留 | **已关闭（静态层）**；AVPlayer 对 502 的真机表现列 RT-03/RT-13 待验 |
| BUG-20261221-104 | 低 | **已补覆盖** | `core/DedupeEngine.ets:575-578` 自测示例 6 明确标注「AC-DUP-01（BUG-20261221-104 补覆盖）」，给出 `sizeSame&&durSame → SAME_AUDIO(0.97)` 与 `buildGroups` 的 keeper 判定 | **已关闭** |

**汇总**：4 条中 **3 条静态层关闭**（102/103/104）、**1 条仍未关闭且为高危**（101，缺接线）。

### 7.3 12 条静态用例第二轮结论（07:28 取样 · **数值已被 7.9 取代**，保留留痕）

| 用例ID | 首轮 | 第二轮 | 变化依据 |
|---|---|---|---|
| TC-SRC-15 | 通过 | **通过** | 无变化，`services/FnosApi.ets:182-187` |
| TC-SRC-17 | 部分通过→待补(SF-02) | **通过（主口径）** | `core/UrlNormalizer.ets:19-31` + `services/OnlineMusicApi.ets:62-68`；CC-02 双端口径落地。附带边界偏差 BUG-20261221-108（不属本用例判定口径） |
| TC-PLAY-20-B | 待补 | **待补（第三批-B）** | 全库无换源候选过滤实现；`repository/NasScanner.ets` 为扫描编排，非换源编排 |
| TC-PLAY-20b-B | 待补 | **待补（第三批-B）** | 无换源静默策略实现；`services/ErrorMapper.ets:66-67` 静默文案仍在 |
| TC-LYRIC-01 | 通过 | **通过** | 无变化，`core/LrcParser.ets:75-130`；「文件 offset + 用户手动 offset 叠加」仍待第三批-B LyricsRepository |
| TC-LYRIC-02 | 通过 | **通过** | 无变化，`core/LrcParser.ets:111-125` |
| TC-LYRIC-16-B | 待补 | **待补（第三批-B）** | 无歌词自动匹配/失败重试实现 |
| TC-LYRIC-17-B | 待补 | **待补（第三批-B）** | 无内嵌标签读取路径 |
| TC-DUP-01 | 通过 | **通过** | `core/DedupeEngine.ets:240-247` 逻辑未变，自测示例已补齐 |
| TC-DUP-04 | 通过 | **通过** | 无变化，`:572` |
| TC-DL-05 | 通过 | **通过** | 无变化，`core/PathSanitizer.ets:38-47` |
| TC-UI-13-B | 待补 | **待补（第三批-C）** | 全库检索无 250ms 防抖；仅 `playback/PlaybackController.ets:29` 的 `SAVE_DEBOUNCE_MS=1000`（写盘节流，语义不同） |

| 指标 | 首轮 | 第二轮 |
|---|---|---|
| 通过 / 不通过 / 待补 | 6 / 0 / 6 | **7 / 0 / 5** |
| 严格通过率 | 6/12 = 50% | **7/12 ≈ 58.3%** |
| 本轮可判定项（排除 5 条第三批未实现） | 6/7 ≈ 85.7% | **7/7 = 100%** |

> **重要**：7/7 仅代表「已有实现的静态用例口径全部达成」，**不等于静态层无缺陷**——7.5 新增 4 条偏差均出现在用例矩阵未直接覆盖的边界与数据一致性路径；且 TC-SRC-21-A 的静态部分本轮额外核对为**不通过**（见 7.5 BUG-20261221-107），不计入上述 12 条统计。

### 7.4 契约符合性抽查更新（新增文件）

| 抽查点 | 结论 | 证据 |
|---|---|---|
| PlaybackController 落盘链路避开安卓 BUG-01 | **类内仍符合、接线仍不符合** | `playback/PlaybackController.ets:48-58, 362-379` 未变；`playback/PlaybackLifecycle.ets:57-75` 补了编排层但零调用点（BUG-101） |
| LocalStreamProxy 206 起始校验 | **符合** | `services/net/LocalStreamProxy.ets:130-141, 231-234, 260-270`；空 Content-Range 由「放行」改为「拒绝」，比首轮更严 |
| LocalStreamProxy 跨主机 302 拒绝 | **符合** | `:212-220`，`:122-132` 回 502 不带凭证跳转 |
| UrlNormalizer 与 CC-02 双端口径 | **主口径符合、边界不符合** | `core/UrlNormalizer.ets:19-31, 65-73`；`ftp://` 边界见 BUG-20261221-108 |
| NasScanner 安卓 BUG-02 规避 | **部分规避，且引入新偏差** | `repository/NasScanner.ets:1-4` 注释明示 BUG-02 规避；`:98-112` 单源异常 catch 后保留上次曲库并报 `E-SCAN-001`；`:271-284` `applyScanResults` 空结果不删库、取消不写回；`stableSongId` `:30-33` 保证 id 跨扫描稳定。但 `:279-281` 的整源删除→重建→purge 顺序产生 BUG-105/106 |
| core/ 六个 AC 自测示例覆盖 | **仍 6/6 符合**，且 AC-DUP-01 缺口已补 | 首轮 3.1 表 + `core/DedupeEngine.ets:575-578` |
| XC-01 错误码文案 | **符合** | `services/ErrorMapper.ets:53` E-NET-006 = '服务器地址格式不正确'，与 `spec/error-and-analytics.md:30` 一致；`services/OnlineMusicApi.ets:66` 正确引用 |

### 7.5 第二轮新发现偏差（缺陷单 · 双端同编号）

> 均为**一条一现象**，带复现步骤/期望/实际/日志证据/影响面/修复方向；本轮不改码，交团长裁决。状态均为「已复现（静态 + 纯逻辑建模）· 待复测」。

#### BUG-20261221-105 · 高 · 音源成功重扫后收藏状态全部清零

- **影响端**：鸿蒙（数据一致性；安卓对照 `data/MusicRepository.kt:343` `isFavorite = merged.isFavorite || other.isFavorite` 合并保真；`docs/architecture.md:147` 明确收藏落 `Song.isFavorite` 与安卓一致）
- **来源用例**：TC-FAV-03 / AC-FAV-03（"重启后保持"）、RT-07；关联 TC-SRC-04~07
- **前置**：某网络音源曲目已收藏，且该源可成功重扫（扫描结果非空）
- **复现步骤**：① 收藏 `s:src1:/a.mp3` → ② 触发该源重扫成功 → ③ 查看收藏列表
- **期望**：曲目仍在，`isFavorite` 保持 1（id 稳定、仅元数据刷新）
- **实际（静态证据 + 建模）**：`repository/NasScanner.ets:279` `await rdbDatabase.deleteSongsBySourceId(sourceId)` 先删光该源全部行 → `:280` `putSongs(songs)` 用 `emptySong()/baseSong()` 构造的 `isFavorite=false`（`model/Song.ets:46`）重建；`services/store/RdbDatabase.ets:150-172` `songToBucket` 把 `'isFavorite': song.isFavorite ? 1 : 0` 写回，`songs` 表 `:42` 默认 0，无外键级联（`:49-59`）。纯逻辑建模场景 A：重扫前后曲目不变，收藏总数由 2 → **0**
- **日志/证据**：`hilog` DOMAIN 0x4E4D，`NasScanner` 无任何收藏保真日志；源码行号如上
- **影响面**：所有 NAS/在线音源用户的收藏；每次自动重扫/连通恢复重扫（`repository/NasScanner.ets:348-349`）都会静默清空收藏，直接违反 AC-FAV-03 与"与安卓最终版功能一样"口径
- **修复方向（不改码）**：改为按 id upsert 并在写入前合并旧行的 `isFavorite`（或把收藏拆到独立 `favorites` 表，`:68-71` 已存在该表但未使用）；删除范围限定为「本次成功扫描未覆盖的旧 id」
- **状态**：已复现（静态 + 建模）· 待第三批-B 修复后复测

#### BUG-20261221-106 · 高 · 成功重扫误删仍在曲库中的曲目之歌单引用

- **影响端**：鸿蒙
- **来源用例**：TC-SRC-13（联动清引用语义）、AC-FAV-01/AC-FAV-07（歌单完整性）、TC-SRC-21-C
- **前置**：歌单含有该源曲目，该源重扫成功且曲目仍存在
- **复现步骤**：① 歌单加入 `s:src1:/a.mp3` → ② 该源成功重扫（曲目集合不变） → ③ 打开歌单
- **期望**：曲目仍在，歌单引用完整（仅当曲目真正从曲库消失才清引用）
- **实际（静态证据 + 建模）**：`repository/NasScanner.ets:281` 在 `putSongs` **之后**调 `purgeSourceFromPlaylists(sourceId)`；而 `services/store/RdbDatabase.ets:402-421`（07:31 取样行号；07:28 取样为 `:387-405`）的实现是「先 `SELECT id FROM songs WHERE sourceId = ?`（`:404-406`），再 `DELETE FROM playlist_songs WHERE songId IN (...)`（`:417-419`）」——此时查到的正是**刚重建、仍然存在的曲目 id**，于是把它们的歌单引用全删。纯逻辑建模场景 A：purge 命中 2 个 id，歌单引用由 1 → **0**
- **日志/证据**：`hilog` 无歌单引用删除审计；`RdbDatabase.ets:54-59` `playlist_songs` 无外键/级联，删除只能由该 SQL 触发
- **影响面**：每次成功重扫清空该源曲目在所有歌单中的成员关系；歌单看似存在但内容为空
- **修复方向（不改码）**：把引用清理限定为「旧曲库 id 集合 − 新曲库 id 集合」的差集；或在整源替换前先取旧 id 快照，替换后按差集删 `playlist_songs`
- **状态**：已复现（静态 + 建模）· 待第三批-B 修复后复测

#### BUG-20261221-107 · 中 · 断连清库与清歌单引用顺序颠倒，清引用恒为空操作

- **影响端**：鸿蒙
- **来源用例**：**TC-SRC-21-A（静态+真机）静态部分 → 不通过**；AC-SRC-21（`prd.md:623` 明确"歌单引用与播放队列中该源曲目被移除"）
- **前置**：音源 X 由连通翻转为断开，进入网络音源列表触发探测
- **复现步骤**：① 歌单含 X 源曲目 → ② X 断连 → ③ 进入列表探测触发 `onConnectivityFlip(sourceId, false)` → ④ 检查 `playlist_songs`
- **期望**：X 源曲库清空、歌单引用移除、队列移除、全程无提示
- **实际（静态证据 + 建模）**：`repository/NasScanner.ets:337` 先 `deleteSongsBySourceId` → `:338` 再 `purgeSourceFromPlaylists`；后者依赖从 `songs` 表反查该源 id（`services/store/RdbDatabase.ets:404-406`，07:31 取样），此时表内已无该源行 → ids 为空 → `:414-420` 循环零次。纯逻辑建模场景 B：purge 命中 0 个 id，残留 **1 条悬挂引用**
- **日志/证据**：`:340` 仅记录 `source offline: library purged silently`，掩盖了引用未清
- **影响面**：断连后歌单出现指向已删 songId 的悬挂行，播放全部/歌单详情可能取到空条目；AC-SRC-21 静态部分不满足，"与安卓最终版功能一样"判定受阻
- **修复方向（不改码）**：调换顺序（先 purge 再删 songs），或让 purge 接受显式 id 快照/改为按 `playlist_songs` 与 `songs` 差集清理
- **状态**：已复现（静态 + 建模）· 待第三批-B 修复后复测

#### BUG-20261221-108 · 低 · 非 http(s) 显式协议被当作"缺省"补 https，产生畸形地址且不拦截

- **影响端**：鸿蒙（CC-02 对齐项边界）
- **来源用例**：TC-SRC-17 主口径已通过，本条为其未覆盖的边界（建议 G2 完整复核时补 `TC-SRC-17b`，**本轮不改矩阵**）
- **前置**：用户在在线音源地址中填入 `ftp://nas.example.com` 等合法但非 http(s) 的 scheme
- **复现步骤**：① 构造 `new OnlineMusicApi('ftp://nas.example.com', ...)` → ② `core/UrlNormalizer.ets:24-26` `hasExplicitScheme` 为 false → 补 `https://` → ③ `:47-56` `isValidHost` → ④ `services/OnlineMusicApi.ets:87` 拼 `/rest/ping.view`
- **期望**：按安卓最终版 `data/OnlineMusicApi.kt:44-53` 的 `Uri.parse(s)` + scheme 校验抛出「在线音源地址格式不正确」，不给畸形 URL 发请求
- **实际（静态证据 + 建模）**：`normalizeBaseUrl` 只判 `http://`/`https://` 前缀，其他 scheme 一律走 `\`https://${text}\``；`hostOf()`（`:34-44`）对 `https://ftp://nas.example.com` 取 `rest='ftp://nas.example.com'` → `split('/')[0]='ftp:'` → `split(':')[0]='ftp'`，正则 `^[A-Za-z0-9.\[\]:_-]+$` 放行，故 `services/OnlineMusicApi.ets:65-68` 的 `isValidHost` 校验也通过。纯逻辑建模场景 C：输出 `https://ftp://nas.example.com`、`isValidHost=True`、endpoint `https://ftp://nas.example.com/rest/ping.view?...`
- **日志/证据**：`services/OnlineMusicApi.ets:66` 的 `E-NET-006` 分支不会进入；`spec/error-and-analytics.md:30` E-NET-006 定义为「DNS/主机格式错误」，与本协议边界不同
- **影响面**：仅错误输入路径，产生不可达 URL 与含糊的网络报错文案；不影响正常 http/https 与缺省补 https 主口径
- **修复方向（不改码）**：识别 `://` 后再判 scheme 白名单，非 http/https 直接给中文格式错误提示；并在自测示例中补该边界
- **状态**：已复现（静态 + 建模）· 待第三批-A 修复后复测

### 7.6 纯逻辑等价建模验证（本轮执行）

- 方法：Python 内存 SQLite 复刻 `RdbDatabase` 的表结构、`deleteSongsBySourceId` / `putSongs` / `purgeSourceFromPlaylists` 的顺序语义，以及 `UrlNormalizer.normalizeBaseUrl` / `hostOf` / `isValidHost` 的纯函数逻辑；**仅建模源码描述的顺序，不执行项目代码、不连 NAS、不编译**。
- 结果：**4 个场景（A 成功重扫 / B 断连清库 / C 四个协议输入）全部复现静态推演预期**，断言通过：
  - 场景 A：收藏总数 2→0、歌单引用 1→0、purge 命中 2 个仍存在 id；
  - 场景 B：purge 命中 0、残留悬挂引用 1；
  - 场景 C：`http://...` 保留、`nas.example.com:5666/` → `https://nas.example.com:5666`、`https://x.example/` 去尾斜杠、`ftp://...` → `https://ftp://...` 且 `isValidHost=True`。
- **口径声明**：建模只能证明「按该顺序/该纯函数语义执行会得到上述结果」，**不能替代 DevEco 编译或真机 RDB 行为验证**；真机项仍列 RT-03/RT-07/RT-13。

### 7.7 安卓复测 9 条缺陷 · 鸿蒙规避状态更新（07:28 取样 · **已被 7.9 取代**，保留留痕）

| 安卓缺陷 | 首轮 | 第二轮 | 依据 |
|---|---|---|---|
| BUG-01 记忆落盘被 cancel | 存在风险 | **仍存在风险（BUG-101 未关闭）** | 编排层已补但零接线，见 7.2 |
| BUG-02 曲库腐化 | 需第三批-B 复核 | **部分规避，但引入 3 条新偏差（105/106/107）** | `repository/NasScanner.ets:98-112, 271-284` 空结果/异常/取消保护到位，`stableSongId:30-33` id 稳定；但成功重扫的整源删除重建顺序造成收藏与歌单引用损坏 |
| BUG-03 逗号拆条 | 已规避 | **已规避（无变化）** | `model/SavedPlayback.ets:20-59`、`services/store/RdbDatabase.ets` `play_history` 表 |
| BUG-04 长度未知 EOF 不切歌 | 需第三批-B 复核 | **已规避（结构性，静态层）** | `services/net/LocalStreamProxy.ets:221-234` 200 全量/空 Content-Range 一律拒绝，与安卓 `requirePartialContent` 对齐；鸿蒙无 `NasDataSource` 等价读尾路径；AVPlayer 对 502 的真机行为待 RT-03 |
| BUG-05 Manifest 注释残留 | 已规避 | **已规避（CC-02 落地）** | `core/UrlNormalizer.ets:1-6`、`services/OnlineMusicApi.ets:62-68`；附带 BUG-108 边界 |
| BUG-06 歌词手势窗口高度 | 需第三批-C 复核 | **仍需第三批-C 复核** | 无歌词展开页/手势实现 |
| BUG-07 音效链竞态 | 已规避 | **已规避（无变化）** | `playback/AudioEffectEngine.ets` attach/apply/release 同步 void |
| BUG-08 睡眠定时 TOCTOU | 需第三批-C 复核 | **仍需第三批-C 复核** | 无睡眠定时器实现 |
| BUG-09 共享 browser 互关 | 已规避 | **已规避（无变化）** | `services/net/LocalStreamProxy.ets:197,243-245` 每请求独立 `createHttp()` + `finally destroy()` |

**汇总**：已规避 5（03/04/05/07/09）、存在风险 1（01）、需第三批-C 复核 2（06/08）、部分规避且引入新偏差 1（02）。

### 7.8 第二轮遗留项与判定

| 项 | 状态 |
|---|---|
| BUG-20261221-101（高） | **未关闭**，待第三批-D 在 `EntryAbility.onBackground/onDestroy` 接入 `playbackLifecycle.flushOnBackground()` / `beginShutdown(this.context)`，并接入 `streamUriResolver.bindToController()`；接线后 Q1 复测 |
| BUG-20261221-105/106/107（高/高/中） | 新发现，待第三批-B 修复后复测；三者同源（整源替换顺序），建议一并处置但**分别关单** |
| BUG-20261221-108（低） | 新发现，待第三批-A 修复后复测 |
| 5 条待补静态用例 | 仍待第三批-B/C（PLAY-20-B / PLAY-20b-B / LYRIC-16-B / LYRIC-17-B / UI-13-B） |
| TC-SRC-21-A 静态部分 | 本轮额外核对为**不通过**（BUG-107），完整 G2 复核须计入 |
| 12 等效点 DC、冒烟集 16 条、92 条用例全量、RT-01~15 真机项 | **未执行**，须第三批整体完成后由团长派完整 G2 复核；真机项需用户 DevEco/真机/真实 NAS 环境 |

**第二轮静态层结论**：
- 可判定的 7 条静态用例口径**全部达成**（7/7），首轮 4 条缺陷单已关闭 3 条；修复方向均按"对齐安卓最终版"执行（尤其 200 全量改为拒绝，团长此前待裁决的"放宽 200 是否发变更单"**已由 H1 以对齐方式消解，无需 CC-03**）。
- 但**高危项 BUG-20261221-101 未关闭**，且新发现 2 高 1 中 1 低共 4 条偏差，其中 105/106/107 直接落在 AC-FAV-03 / AC-SRC-21 主路径。
- 按 `test-matrix.md` 8.2 判定规则，当前仍为**部分对齐（不可交付）**；**不得据"静态用例 7/7 通过"称"鸿蒙端已与安卓最终版功能一样"**。
- 本报告为静态层快照，非最终验收；第三批完成 + 真机项执行后须重新取样并复算通过率。

### 7.9 补充取样（07:31 · **本节为当前最新结论**）

> 背景：7.1 取样后 H1 于 07:29–07:31 又落地 11 个文件，源码规模由 48 → **58 个 .ets**。为避免用陈旧快照下结论，Q1 对受影响的 5 条待补用例、offset 叠加遗留项、BUG-08 规避状态与 BUG-105~107 证据行号重新取样核对。
> 新增文件：`repository/LyricsRepository.ets`、`repository/CoverFetcher.ets`、`repository/PlaylistRepository.ets`、`repository/DownloadRepository.ets`、`repository/OnlinePlaybackResolver.ets`、`repository/DedupeRepository.ets`、`services/online/OnlineKeyStore.ets`、`services/SleepTimer.ets`、`state/SearchStore.ets`，以及 `repository/NasScanner.ets`、`services/store/RdbDatabase.ets` 的继续改动。
> 口径不变：静态源码核对 + 纯逻辑建模，不编译、不连真机/NAS；每条结论附 `文件:行号`。

#### 7.9.1 12 条静态用例最新结论

| 用例ID | 07:28 | **07:31 结论** | 证据（文件:行号） |
|---|---|---|---|
| TC-SRC-15 | 通过 | **通过** | `services/FnosApi.ets:182-187` |
| TC-SRC-17 | 通过（主口径） | **通过**（附带 BUG-108 边界偏差） | `core/UrlNormalizer.ets:19-31`、`services/OnlineMusicApi.ets:62-68` |
| TC-PLAY-20-B | 待补 | **通过** | `repository/OnlinePlaybackResolver.ets:20-23` `FALLBACK_NOISE`（live/现场/翻唱/伴奏/纯音乐/remix/dj/串烧/cover/instrumental/karaoke）、`:25-36` `isFallbackCandidate` 命中噪音词或 `restricted` 即 false、`:38-41` `pickFallback` |
| TC-PLAY-20b-B | 待补 | **通过** | `repository/OnlinePlaybackResolver.ets:61-90` `play()` 全程 `try/catch` 仅 `hilog.warn`、无 `errorMessage`、直链为空/`restricted` 直接 `return false`；`:79` 歌词 token 缓存失败 `.catch(() => {})` 静默；`services/ErrorMapper.ets:66-67` E-PLAY-005/006 空文案契约 |
| TC-LYRIC-01 | 通过 | **通过，且 offset 叠加遗留项已闭合** | `core/LrcParser.ets:75-130` 纯函数层 + `state/PlayerUiStore.ets:40-49` `offsetMs: this.lyrics.offsetMs + this.lyricOffsetMs`（`:20` 明示"叠加到 LRC 自带 offset"）、`repository/LyricsRepository.ets:86` 切歌写入用户 offset、`:93-105` `load()` 写入 `parse(text)` 的 `offsetMs` |
| TC-LYRIC-02 | 通过 | **通过** | `core/LrcParser.ets:111-125`；`repository/LyricsRepository.ets:98-100` 纯文本回落 `fromPlain` |
| TC-LYRIC-16-B | 待补 | **通过** | `repository/LyricsRepository.ets:78-86` `onSongChanged` 注释与实现「失败不写永久跳过标记，下次播放重新尝试」，`:84-86` 仅 `hilog.warn` 静默；`:117` 起 `cacheToken` 成功才写 |
| TC-LYRIC-17-B | 待补 | **通过** | `repository/LyricsRepository.ets:25-28` `isNetworkSong()` 把 ONLINE/NAS 归为网络曲目、`:7` 注释明示不发 Range；`:52-72` `loadByToken` 用 `GET` 且 options 无 `Range` 头；`readLocalText` `:30-48` 只读沙箱全文 |
| TC-DUP-01 | 通过 | **通过** | `core/DedupeEngine.ets:240-247, 575-578` |
| TC-DUP-04 | 通过 | **通过** | `core/DedupeEngine.ets:122-130, 445-457, 572` |
| TC-DL-05 | 通过 | **通过** | `core/PathSanitizer.ets:38-47, 76, 78` |
| TC-UI-13-B | 待补 | **通过** | `state/SearchStore.ets:19` `DEBOUNCE_MS = 250`、`:66-76` `onInput()` 每次 `clearTimeout` 后 `setTimeout(..., DEBOUNCE_MS)` 才 `search(keyword)`；`:177-181` 退出搜索页取消未触发的防抖任务 |

| 指标 | 首轮 | 07:28 | **07:31（最新）** |
|---|---|---|---|
| 通过 / 不通过 / 待补 | 6/0/6 | 7/0/5 | **12 / 0 / 0** |
| 严格通过率 | 50% | 58.3% | **12/12 = 100%** |
| 额外静态核对 | — | — | **TC-SRC-21-A 静态部分仍不通过**（BUG-107，不计入 12 条） |

> **口径警告**：12/12 只说明「矩阵中标注静态可判定的 12 条用例口径均有源码证据」，**不代表静态层无缺陷、更不代表"与安卓最终版功能一样"**。7.9.2 的 6 条未关闭缺陷均落在矩阵未直接覆盖的接线/数据一致性/状态机路径。

#### 7.9.2 当前未关闭缺陷清单（双端同编号）

| 编号 | 严重度 | 摘要 | 归属 | 状态 |
|---|---|---|---|---|
| BUG-20261221-101 | 高 | 退出路径未触发落盘，`PlaybackLifecycle` 零接线 | 第三批-D | 已复现（静态），未关闭 |
| BUG-20261221-105 | 高 | 成功重扫整源删除重建 → 收藏清零 | 第三批-B | 已复现（静态+建模），未关闭 |
| BUG-20261221-106 | 高 | 成功重扫误删仍在曲库中曲目的歌单引用 | 第三批-B | 已复现（静态+建模），未关闭 |
| BUG-20261221-107 | 中 | 断连清引用顺序颠倒，恒为空操作（TC-SRC-21-A 静态不通过） | 第三批-B | 已复现（静态+建模），未关闭 |
| BUG-20261221-108 | 低 | 非 http(s) scheme 被补 https 成畸形地址且不拦截 | 第三批-A | 已复现（静态+建模），未关闭 |
| **BUG-20261221-109** | **中** | **睡眠定时器到期用 toggle 意图而非显式暂停，命令缓冲期可能反向起播**（详见 7.9.3） | 第三批-C/D | 已复现（静态），未关闭 |

**合计 6 条未关闭：高 3 / 中 2 / 低 1**；已关闭 3 条（102/103/104）。

#### 7.9.3 BUG-20261221-109 · 中 · 睡眠定时到期发 toggle 意图，与 AC-PLAY-19「已暂停不开始播放」存在竞态窗口

- **影响端**：鸿蒙（安卓对应 BUG-08 睡眠定时 `isPlaying` TOCTOU；本轮由「需第三批-C 复核」转「存在风险」）
- **来源用例**：TC-PLAY-19 / AC-PLAY-19（`prd.md:575`：已暂停时到期「仅提示、不开始播放」）；`docs/04-团长裁决变更单.md` CC-01 第二节不得重蹈 BUG-01/08 类竞态
- **前置**：播放中设定睡眠定时；到期瞬间内核未就绪（命令缓冲）或恰好有其它来源（用户/AVSession/音频焦点）把状态置为暂停
- **复现步骤**：① 播放中 `sleepTimer.start(10)` → ② 到期前内核 `ready=false` 或用户/锁屏控制暂停 → ③ 到期回调执行
- **期望**：当前已暂停 → 仅提示「睡眠定时结束」，绝不开始播放
- **实际（静态证据）**：`services/SleepTimer.ets:41-49` 守卫只读一次 `playbackStore.isPlaying`，true 分支发 `intentTogglePlayPause()`（`:43`）；该意图是**切换语义**而非显式 pause：`state/PlaybackStore.ets:176-178` `dispatch({kind:'toggle'})` → `:112-118` `dispatch` 未就绪时**入队缓冲**（`markReady()` `:99-109` 才按序 flush）→ `:130-132` `execute` fire-and-forget 调 `handler.togglePlayPause()` → `playback/PlaybackController.ets:318-319` → `playback/PlaybackCore.ets:218` `async togglePlayPause()`。即 `isPlaying` 快照与真正执行 toggle 之间存在异步/缓冲窗口；若窗口内状态变为暂停，缓冲的 toggle 消费时会**反向起播**。源码注释 `:3-4` 声称"原子守卫、避免 TOCTOU"，但原子性只覆盖读与意图投递之间，未覆盖意图消费
- **日志/证据**：`services/SleepTimer.ets:45` 无论实际执行结果都会 Toast「已暂停播放」；`state/PlaybackStore.ets:131` 失败仅走 `report()`，无到期后状态复核
- **影响面**：后台播放/锁屏/内核冷启动场景下睡眠定时到点可能把已暂停的播放重新打开（违背 AC-PLAY-19 与用户预期"到点停下"）；真机复现率无法静态给出，须 RT-05/RT-07 场景给出出现条件与复现率，**不得按「偶现」直接关单**
- **修复方向（不改码）**：到期发显式「暂停」意图（幂等 pause，而非 toggle），或在意图消费处二次校验当前 `isPlaying`；Toast 文案应基于最终状态
- **状态**：已复现（静态）· 待第三批-C/D 修复后复测

#### 7.9.4 安卓 9 缺陷规避状态（最新）

| 安卓缺陷 | 7.7 结论 | **7.9 结论** | 依据 |
|---|---|---|---|
| BUG-01 | 存在风险 | **存在风险（101 未关闭）** | `playbackLifecycle.` 全库固定串检索仍为 **0 个外部调用点**；`entryability/EntryAbility.ets` mtime 仍 2026-11-24 未改 |
| BUG-02 | 部分规避+3 偏差 | **部分规避+3 偏差（105/106/107）** | `repository/NasScanner.ets:279-281`、`:337-338` 与 `services/store/RdbDatabase.ets:402-421` 复取样一致 |
| BUG-03 | 已规避 | **已规避** | `model/SavedPlayback.ets:20-59` |
| BUG-04 | 已规避（结构性） | **已规避（静态层）** | `services/net/LocalStreamProxy.ets:221-234` 200/空 Content-Range 拒绝 |
| BUG-05 | 已规避 | **已规避（附带 108）** | `core/UrlNormalizer.ets:19-31` |
| BUG-06 | 需第三批-C | **仍需第三批-C 复核** | 无歌词展开页/手势实现（UI 页未落地） |
| BUG-07 | 已规避 | **已规避** | `playback/AudioEffectEngine.ets` 同步 void |
| BUG-08 | 需第三批-C | **存在风险（109）** | `services/SleepTimer.ets:41-49` + `state/PlaybackStore.ets:112-118, 130-132, 176-178` |
| BUG-09 | 已规避 | **已规避** | `services/net/LocalStreamProxy.ets:197, 243-245` |

**汇总**：已规避 5（03/04/05/07/09）、存在风险 2（01/08）、需第三批-C 复核 1（06）、部分规避且引入新偏差 1（02）。

#### 7.9.5 最新判定与遗留

- **静态用例层**：12/12 通过（100%），5 条待补全部由第三批-B/C 落地闭合；首轮 4 条缺陷关闭 3 条。这**不构成关单条件**。
- **静态缺陷层**：6 条未关闭（高 3 / 中 2 / 低 1），其中 101 直接卡住 AC-PLAY-10/AC-SET-05 主路径，105/106/107 卡住 AC-FAV-03/AC-SRC-21，109 卡住 AC-PLAY-19。
- **执行层**：12 等效点 DC、冒烟集 16 条、92 条用例全量、RT-01~15 真机项**全部未执行**；无 DevEco 编译、无真机、无 NAS。
- **按 `test-matrix.md` 8.2 判定规则**：当前仍为**部分对齐（不可交付）**；**不得据"静态 12/12 通过"称"鸿蒙端已与安卓最终版功能一样"**。
- **必须等待**：第三批 #19/#20/#21 完成、#22/#23（UI 与工程接线）完成、6 条缺陷修复复测、真机项执行；届时团长派完整 G2 复核并重新取样复算。
- **待团长裁决/派工**：① BUG-101 是否列入第三批-D 必做项（CC-01 第二节已明令不得重蹈）；② 105/106/107 同源顺序问题建议一并处置但分别关单；③ 此前"放宽 200 是否发变更单"已由 H1 以「对齐安卓拒绝 200」消解，**无需 CC-03**；④ 建议 G2 完整复核时补边界用例 `TC-SRC-17b`（非 http(s) scheme）与本轮 6 条偏差对应的回归用例，**本轮未改矩阵**。
