# NasMusic 鸿蒙端 · 功能对账 PRD（Phase 1）

> 角色：许清楚（P1，产品需求与交互）· 核验日期：2026-12-21 · 需求基准：把安卓端"跟安卓一模一样"翻译成可判定、可逐条对账的清单
> 状态：待团长复核。本文件是架构（S1）与鸿蒙开发（H1）的**唯一需求基准**；任何范围改动走变更单。

---

## 〇、阅读须知与证据口径

1. 本文档只做**产品需求与交互定义**，不写技术方案、不写接口实现、不改代码、不碰架构契约。平台等效方案的可行性由 S1 裁决。
2. 安卓功能点的"存在"以安卓源码行为为准；鸿蒙"已实现"必须能在 `harmony/entry/src/main/ets/` 源码中找到对应实现，找不到一律标"部分/未实现/平台无对应需等效"。
3. **复核阶段补读说明**：团长复核后，本轮重新读取了两处此前未纳入的源码，并已把其中真实存在的逻辑补进第四、五章：
   - `app/src/main/java/com/nasmusic/player/ui/ViewModels.kt`：已补读 1–900 行与 1401–1998 行，新增/修正了"网络音源连接状态翻转""在线搜索编排""在线播放链路""歌词封面加载让路与失败重试""竖屏四态/横屏三态播放模式"等功能点。
   - `app/src/main/java/com/nasmusic/player/data/NasRepository.kt`：本轮读取时，工具返回 `USER_DECISION=REJECTED_SENSITIVE_SHARING`——**用户选择拒绝把该文件检测到的敏感内容共享给模型**。同样，`ViewModels.kt` 的 901–1400 行区段也返回同一拒绝决策。这是用户层面的决策，不是权限/故障，本 PRD 不重试、不推断、不重建、不转录这些被拒内容。
   - 因此：`NasRepository.kt` 全篇、以及 `ViewModels.kt` 901–1400 行的具体逻辑**未纳入事实清单**；涉及 playlist 内部操作、scan 编排、音效等可能位于这些区段的行为，若第四、五章未列，标为"待复核"并在 Q-10 登记。文件在磁盘上客观存在且可读（团长已用行数验证），拒绝仅发生在"向模型共享内容"这一层。
4. 本机无 DevEco SDK，所有鸿蒙行为均为**静态源码核对结论**，编译通过与真机行为一律"待验证"，本 PRD 不包含任何"已编译/已真机验证"的判断。
5. 文件路径：`app/...` 为安卓，`harmony/entry/src/main/ets/...` 为鸿蒙（下文鸿蒙路径省略前缀 `harmony/entry/src/main/ets/`）。

---

## 一、背景与目标

### 1.1 背景

用户拥有完整的 NasMusic 安卓端 NAS 音乐播放器（67 个 Kotlin 文件），要求移植到 HarmonyOS NEXT 且"跟安卓一模一样"。鸿蒙端已有骨架（19 个 ETS 文件）：Stage 工程、数据模型、mediaLibrary 本地扫描、preferences 持久化 + HUKS 凭据加密、Subsonic/FNOS 客户端、在线搜索骨架、AVPlayer 播放骨架、四 Tab UI。骨架功能不全、UI 简陋，无法直接对应"一模一样"。

### 1.2 目标

把"一模一样"拆解为 **131 个可判定功能点**（复核阶段补读 ViewModels.kt 后新增 9 个），逐条对账鸿蒙现状，形成缺口清单；据此定义鸿蒙端页面与状态、可判定验收标准、P0/P1/P2 范围与未决问题，作为 S1 架构与 H1 开发的唯一需求基准。

### 1.3 术语与状态定义

对账状态只有四种，含义固定：

| 状态 | 判定口径 |
|---|---|
| 已实现 | 鸿蒙源码存在对应实现，且行为可直接对应安卓功能点 |
| 部分 | 鸿蒙源码有相关实现，但能力不完整 / 未接入 UI / 未打通链路 |
| 未实现 | 鸿蒙源码中找不到对应实现 |
| 平台无对应需等效 | 安卓依赖的平台能力在鸿蒙无直接对应，需等效实现（差异交 S1 裁决） |

---

## 二、用户与场景

### 2.1 目标用户（显式假设，来源：路线图推断）

本地音乐库 + 自建 NAS（SMB/WebDAV/飞牛 FNOS/Subsonic）用户，重视无广告、多音源聚合、离线可播、后台播放与锁屏控制。

### 2.2 核心场景（显式假设，来源：安卓功能全集推断）

1. 聚合本地与多种网络音源，统一浏览、搜索、播放。
2. 后台播放 + 锁屏/通知栏控制，断点恢复。
3. 歌词滚动、封面匹配、歌单/收藏、音效调节、重复文件去重。
4. 在线音源搜索、试听与下载到本机。

### 2.3 接单四问

| 问题 | 结论 | 来源 |
|---|---|---|
| 目标用户 | 见 2.1 | 显式假设 |
| 核心场景 | 见 2.2 | 显式假设 |
| 最低可用范围 | 安卓端**全功能对齐**，非 MVP | 用户原话 |
| 上线时间窗 | 暂无硬期限 | 用户未给出 |

---

## 三、主流程图（用户从入口到核心目标）

以"播放一首 NAS 歌曲并看到歌词"为主路径：

```mermaid
flowchart TD
    A[冷启动 EntryAbility] --> B{READ_MEDIA 权限?}
    B -- 已授予 --> C[Index 四 Tab]
    B -- 未授予 --> B1[申请权限弹窗]
    B1 -- 允许 --> C
    B1 -- 拒绝 --> B2[歌曲页空态+去设置引导]
    C --> D[音源 Tab: 添加/编辑音源]
    D --> E[测试连接]
    E -- 成功 --> F[触发扫描]
    E -- 失败 --> E1[错误提示+返回编辑]
    F --> F1[扫描进度/可取消]
    F1 --> G[歌曲列表 Tab: 来源筛选]
    G --> H[点击歌曲]
    H --> I[PlaybackService 入队+起播]
    I --> J[底部 PlayerBar]
    J --> K[点击展开播放页]
    K --> L[封面/黑胶/滚动歌词]
    J --> M[锁屏/通知栏控制]
    M --> I
    K --> N[更多菜单: 收藏/缓存/定时/歌单]
```

主路径页面节点：`EntryAbility → Index（音源Tab）→ 音源表单/测试 → 歌曲Tab → 播放页 → 锁屏/通知栏`。

---

## 四、安卓功能全集清单（131 点，按模块）

> 行为描述均为可判定口径。"待复核"标记见〇节第 3 条。

### A. 音源与扫描（SRC，22 点）

| 编号 | 功能点 | 安卓文件 | 可判定行为描述 |
|---|---|---|---|
| SRC-01 | 音源类型统一模型 | core/Models.kt | 定义 LOCAL/SMB/WEBDAV/FNOS/ONLINE 五类 SourceType；Song 含 id/title/uri/sourceType/artist/album/durationMs/sourceId/folder/artworkUri/lyricsUri/sizeBytes/lastModified/mimeType/sampleRate/bitrate/channels/isFavorite 字段 |
| SRC-02 | 本地媒体库扫描 | data/MusicRepository.kt | 通过 MediaStore 扫描本机音频；读取标签、时长、大小、修改时间；生成统一 Song |
| SRC-03 | SAF 添加文件夹扫描 | data/MusicRepository.kt | 用户授权目录树后递归读取该目录下音频，纳入曲库 |
| SRC-04 | SMB/CIFS 递归枚举 | data/NasScanner.kt, data/NasClients.kt | SmbBrowser 递归列出共享/目录/文件，支持凭据连接与目录遍历 |
| SRC-05 | WebDAV 递归枚举 | data/NasScanner.kt, data/NasClients.kt | WebDavBrowser 以 PROPFIND 递归列目录，支持 Range 读取 |
| SRC-06 | FNOS 曲库分页扫描 | data/NasScanner.kt, data/FnosApi.kt | FnosBrowser 按页拉取曲目，以 coverId 去重，统计总数 |
| SRC-07 | Subsonic 分页扫描 | data/NasScanner.kt | OnlineBrowser 分页拉取曲库与 listRoot，识别分页结束 |
| SRC-08 | ONLINE 在线曲库扫描 | data/NasScanner.kt | 在线音源作为音源类型接入曲库，空结果保护 |
| SRC-09 | 扫描过滤：最短时长 | core/LibraryFilter.kt | durationMs>0 且 < 阈值*1000 的曲目被过滤 |
| SRC-10 | 扫描过滤：排除文件夹 | core/LibraryFilter.kt | 按 excludedFolders 与 matchMode（CONTAINS/EXACT）过滤 folder |
| SRC-11 | 目录上限与失败保护 | data/NasScanner.kt | 单源目录上限 3000；目录读取失败/截断时不清空整源曲库 |
| SRC-12 | 扫描进度与取消 | data/NasScanner.kt | 扫描中暴露进度；用户可取消，取消后不写回部分结果 |
| SRC-13 | 音源 CRUD | ui/NasScreens.kt | 添加/编辑/删除网络音源；删除有二次确认；测试连接入口 |
| SRC-14 | 凭据加密存储 | data/NasClients.kt | Keystore AES-GCM 加密 nas_sources 密码，密文持久化 |
| SRC-15 | FNOS 地址解析 | data/FnosApi.kt | resolve() 区分局域网 IP:5666 / FN ID→.5ddd.com / Connect 域名 / 自定义域名，去尾 /music |
| SRC-16 | FNOS 签名与中继 | data/FnosApi.kt | authx 签名头 + X-Music-API:v1；Connect 中继加 Cookie mode=relay |
| SRC-17 | 地址协议归一化 | data/OnlineMusicApi.kt（normalizeBaseUrl:44-53）, data/FnosApi.kt | 保留用户显式填写的协议，未填协议时缺省补 https；用户显式填写的 http 予以保留、不强制升级（安卓最终版 Bug#5 修复后行为） |
| SRC-18 | Range 与 206 校验 | data/NasClients.kt | requirePartialContent() 校验 206 与 Content-Range，否则报错 |
| SRC-19 | 封面批量回填 | data/NasScanner.kt | 每轮回填 300 首封面，避免卡顿 |
| SRC-20 | 扫描同名 LRC/封面 | data/NasScanner.kt | 扫描时读取同名 .lrc 与封面图，写入 Song 的 lyricsUri/artworkUri |
| SRC-21 | 音源连通状态翻转处理 | ui/ViewModels.kt（MainViewModel.refreshNasConnections） | 进入列表时并发 ping 各非本地音源；连通→断开则静默清空该源曲库、清歌单引用、移除播放队列、清 FNOS 会话且不弹提示；断开→连通则自动重扫恢复且不弹提示；首次探测只建基线不删库（防冷启动误删）；状态未变不写库不扫描 |
| SRC-22 | 轻量连通性探测与失效重建 | ui/ViewModels.kt（MainViewModel.pingNas） | 探测只发最小请求（飞牛 /initialization/state、在线源 ping.view），不拉全库；探测抛 IOException 时销毁缓存浏览器并重建后再试一次 |

### B. 播放内核（PLAY，21 点）

| 编号 | 功能点 | 安卓文件 | 可判定行为描述 |
|---|---|---|---|
| PLAY-01 | 后台播放内核 | playback/PlaybackService.kt | MediaSessionService + ExoPlayer 常驻；通知栏/锁屏会话；播放/暂停/上下曲/seek |
| PLAY-02 | 音频焦点 | playback/PlaybackService.kt | 获取音频焦点；被抢占时暂停，恢复后可继续 |
| PLAY-03 | 耳机拔出暂停 | playback/PlaybackService.kt | 监听耳机拔出广播并暂停播放 |
| PLAY-04 | WakeLock 防休眠 | playback/PlaybackService.kt | 播放期间持锁，暂停/停止释放 |
| PLAY-05 | 队列设置与起播 | playback/PlaybackService.kt | setMediaItems(items,index,positionMs) 从指定索引/位置起播 |
| PLAY-06 | 下一首播放 | playback/PlaybackController.kt | playNext() 插入到当前项之后；空队列插到 0 |
| PLAY-07 | 按来源移除 | playback/PlaybackController.kt | removeBySourceId() 从队列移除指定 sourceId 项 |
| PLAY-08 | 循环/随机模式 | playback/PlaybackController.kt | 三态/四态循环 + shuffle 开关，可被设置/恢复 |
| PLAY-09 | 状态节流写盘 | playback/PlaybackService.kt | 播放状态按节流间隔写 preferences，避免频繁写盘（测试审查报告已修） |
| PLAY-10 | 断点恢复 | playback/PlaybackService.kt | 冷启动恢复队列/索引/positionMs/repeat/shuffle/currentId |
| PLAY-11 | 队列 id 安全序列化 | core/Preferences.kt | 长度前缀序列化 ids；兼容旧 \n 格式；含换行符 id 不损坏（测试审查报告已修） |
| PLAY-12 | 通知栏/锁屏控制 | playback/PlaybackService.kt | MediaSession 提供通知栏与锁屏播放控制；点击通知打开播放页 |
| PLAY-13 | 下一首预载 | playback/PlaybackService.kt | 预载下一首，减少切歌等待 |
| PLAY-14 | 控制层异步连接 | playback/PlaybackController.kt | MediaController 异步连接；未连上期间操作入 pendingActions，连接后执行 |
| PLAY-15 | 歌词位置流 | playback/PlaybackController.kt | 以 100ms 间隔对外提供播放位置供歌词滚动 |
| PLAY-16 | 音量读写 | playback/PlaybackController.kt | 读取/设置播放音量 |
| PLAY-17 | 错误映射 | playback/PlaybackController.kt | friendlyError 把播放/网络异常映射为中文提示 |
| PLAY-18 | seek | harmony 对照项 | 拖动进度条跳转到指定位置（安卓 MediaController.seekTo） |
| PLAY-19 | 睡眠定时器 | ui/ViewModels.kt（PlayerViewModel.startSleepTimer） | 到点：若正在播放则暂停并提示"已暂停播放"；若已暂停仅提示，不误开始播放（测试审查报告已修）；倒计时逐秒更新剩余时间，可被取消 |
| PLAY-20 | 在线曲目播放链路 | ui/ViewModels.kt（playOnlineTrack / resolveTrackTarget / findAlternative / replayCurrentBySearch） | 点击即置 startingTrackId 显示准备动画；解析两档音质直链，当前音源无公开地址时自动到其它已启用音源找同名同歌手版本（严格匹配，排除 Live/翻唱/伴奏，12s 超时）；本机服务走 /api/stream Range 代理边下边播，自研音源整首缓存完成再播；临时曲目登记内存曲库不写数据库；直链失效可按歌名重搜重播；解析/下载失败全程静默 |
| PLAY-21 | 竖屏四态/横屏三态播放模式 | ui/ViewModels.kt（cyclePlayModeWithShuffle / cyclePlayMode / setPlayMode） | 竖屏四态轮换（顺序→单曲→列表→随机），横屏三态轮换；可直接点选设定循环模式与随机，避免语义冲突 |

### C. 歌词封面（LYRIC，18 点）

| 编号 | 功能点 | 安卓文件 | 可判定行为描述 |
|---|---|---|---|
| LYRIC-01 | LRC 解析 | data/Lyrics.kt | 解析 [offset:]、一行多时间戳、按时间排序 |
| LYRIC-02 | 纯文本时间轴 | data/Lyrics.kt | 无时间戳文本按行均分整曲时长生成近似时间轴 |
| LYRIC-03 | 歌词多来源回退 | data/Lyrics.kt | 同名 LRC → 内嵌歌词 → NAS LRC 依次回退 |
| LYRIC-04 | 歌词偏移叠加 | data/Lyrics.kt | 用户设置偏移叠加文件自身 [offset:] |
| LYRIC-05 | 在线歌词源 | data/LyricsFetcher.kt | SERVICE/LRCLIB/NETEASE 三类歌词源 |
| LYRIC-06 | 搜索缓存与熔断 | data/LyricsFetcher.kt | 搜索结果缓存；失败熔断；竞速搜索；候选打分 |
| LYRIC-07 | 歌词预取 | data/LyricsFetcher.kt | fetchBestAvailable 预取最佳歌词 |
| LYRIC-08 | 歌词私有目录保存 | data/LyricsFetcher.kt | LyricsStore 保存到应用私有目录 |
| LYRIC-09 | 封面双源匹配 | data/CoverFetcher.kt | 网易云 + iTunes 双源按标题/艺人匹配封面 |
| LYRIC-10 | 封面缓存与冷却 | data/CoverFetcher.kt | 封面本地缓存；失败冷却，避免重复请求 |
| LYRIC-11 | 封面 URL 抓取校验 | data/CoverFetcher.kt | fetchFromUrl() 校验图片大小与 Content-Type |
| LYRIC-12 | FNOS/Subsonic 封面 | data/FnosApi.kt, data/OnlineMusicApi.kt | FNOS coverId / Subsonic coverArt 取封面 |
| LYRIC-13 | 搜索源 token 映射 | data/ServiceLyricRegistry.kt | 按 songId 与 `标题\|艺人` 保存 token，下载后仍可取同源歌词 |
| LYRIC-14 | 歌词/播放/下载 URL 契约 | core/SearchSourceLyricAddress.kt | lyricUrl/streamUrl 统一拼接规则（baseUrl + /api/lyric 或 /api/stream + token） |
| LYRIC-15 | 在线曲目歌词字段 | harmony 对照项 | 在线搜索结果携带歌词地址，播放页可显示在线歌词（安卓经 token 契约） |
| LYRIC-16 | 歌词/封面加载让路与失败重试 | ui/ViewModels.kt（loadExtras / maybeFetchCover / maybeAutoFetch） | 本地歌词/封面即时加载；网络曲目在线匹配延后 600ms 给音频首块让路，网络曲目不读内嵌标签（省带宽）；自动匹配失败不标记已尝试，下次播放可重试；切歌取消上一首的附加信息任务 |
| LYRIC-17 | 标签读取分流 | ui/ViewModels.kt（readTags / loadExtras） | 本地曲目读内嵌标签（TagReader+ContentRandomReader）；网络曲目用 NasRandomAccessReader 读标签但默认跳过；标签中的内嵌歌词作为歌词回退源 |
| LYRIC-18 | 歌词落盘顺带保存封面 | ui/ViewModels.kt（applyCandidate / downloadCoverAlongside / downloadServiceCover） | 歌词保存后按匹配分逐个尝试候选（不再只取第一名）；落盘后顺带保存封面（已有缓存复用、候选自带图直下、否则双源匹配强制重试）；服务音源走同 token 的 /api/cover；手动下载不受自动开关限制，后台自动下载遵循开关 |

### D. 歌单收藏（FAV，7 点）

| 编号 | 功能点 | 安卓文件 | 可判定行为描述 |
|---|---|---|---|
| FAV-01 | 歌单 CRUD | data/PlaylistRepository.kt | 创建/重命名/删除歌单 |
| FAV-02 | 歌单增删歌曲 | data/PlaylistRepository.kt | 加歌/移出歌单，返回歌曲数量 |
| FAV-03 | 收藏切换 | data/MusicRepository.kt | toggleFavorite(id) 取反并持久化，返回新状态 |
| FAV-04 | 最近播放/播放记录 | playback/PlaybackController.kt | 播放写入历史，可按最近播放列表查看（UI 层） |
| FAV-05 | 数据模型 | data/db/Entities.kt | SongEntity/PlaylistEntity/PlaylistSongEntity/NasSourceEntity 四表 |
| FAV-06 | 批量 id 分批查询 | data/MusicRepository.kt | 大批量 id 分批查询，规避 SQLite 变量上限 |
| FAV-07 | 歌单详情播放全部 | ui/PlaylistScreen.kt | 歌单详情可播放全部、逐首操作 |

### E. 音效（FX，10 点）

| 编号 | 功能点 | 安卓文件 | 可判定行为描述 |
|---|---|---|---|
| FX-01 | 音效模式 | core/AudioModels.kt | SoundMode OFF/VIPER/CAR 三态切换 |
| FX-02 | ViPER 模块与预设 | core/AudioModels.kt | 8 模块 bitmask + 12 ViPER 预设 |
| FX-03 | 车载预设 | core/AudioModels.kt, ui/SoundEffectScreen.kt | 6 车载预设 + 座位/噪音/导航闪避/自动启用 |
| FX-04 | EQ 序列化 | core/AudioModels.kt | 10 段 EQ 参数字符串序列化/反序列化 |
| FX-05 | 音效链效果器 | playback/AudioEffectChain.kt | Equalizer/BassBoost/Virtualizer/PresetReverb/LoudnessEnhancer/DynamicsProcessing |
| FX-06 | 输出设备检测 | playback/AudioEffectChain.kt | 检测输出设备，外放场景启用优化 |
| FX-07 | V4A 安装检测 | playback/AudioEffectChain.kt | 检测 ViPER4Android 是否安装并提示 |
| FX-08 | 有效性探测与释放 | playback/AudioEffectChain.kt | 探测效果器有效性，release 防无效 session 残留（测试审查报告已修） |
| FX-09 | 音效链实时提交 | playback/PlaybackService.kt | setAudioSessionId 绑定并实时提交音效参数 |
| FX-10 | 音效设置页 | ui/SoundEffectScreen.kt | 模式/预设/模块/EQ/强度/恢复默认的可操作界面 |

### F. 去重（DUP，8 点）

| 编号 | 功能点 | 安卓文件 | 可判定行为描述 |
|---|---|---|---|
| DUP-01 | 三级判定 | core/DedupeEngine.kt | EXACT / SAME_AUDIO / SAME_RECORDING 三级重复判定 |
| DUP-02 | 元数据相似度 | core/DedupeEngine.kt | 基于大小/时长/编码参数/标题歌手 bigram/跨来源标题匹配 |
| DUP-03 | UnionFind 分组 | core/DedupeEngine.kt | 相似曲目合并为重复组 |
| DUP-04 | keeper 音质排序 | core/DedupeEngine.kt | 每组按音质分排序确定保留项 |
| DUP-05 | 阈值即时重分组 | core/DedupeEngine.kt | 调整阈值只重新分组，不重新分析 |
| DUP-06 | 分析控制 | ui/DedupeScreen.kt | 选择扫描范围，开始/停止分析 |
| DUP-07 | 忽略/恢复与试听 | ui/DedupeScreen.kt | 忽略/恢复重复项，试听对比 |
| DUP-08 | 删除确认 | ui/DedupeScreen.kt | 选差集全选/清空；删除源文件或仅移出曲库；二次确认 |

### G. 下载（DL，8 点）

| 编号 | 功能点 | 安卓文件 | 可判定行为描述 |
|---|---|---|---|
| DL-01 | NAS 歌曲下载 | data/SongDownloader.kt | SMB/WebDAV/FNOS/Subsonic 歌曲下载到本地 |
| DL-02 | 在线搜索结果下载 | data/OnlineMusicDownloader.kt | 在线曲目流式写入 MediaStore/SAF，支持自定义 headers |
| DL-03 | 分块与完整性校验 | data/SongDownloader.kt | 分块 96KB→512KB 渐进；完整性校验 |
| DL-04 | 下载进度 | data/OnlineMusicDownloader.kt | 下载进度回调到 UI |
| DL-05 | 下载目录与清洗 | core/DownloadFolder.kt | 默认 NasMusic；非法字符清洗、禁止 ..、层级与长度限制 |
| DL-06 | 下载登记保护窗口 | data/MusicRepository.kt | 下载期间登记保护窗口，避免被扫描清理误删 |
| DL-07 | 下载后登记媒体库 | data/SongDownloader.kt | 下载完成后登记进本地媒体库 |
| DL-08 | 文件名清洗 | data/OnlineMusicDownloader.kt | 清洗标题中的非法文件名字符 |

### H. 设置（SET，11 点）

| 编号 | 功能点 | 安卓文件 | 可判定行为描述 |
|---|---|---|---|
| SET-01 | 主题外观 | ui/SettingsScreen.kt | 深浅色/定时模式/配色 |
| SET-02 | 封面取色与色源 | ui/SettingsScreen.kt | 封面取色；播放页色源设置 |
| SET-03 | 水波纹开关 | ui/SettingsScreen.kt | 播放页水波纹动效开关 |
| SET-04 | 自动封面/歌词下载 | ui/SettingsScreen.kt | 自动匹配封面/歌词的开关 |
| SET-05 | 自动扫描与播放记忆 | ui/SettingsScreen.kt | 自动扫描开关；播放记忆（恢复播放）开关 |
| SET-06 | 歌词源与偏移 | ui/SettingsScreen.kt | 歌词源选择；歌词偏移调节 |
| SET-07 | 缓存与睡眠定时 | ui/SettingsScreen.kt | 缓存上限；睡眠定时时长 |
| SET-08 | 下载目录 | ui/SettingsScreen.kt | 下载目录设置入口 |
| SET-09 | 关于 | ui/SettingsScreen.kt | 关于页 |
| SET-10 | 设置数据模型 | core/Preferences.kt | 全部设置的持久化字段与一次性迁移标记 |
| SET-11 | 在线音源 key 与本机服务管理 | ui/ViewModels.kt（readWebSourceKeys / toggleWebSource / setMusicDlBaseUrl / autoDetectMusicDlService） | 维护启用音源 key（咪咕/网易云/酷我/QQ），一次性迁移补漏、白名单过滤、至少保留一个；本机音源服务地址自动探测主机别名（含模拟器 10.0.2.2）、手动地址+即时测试、连接状态展示、恢复默认；搜索服务地址变更后触发重搜 |

### I. 车机（CAR，6 点）

| 编号 | 功能点 | 安卓文件 | 可判定行为描述 |
|---|---|---|---|
| CAR-01 | 横屏/车机双栏发现页 | ui/DiscoverScreen.kt, ui/AppNav.kt | 横屏进入双栏发现页（左列表右详情） |
| CAR-02 | 竖屏播放页 | ui/PlayerScreen.kt | 竖屏单页播放界面 |
| CAR-03 | 车机播放页菜单 | ui/PlayerScreen.kt | 车机场景下的播放页可用菜单项 |
| CAR-04 | 横竖屏导航切换 | ui/AppNav.kt | 横竖屏切换采用不同导航结构 |
| CAR-05 | 通知冷启动朝向对齐 | ui/AppNav.kt | 从通知冷启动时界面朝向与目标页对齐（测试审查报告已修） |
| CAR-06 | 分屏封面高度适配 | ui/PlayerScreen.kt | 分屏下封面高度自适应（测试审查报告已修） |

### J. UI 与主题（UI，13 点）

| 编号 | 功能点 | 安卓文件 | 可判定行为描述 |
|---|---|---|---|
| UI-01 | 路由集合 | ui/AppNav.kt | library/discover/settings/soundEffect/dedupe/nasSources/player/playlist/{id}/nasBrowser/{id}?path=/fnosLogin/onlineSourceLogin 等路由 |
| UI-02 | 四 Tab | harmony Index.ets（对照） | 发现/歌曲/音源/我的四 Tab 主结构 |
| UI-03 | 音乐列表五 Tab | ui/LibraryScreen.kt | 歌曲/专辑/歌手/文件夹/收藏 Tab + 回顶 |
| UI-04 | 来源筛选 | ui/LibraryScreen.kt | 全部/网络/本地筛选 + 连接状态过滤 + 重新扫描 |
| UI-05 | 搜索浮层 | ui/SearchScreen.kt | 搜索历史；本地/曲库结果；在线音源胶囊；结果浮层覆盖当前页 |
| UI-06 | 在线结果操作 | ui/SearchScreen.kt | 播放在线/下载状态按钮/受限曲目弱化/FLAC 标识/加入歌单/编辑标签 |
| UI-07 | 播放页视觉 | ui/PlayerScreen.kt | 黑胶动画/水波纹/封面主色/歌词页 |
| UI-08 | 播放页顶栏菜单 | ui/PlayerScreen.kt | 音乐列表/音源/音效/设置/搜索/展开歌词/更多 |
| UI-09 | 播放页更多菜单 | ui/PlayerScreen.kt | 歌曲信息/播放队列/加入歌单/睡眠定时/刷新封面/收藏/离线缓存 |
| UI-10 | 在线八大音源 | data/OnlineMusicSearchApi.kt | 网易云/酷我/5sing/Audius/ccMixter/Wikimedia/QQ/酷狗 + MusicDL；渐进结果/相关性过滤/单源超时 |
| UI-11 | MusicDL 服务对接 | data/MusicDlServiceApi.kt | /api/sources、/api/search SSE、/api/stream、/api/cover、/api/lyric；自动探测/手动地址/取消搜索 |
| UI-12 | 音质分层与来源轮转 | harmony OnlineSearchService.ets（对照） | 在线结果去重、音质分层、来源轮转（安卓侧等价编排） |
| UI-13 | 在线搜索编排与缓存 | ui/ViewModels.kt（webSearchResults / rememberSearch） | 输入停顿 250ms 才搜索；任一音源出结果即渐进上屏；同一「关键词+音源」30s 内复用结果、缓存上限 12 条；异常兜底保住搜索流存活；切词/换源即时取消旧请求；搜索历史去重置顶、上限 20、清理打字中间态污染的历史前缀项，可单条/全部删除 |

### K. 权限与安全（SEC，7 点）

| 编号 | 功能点 | 安卓文件 | 可判定行为描述 |
|---|---|---|---|
| SEC-01 | 媒体读取权限 | ui/AppNav.kt | 申请 READ_MEDIA_AUDIO，未授权不扫描本地 |
| SEC-02 | 通知权限 | ui/AppNav.kt | 申请 POST_NOTIFICATIONS，影响前台通知显示 |
| SEC-03 | 删除授权 | data/MusicRepository.kt | 删除本地文件走 MediaStore 授权，被拒时提示 |
| SEC-04 | 鸿蒙权限申请 | harmony EntryAbility.ets | 申请 READ_MEDIA；被拒后页面级状态处理（当前骨架缺） |
| SEC-05 | 凭据加密（同 SRC-14） | data/NasClients.kt | 密码密文持久化，明文只在内存 |
| SEC-06 | 地址协议归一化（同 SRC-17） | data/OnlineMusicApi.kt, data/FnosApi.kt | 缺省协议补 https，用户显式填写的 http 予以保留；凭据加密不依赖协议强制升级 |
| SEC-07 | 防泄露校验 | data/NasClients.kt, data/FnosApi.kt | Range 206 校验 + 重定向保护，中继跳内网不泄露凭证 |

**功能点总数：131**（A22 + B21 + C18 + D7 + E10 + F8 + G8 + H11 + I6 + J13 + K7）。其中 122 点为初版，9 点（SRC-21/22、PLAY-20/21、LYRIC-16/17/18、SET-11、UI-13）为复核阶段补读 ViewModels.kt 后新增。

---

## 五、逐条对账表（核心产物）

> 每行：安卓功能点 → 鸿蒙现状 → 鸿蒙文件 → 缺口说明。"—"表示无对应文件。状态口径见 1.3。

### A. 音源与扫描对账

| 编号 | 鸿蒙现状 | 鸿蒙文件 | 缺口说明 |
|---|---|---|---|
| SRC-01 | 已实现 | model/Song.ets | SourceType 五类枚举与 Song 字段已在；需核对字段完整度（sampleRate/bitrate/channels/isFavorite 等）与安卓一致 |
| SRC-02 | 已实现 | services/MusicLibrary.ets | mediaLibrary 本地扫描已在；标签/时长/大小读取字段需与安卓 Song 对齐核验 |
| SRC-03 | 平台无对应需等效 | — | 鸿蒙无 SAF 目录树授权；需用系统文件选择器/picker 等效，方案交 S1 |
| SRC-04 | 未实现 | — | SMB 枚举缺失，README 明确 TODO |
| SRC-05 | 未实现 | — | WebDAV 枚举缺失，README 明确 TODO |
| SRC-06 | 部分 | services/FnosApi.ets | 有 tracks 分页/coverBytes/streamUrl/streamLength，但未接入曲库列表、未见 coverId 去重与总数统计 |
| SRC-07 | 部分 | services/OnlineMusicApi.ets | 有 ping/testConnection/search3/streamUrl/coverUrl，但 search3 未接入列表，无分页扫描/listRoot 编排 |
| SRC-08 | 部分 | services/online/OnlineSearchService.ets | 在线搜索服务已在，但未作为"音源类型"接入统一曲库 |
| SRC-09 | 未实现 | — | 最短时长过滤无对应实现 |
| SRC-10 | 未实现 | — | 排除文件夹/CONTAINS/EXACT 匹配无对应实现 |
| SRC-11 | 未实现 | — | 目录上限与失败不清库保护无对应实现 |
| SRC-12 | 未实现 | — | 扫描进度与取消无对应实现 |
| SRC-13 | 已实现 | services/MusicLibrary.ets, pages/SourceSettings.ets | preferences 音源 CRUD + 表单已在；删除二次确认/测试连接覆盖度需核验 |
| SRC-14 | 已实现 | services/MusicLibrary.ets | HUKS 凭据加解密已在，需核验密文持久化与安卓字段映射 |
| SRC-15 | 已实现 | services/FnosApi.ets | resolve() 地址解析已在（局域网/FN ID/Connect/自定义域名） |
| SRC-16 | 已实现 | services/FnosApi.ets | authx 签名 + mode=relay Cookie 已在 |
| SRC-17 | 已实现 | services/FnosApi.ets, services/OnlineMusicApi.ets | 地址解析已在；须按最终版口径核对——显式填写的 http 保留、仅缺省补 https，不得强制升级（否则公网纯 HTTP NAS 无法连接）；交 H1 核对实现 |
| SRC-18 | 部分 | services/FnosApi.ets | 有 streamHeaders/streamLength/重定向保护，但签名流无法直接交 AVPlayer，206 校验在播放链路未打通 |
| SRC-19 | 未实现 | — | 封面批量回填无对应实现 |
| SRC-20 | 未实现 | — | 扫描时同名 LRC/封面读取无对应实现 |
| SRC-21 | 部分 | services/OnlineMusicApi.ets, services/FnosApi.ets | 有 ping/testConnection/probe 单点探测能力，但无"连通状态翻转"编排：断连静默清库+清歌单引用+清队列、重连自动重扫、首次探测基线保护、状态未变不写库均未实现；交 S1 定状态管理方案 |
| SRC-22 | 部分 | services/OnlineMusicApi.ets, services/FnosApi.ets | 有 ping/probe 最小请求，但无"探测失败销毁缓存浏览器并重建重试"机制；需 S1 确认鸿蒙侧浏览器生命周期等效 |

### B. 播放内核对账

| 编号 | 鸿蒙现状 | 鸿蒙文件 | 缺口说明 |
|---|---|---|---|
| PLAY-01 | 部分 | services/PlaybackService.ets | AVPlayer + setQueue/play/togglePlayPause/next/prev/seek + 进度回调 + AUDIO 持续任务骨架已在；完整后台生命周期与 AVSession 缺失 |
| PLAY-02 | 未实现 | — | 音频焦点监听无对应实现 |
| PLAY-03 | 未实现 | — | 耳机拔出暂停无对应实现 |
| PLAY-04 | 平台无对应需等效 | services/PlaybackService.ets | 安卓 WakeLock 鸿蒙无直接对应，用 KEEP_BACKGROUND_RUNNING + 持续任务等效，方案交 S1 |
| PLAY-05 | 已实现 | services/PlaybackService.ets | setQueue 已在；索引/位置起播能力需核验是否与安卓一致 |
| PLAY-06 | 未实现 | — | 下一首插入无对应实现 |
| PLAY-07 | 未实现 | — | 按 sourceId 移除无对应实现 |
| PLAY-08 | 未实现 | — | 循环/随机模式无对应实现 |
| PLAY-09 | 未实现 | — | 状态节流写盘无对应实现（安卓已修频繁写盘缺陷） |
| PLAY-10 | 未实现 | — | 断点恢复无对应实现（队列/索引/位置/模式/currentId） |
| PLAY-11 | 未实现 | — | 队列 id 安全序列化无对应实现（安卓已修换行符缺陷） |
| PLAY-12 | 平台无对应需等效 | — | MediaSession 通知栏/锁屏控制在鸿蒙需 AVSession 等效，README 明确 TODO，交 S1 |
| PLAY-13 | 未实现 | — | 下一首预载无对应实现 |
| PLAY-14 | 平台无对应需等效 | — | MediaController 异步连接为安卓 C/S 架构产物；鸿蒙需本地服务绑定/状态管理等效，交 S1 |
| PLAY-15 | 部分 | services/PlaybackService.ets | AVPlayer 有 time/duration 回调，但无 100ms 对外位置流供歌词滚动 |
| PLAY-16 | 未实现 | — | 音量读写无对应实现（需核验 AVPlayer 是否封装） |
| PLAY-17 | 部分 | services/OnlineMusicApi.ets | 有错误码中文映射，但播放侧无统一 friendlyError 映射 |
| PLAY-18 | 已实现 | services/PlaybackService.ets | seek 已在 |
| PLAY-19 | 未实现 | — | 睡眠定时器无对应实现；须避免安卓"误开始播放"缺陷 |
| PLAY-20 | 部分 | services/online/OnlineSearchService.ets, services/FnosApi.ets, services/OnlineMusicApi.ets | 有 resolveUrl/lyric 与 streamUrl/coverUrl，但无"在线曲目临时登记内存曲库、startingTrackId 准备动画、无公开地址时自动换源、直链失效重搜重播、自研音源整首缓存再播、失败静默"的完整播放链路；交 S1 定在线播放等效架构 |
| PLAY-21 | 未实现 | — | 竖屏四态/横屏三态模式切换无对应实现（鸿蒙连基础循环/随机也未实现） |

### C. 歌词封面对账

| 编号 | 鸿蒙现状 | 鸿蒙文件 | 缺口说明 |
|---|---|---|---|
| LYRIC-01 | 未实现 | — | LRC 解析（offset/多时间戳/排序）无对应实现 |
| LYRIC-02 | 未实现 | — | 纯文本时间轴无对应实现 |
| LYRIC-03 | 未实现 | — | 歌词多来源回退无对应实现 |
| LYRIC-04 | 未实现 | — | 歌词偏移叠加无对应实现 |
| LYRIC-05 | 部分 | services/online/sources/MiguSource.ets, KuwoSource.ets | 咪咕/酷我有 lyric() 方法，但无 LRCLIB/NETEASE 通用歌词搜索下载 |
| LYRIC-06 | 未实现 | — | 搜索缓存/熔断/竞速/打分无对应实现 |
| LYRIC-07 | 未实现 | — | 歌词预取无对应实现 |
| LYRIC-08 | 未实现 | — | 歌词私有目录保存无对应实现 |
| LYRIC-09 | 未实现 | — | 封面双源匹配（网易云+iTunes）无对应实现 |
| LYRIC-10 | 未实现 | — | 封面缓存与失败冷却无对应实现 |
| LYRIC-11 | 未实现 | — | 封面 URL 抓取校验无对应实现 |
| LYRIC-12 | 部分 | services/FnosApi.ets, services/OnlineMusicApi.ets | 有 coverBytes/coverUrl，但未接入 UI 与本地曲库回填 |
| LYRIC-13 | 未实现 | — | 搜索源 token 与歌曲映射无对应实现 |
| LYRIC-14 | 部分 | services/online/sources/MiguSource.ets | 在线源内嵌 lyricUrl 构造，但无安卓式统一 lyricUrl/streamUrl 契约 |
| LYRIC-15 | 部分 | services/online/OnlineSearchService.ets | 有 lyric() 编排，但播放页未显示在线歌词（未接入 UI） |
| LYRIC-16 | 未实现 | — | 歌词/封面加载让路（网络曲目延后 600ms）、失败不标记已尝试可重试、切歌取消上一首附加任务均无对应实现 |
| LYRIC-17 | 未实现 | — | 本地/网络标签读取分流（内嵌 vs NasRandomAccessReader）、内嵌歌词作为回退源无对应实现 |
| LYRIC-18 | 未实现 | — | 歌词按匹配分逐个尝试候选、落盘顺带保存封面、服务音源同 token 封面、手动/自动下载开关区分均无对应实现 |

### D. 歌单收藏对账

| 编号 | 鸿蒙现状 | 鸿蒙文件 | 缺口说明 |
|---|---|---|---|
| FAV-01 | 未实现 | — | 歌单 CRUD 无对应实现 |
| FAV-02 | 未实现 | — | 歌单增删歌曲无对应实现 |
| FAV-03 | 未实现 | — | 收藏切换与持久化无对应实现 |
| FAV-04 | 未实现 | — | 最近播放/播放记录无对应实现 |
| FAV-05 | 部分 | model/Song.ets, model/NasSource.ets | 有 Song/NasSource 模型，但无 Playlist/PlaylistSong 实体与持久化 |
| FAV-06 | 未实现 | — | 批量 id 分批查询无对应实现 |
| FAV-07 | 未实现 | — | 歌单详情与播放全部无对应实现 |

### E. 音效对账

| 编号 | 鸿蒙现状 | 鸿蒙文件 | 缺口说明 |
|---|---|---|---|
| FX-01 | 未实现 | — | 音效模式三态无对应实现 |
| FX-02 | 未实现 | — | ViPER 模块/预设无对应实现 |
| FX-03 | 未实现 | — | 车载预设无对应实现 |
| FX-04 | 未实现 | — | 10 段 EQ 序列化无对应实现 |
| FX-05 | 平台无对应需等效 | — | 安卓 audiofx 效果器鸿蒙无直接对应，需鸿蒙音频能力等效，交 S1 裁决边界 |
| FX-06 | 平台无对应需等效 | — | 输出设备检测鸿蒙能力待核，交 S1 |
| FX-07 | 平台无对应需等效 | — | V4A 为安卓生态概念，鸿蒙无对应，需决策是否保留提示或裁剪，交 S1/用户 |
| FX-08 | 未实现 | — | 有效性探测与防残留无对应实现 |
| FX-09 | 平台无对应需等效 | — | setAudioSessionId 实时提交为安卓机制，需等效，交 S1 |
| FX-10 | 未实现 | — | 音效设置页无对应实现 |

### F. 去重对账

| 编号 | 鸿蒙现状 | 鸿蒙文件 | 缺口说明 |
|---|---|---|---|
| DUP-01 | 未实现 | — | 三级判定无对应实现 |
| DUP-02 | 未实现 | — | 元数据相似度算法无对应实现 |
| DUP-03 | 未实现 | — | UnionFind 分组无对应实现 |
| DUP-04 | 未实现 | — | keeper 音质排序无对应实现 |
| DUP-05 | 未实现 | — | 阈值即时重分组无对应实现 |
| DUP-06 | 未实现 | — | 分析控制无对应实现 |
| DUP-07 | 未实现 | — | 忽略/恢复与试听无对应实现 |
| DUP-08 | 未实现 | — | 删除确认无对应实现 |

### G. 下载对账

| 编号 | 鸿蒙现状 | 鸿蒙文件 | 缺口说明 |
|---|---|---|---|
| DL-01 | 未实现 | — | NAS 歌曲下载无对应实现 |
| DL-02 | 未实现 | — | 在线结果下载无对应实现 |
| DL-03 | 未实现 | — | 分块与完整性校验无对应实现 |
| DL-04 | 未实现 | — | 下载进度无对应实现 |
| DL-05 | 未实现 | — | 下载目录与路径清洗无对应实现 |
| DL-06 | 未实现 | — | 下载登记保护窗口无对应实现 |
| DL-07 | 未实现 | — | 下载后登记媒体库无对应实现 |
| DL-08 | 未实现 | — | 文件名清洗无对应实现 |

### H. 设置对账

| 编号 | 鸿蒙现状 | 鸿蒙文件 | 缺口说明 |
|---|---|---|---|
| SET-01 | 未实现 | — | 主题外观无对应实现 |
| SET-02 | 未实现 | — | 封面取色与色源无对应实现 |
| SET-03 | 未实现 | — | 水波纹开关无对应实现 |
| SET-04 | 未实现 | — | 自动封面/歌词下载无对应实现 |
| SET-05 | 未实现 | — | 自动扫描与播放记忆无对应实现 |
| SET-06 | 未实现 | — | 歌词源与偏移无对应实现 |
| SET-07 | 未实现 | — | 缓存与睡眠定时无对应实现 |
| SET-08 | 未实现 | — | 下载目录入口无对应实现 |
| SET-09 | 未实现 | — | 关于页无对应实现 |
| SET-10 | 部分 | services/MusicLibrary.ets | preferences 已在，但仅音源相关；完整设置字段与迁移标记未建 |
| SET-11 | 部分 | services/online/OnlineSearchService.ets, services/OnlineMusicApi.ets | 有咪咕/酷我注册与 Subsonic 客户端，但无"启用音源 key 管理+一次性迁移+白名单过滤+至少保留一个"，也无本机音源服务地址自动探测/手动测试/连接状态/恢复默认；交 S1 定在线音源编排边界 |

### I. 车机对账

| 编号 | 鸿蒙现状 | 鸿蒙文件 | 缺口说明 |
|---|---|---|---|
| CAR-01 | 未实现 | — | 横屏双栏发现页无对应实现 |
| CAR-02 | 部分 | components/PlayerBar.ets | 有底部播放条，无完整竖屏播放页 |
| CAR-03 | 未实现 | — | 车机播放页菜单无对应实现 |
| CAR-04 | 部分 | pages/Index.ets | 有四 Tab，但无横竖屏差异化导航 |
| CAR-05 | 未实现 | — | 通知冷启动朝向对齐无对应实现 |
| CAR-06 | 未实现 | — | 分屏封面高度适配无对应实现 |

### J. UI 与主题对账

| 编号 | 鸿蒙现状 | 鸿蒙文件 | 缺口说明 |
|---|---|---|---|
| UI-01 | 部分 | pages/Index.ets | 仅四 Tab 静态切换；安卓 11+ 路由（音效/去重/歌单/浏览器/登录等）未建 |
| UI-02 | 已实现 | pages/Index.ets | 四 Tab 发现/歌曲/音源/我的已在（profile 页为 TODO 文案） |
| UI-03 | 部分 | components/SongList.ets, pages/Index.ets | 有歌曲列表，无专辑/歌手/文件夹/收藏 Tab 与回顶 |
| UI-04 | 部分 | pages/Index.ets | 有音源列表，无歌曲的来源筛选与连接状态过滤 |
| UI-05 | 未实现 | — | 搜索浮层（历史/本地/在线胶囊）无对应实现 |
| UI-06 | 未实现 | — | 在线结果操作无对应实现 |
| UI-07 | 部分 | components/PlayerBar.ets | 有播放条，无黑胶动画/水波纹/封面主色/歌词页 |
| UI-08 | 未实现 | — | 播放页顶栏菜单无对应实现 |
| UI-09 | 未实现 | — | 播放页更多菜单无对应实现 |
| UI-10 | 部分 | services/online/OnlineSearchService.ets | 阶段1仅咪咕+酷我两源（QQ/网易云未注册），安卓八大源 + MusicDL |
| UI-11 | 平台无对应需等效 | — | 安卓依赖本机 MusicDL 5000 服务；鸿蒙方案B走官方/第三方直连，不内置商业非官方接口，交 S1 |
| UI-12 | 已实现 | services/online/OnlineSearchService.ets | 去重、音质分层、来源轮转、单源 35s 超时已在 |
| UI-13 | 部分 | services/online/OnlineSearchService.ets | 有单源 35s 超时与结果聚合，但无"输入停顿 250ms、渐进上屏、30s 重复搜索缓存(上限 12)、异常兜底保流存活、切词取消旧请求、搜索历史去重置顶与前缀清理"；搜索历史、缓存上限均未接入 |

### K. 权限与安全对账

| 编号 | 鸿蒙现状 | 鸿蒙文件 | 缺口说明 |
|---|---|---|---|
| SEC-01 | 平台无对应需等效 | — | 安卓 READ_MEDIA_AUDIO 对应鸿蒙 READ_MEDIA，已在 EntryAbility 申请，权限语义差异交 S1 |
| SEC-02 | 平台无对应需等效 | — | POST_NOTIFICATIONS 鸿蒙权限模型不同，交 S1 |
| SEC-03 | 平台无对应需等效 | — | MediaStore 删除授权在鸿蒙需文件访问授权等效，交 S1 |
| SEC-04 | 部分 | entryability/EntryAbility.ets | 有 READ_MEDIA 申请，但被拒后无页面级状态处理与引导 |
| SEC-05 | 已实现 | services/MusicLibrary.ets | HUKS 加密已在（同 SRC-14） |
| SEC-06 | 已实现 | services/FnosApi.ets, services/OnlineMusicApi.ets | 协议归一化口径同 SRC-17（显式 http 保留、缺省补 https）；凭据加密独立保障，不依赖协议强制升级 |
| SEC-07 | 部分 | services/FnosApi.ets | 有重定向保护，Range/206 校验在播放链路未打通（同 SRC-18） |

### 5.1 对账结论分布（统计口径）

| 状态 | 数量 | 占比 |
|---|---|---|
| 已实现 | 13 | 9.9% |
| 部分 | 27 | 20.6% |
| 未实现 | 79 | 60.3% |
| 平台无对应需等效 | 12 | 9.2% |
| **合计** | **131** | 100% |

> 结论：鸿蒙骨架具备"音源模型 + 本地扫描 + 凭据加密 + Subsonic/FNOS 客户端 + AVPlayer 骨架 + 在线搜索骨架 + 四 Tab"，但播放内核控制层、歌词封面、歌单收藏、音效、去重、下载、设置、搜索页、完整播放页与车机基本为空白。约 80.9% 功能点（未实现 79 + 部分 27）需 H1 新建或补全，9.2% 需 S1 先裁决等效方案。

---

## 六、鸿蒙端页面清单与状态表

### 6.1 页面清单

| 页面 | 路由/标识 | 入口 | 出口 | 关键状态 |
|---|---|---|---|---|
| 主框架四 Tab | Index | 冷启动 | 退出应用 | 权限未定/正常 |
| 发现页 | discover | Tab1 | 详情/搜索 | 空/加载/失败/无网 |
| 歌曲页 | library | Tab2 | 播放页/歌曲菜单 | 空/加载/无网/权限被拒/筛选态 |
| 音源页 | nasSources | Tab3 | 音源表单/浏览器 | 空/已连接/失败 |
| 我的页 | profile | Tab4 | 设置/歌单/历史 | 空/正常 |
| 音源表单/测试 | sourceForm | 音源页新增/编辑 | 保存返回/测试 | 编辑中/测试中/成功/失败 |
| NAS 浏览器 | nasBrowser/{sourceId}?path= | 音源页 | 播放/返回上级 | 加载/空/失败/无网 |
| FNOS 登录 | fnosLogin?sourceId= | 音源页 | 登录成功/返回 | 编辑中/探测中/成功/失败 |
| 在线音源登录 | onlineSourceLogin?sourceId= | 音源页 | 成功/返回 | 编辑中/测试/失败 |
| 搜索浮层 | searchOverlay | 各页搜索按钮 | 播放/下载/关闭 | 输入/加载/空/失败/无网 |
| 播放页 | player | 播放条/通知点击 | 收起/更多菜单 | 加载/播放中/暂停/错误 |
| 歌单详情 | playlist/{id} | 我的页/播放页加入 | 播放全部/返回 | 空/正常 |
| 音效中心 | soundEffect | 播放页/设置 | 返回 | 加载/不支持/正常 |
| 去重页 | dedupe | 设置 | 返回 | 未分析/分析中/结果/删除确认 |
| 设置页 | settings | 我的页/播放页 | 各子设置/返回 | 正常/权限引导 |
| 下载管理 | downloads | 设置/我的 | 返回 | 空/下载中/完成/失败 |

### 6.2 通用状态定义（逐页适用）

| 状态 | 呈现要求（可判定） |
|---|---|
| 空态 | 列表无数据时展示"暂无内容"文案与对应引导按钮（如去添加音源/去授权），不展示骨架残留 |
| 加载 | 请求期间展示加载指示；超过阈值无响应展示"加载失败，重试" |
| 失败 | 展示中文错误文案（对齐 friendlyError 口径）与重试按钮；不静默失败 |
| 无网 | 展示"网络不可用"；已缓存内容仍可展示；在线操作禁用并提示 |
| 权限被拒 | 展示被拒原因与"去设置"引导；不反复弹系统权限框 |
| 返回键 | 浮层/子页返回上一级；表单页返回时若有未保存修改给出二次确认；主 Tab 页返回键退出应用需二次确认 |

### 6.3 关键异常流

1. **扫描失败**：目录读取失败/截断时保留上次曲库，不清空；提示"部分目录读取失败"，不整源替换。
2. **播放失败**：在线源 206 校验失败或重定向到内网时中断并提示"音源不可用"，不静默。
3. **搜索无结果**：展示空态与"切换音源"入口，不展示上一次结果。
4. **登录过期**：FNOS token 失效提示重新登录；密码不回填。
5. **下载中断**：保留已完成分片，失败提示重试；不完整文件不登记进媒体库。
6. **睡眠定时结束**：正在播放则暂停并提示，已暂停仅提示，绝不开始播放。
7. **清缓存**：保留当前播放曲目的缓存文件，不清掉正在播放内容。

---

## 七、可判定验收标准（覆盖 P0）

> 句式：给定 X，执行 Y，则 Z。每条可被测试直接判定。编号对应功能点。

### 音源与扫描
- AC-SRC-02：给定本机有 3 个音频文件且已授予 READ_MEDIA，执行打开歌曲页，则列表显示 3 条且标题/时长与文件一致。
- AC-SRC-04：给定已配置可达 SMB 音源，执行添加并扫描，则列出该共享下全部音频文件且数量与服务端一致。
- AC-SRC-05：给定已配置可达 WebDAV 音源，执行扫描，则递归列出子目录音频且可通过 Range 播放。
- AC-SRC-06：给定 FNOS 音源有 1200 首、每页 100，执行扫描，则曲库最终为 1200 条且无重复封面项。
- AC-SRC-07：给定 Subsonic 音源分页返回 3 页，执行扫描，则曲库合并 3 页且第三页后停止请求。
- AC-SRC-09：给定最短时长设为 30 秒且存在 20 秒曲目，执行扫描，则该 20 秒曲目不出现在曲库。
- AC-SRC-10：给定排除文件夹设为 "ringtones"、匹配 CONTAINS 且存在路径 /ringtones/a.mp3，执行扫描，则该曲目被排除。
- AC-SRC-11：给定某目录第 100 项读取失败，执行扫描，则已有曲目保留且提示"部分目录读取失败"，曲库不被清空。
- AC-SRC-12：给定扫描进行中，执行点击取消，则扫描停止且不写入任何部分结果。
- AC-SRC-13：给定存在音源 A，执行编辑名称并保存后重进音源页，则名称为新值；执行删除并确认，则音源 A 消失。
- AC-SRC-14：给定保存音源密码后重启应用，则凭据以密文持久化且明文不出现在 preferences。
- AC-SRC-15：给定输入 FN ID "mynas"，执行解析，则得到 https://mynas.5ddd.com 且标记中继。
- AC-SRC-17：给定用户显式填写 http://nas.example.com，执行解析，则保留 http 不强制升级；给定未填协议的地址 nas.example.com，执行解析，则缺省补 https。

### 播放内核
- AC-PLAY-01：给定正在播放，执行切到后台并锁屏，则音频持续播放且锁屏可见播放控制。
- AC-PLAY-02：给定正在播放且被其他应用抢占焦点，执行抢占，则本应用暂停。
- AC-PLAY-03：给定正在播放且拔出耳机，则播放暂停。
- AC-PLAY-05：给定队列含 5 首，执行从第 3 首 30 秒处起播，则当前为第 3 首且进度为 30 秒。
- AC-PLAY-06：给定队列 3 首且当前第 1 首，执行 playNext 插入新曲，则新曲位于第 2 首且当前播放不变。
- AC-PLAY-07：给定队列中 sourceId=X 有 2 首，执行按 sourceId 移除，则这 2 首从队列消失。
- AC-PLAY-08：给定循环模式设为单曲，执行播完当前曲，则重播当前曲；设为随机时下一首不按序。
- AC-PLAY-10：给定上次停在队列第 4 首 90 秒且 repeat=循环，执行冷启动，则恢复第 4 首 90 秒与循环模式。
- AC-PLAY-11：给定队列 id 含换行符，执行保存后恢复，则 id 完整且队列不损坏。
- AC-PLAY-12：给定正在播放，执行下拉通知栏，则显示曲目信息与播放/暂停/下一首；点击则打开播放页。
- AC-PLAY-15：给定正在播放且打开歌词页，则歌词随播放位置滚动，位置更新间隔不超过 100ms。
- AC-PLAY-18：给定播放中进度 50%，执行拖到 80%，则进度变为 80% 且从该处继续。
- AC-PLAY-19：给定正在播放且定时 10 分钟，执行等待到期，则播放暂停并提示"已暂停播放"；给定已暂停，执行到期，则仅提示、不开始播放。

### 歌词封面
- AC-LYRIC-01：给定 LRC 含 [offset:500] 与一行两时间戳，执行解析，则两时间戳均生成且整体偏移 500ms。
- AC-LYRIC-02：给定纯文本 10 行歌词、歌曲 200 秒，执行解析，则每行间隔 20 秒。
- AC-LYRIC-09：给定歌曲标题/艺人可匹配网易云与 iTunes，执行自动匹配，则展示封面且本地缓存命中。
- AC-LYRIC-12：给定 FNOS 曲目有 coverId，执行播放，则播放页显示对应封面。

### 歌单收藏
- AC-FAV-01：给定无歌单，执行创建"开车"，则出现该歌单；执行重命名为"通勤"，则名称更新；执行删除并确认，则消失。
- AC-FAV-03：给定歌曲未收藏，执行收藏，则状态变为已收藏且重启后保持。
- AC-FAV-07：给定歌单含 4 首，执行播放全部，则队列为这 4 首且从第 1 首开始。

### 音效
- AC-FX-01：给定音效模式为 VIPER，执行切到 OFF，则音效链不再生效并恢复原声。
- AC-FX-04：给定 10 段 EQ 各设值，执行保存后重进音效页，则各段值与保存前一致。
- AC-FX-05：给定启用 Equalizer 且播放中，执行调节某频段，则声音按该频段变化（等效实现，具体能力由 S1 界定后细化）。
- AC-FX-10：给定进入音效中心，则模式/预设/模块/EQ/强度/恢复默认控件均可操作且状态可持久化。

### 去重
- AC-DUP-01：给定两首同名同大小同码率曲目，执行分析，则归为 SAME_AUDIO 组。
- AC-DUP-04：给定一组含 128k 与 320k 两首，执行分析，则 keeper 为 320k。
- AC-DUP-05：给定分析结果，执行把阈值从 0.8 调到 0.6，则仅重新分组、不重新扫描（无二次分析耗时）。
- AC-DUP-08：给定勾选 1 首要删除，执行删除并二次确认选择"仅移出曲库"，则该曲从曲库消失且源文件仍在。

### 下载
- AC-DL-01：给定 NAS 音源可达且选 1 首，执行下载，则本地生成完整文件且可通过完整性校验。
- AC-DL-04：给定下载 10MB 文件，执行下载，则进度从 0 递增到 100%。
- AC-DL-05：给定下载目录含非法字符路径，执行设置，则被清洗为合法路径且不含 ".."。
- AC-DL-07：给定下载完成，则曲目出现在本地歌曲列表。

### 设置
- AC-SET-01：给定当前浅色，执行切到深色，则全应用界面切换深色且重启后保持。
- AC-SET-05：给定播放记忆开且上次在队列第 2 首，执行冷启动，则恢复播放状态与位置。
- AC-SET-07：给定缓存上限 512MB 且当前 600MB，执行清理，则缓存降到不超过 512MB 且保留当前播放曲目。

### 车机与 UI
- AC-CAR-01：给定设备横屏，执行进入发现页，则显示左列表右详情双栏。
- AC-CAR-05：给定从通知栏冷启动播放页，则界面朝向与目标页一致、无错向。
- AC-UI-03：给定曲库有多专辑，执行切到专辑 Tab，则按专辑分组展示。
- AC-UI-05：给定输入关键词"周杰伦"，执行搜索，则返回本地/曲库/在线三类结果且在线胶囊可切换音源。
- AC-UI-06：给定在线结果含受限曲目，执行展示，则受限曲目弱化且不可播放下载；FLAC 曲目显示 FLAC 标识。

### 权限与安全
- AC-SEC-04：给定首次启动无 READ_MEDIA，执行申请并拒绝，则歌曲页显示空态与"去设置"引导、不反复弹框；给定去设置开启后返回，则自动扫描并展示本地歌曲。
- AC-SEC-07：给定 FNOS 中继返回 302 到内网地址，执行播放，则请求被拒绝并提示，不携带凭证跳转。

### 复核新增功能点（SRC-21/22、PLAY-20/21、LYRIC-16/17/18、SET-11、UI-13）
- AC-SRC-21：给定音源 X 从连通变为断开，进入网络音源列表探测，则该源曲库被清空、歌单引用与播放队列中该源曲目被移除、FNOS 会话被清除，且全程无提示弹窗。
- AC-SRC-21b：给定音源 X 冷启动时网络未就绪导致首次探测失败，执行进入列表，则不删除该源曲库（仅建立基线）。
- AC-SRC-21c：给定音源 X 从断开恢复连通，执行进入列表，则自动重新扫描该源且曲库恢复，无提示弹窗。
- AC-SRC-22：给定音源探测抛 IOException，执行 ping，则销毁缓存浏览器重建后再试一次；探测只发最小请求不拉取整库曲库。
- AC-PLAY-20：给定在线曲目在当前音源无公开地址且另一已启用音源有同名同歌手版本，执行播放，则自动切换到该版本并可出声；给定版本为 Live/翻唱/伴奏，则不作为换源候选。
- AC-PLAY-20b：给定在线曲目直链失效，执行重播，则按歌名重新搜索并取排序第一条解析新直链播放；给定解析或缓存失败，则全程不弹提示文案。
- AC-PLAY-21：给定竖屏模式，执行循环模式切换，则按顺序→单曲→列表→随机四态轮换；给定横屏模式，则按三态轮换。
- AC-LYRIC-16：给定网络曲目正在缓冲且未完成首块下载，执行切歌加载歌词，则在线歌词匹配延后 600ms 执行；给定自动匹配失败，则下次播放该曲可再次尝试。
- AC-LYRIC-17：给定本地曲目含内嵌歌词，执行播放，则读取内嵌标签与歌词；给定网络曲目，则不发 Range 请求读内嵌标签，仅用同名 .lrc 或已下载歌词。
- AC-LYRIC-18：给定歌词候选列表第一名无歌词，执行自动下载，则按匹配分逐个尝试直到取到可用歌词；歌词保存后封面被一并保存。
- AC-SET-11：给定启用音源只剩一个，执行关闭该音源，则关闭无效、至少保留一个；给定本机服务地址，执行保存并测试失败，则地址保留且显示失败原因。
- AC-UI-13：给定 30s 内以相同关键词与音源组合重复搜索，执行第二次搜索，则直接复用上次结果、无新网络请求；给定输入连续字符，则停顿 250ms 后才发起搜索。

---

## 八、P0 / P1 / P2 范围与明确不做

> 基线约束：用户要求"安卓端全功能对齐，非 MVP"。因此 P0 覆盖安卓核心与主要功能的完整对齐；P1/P2 只放路线图明确标注的体验增强与可选建议。**音效链因路线图列为 P0（音质第 1 层 ReplayGain + EQ + 音质中心），纳入 P0，但其鸿蒙实现边界待 S1 裁决。**

### 8.1 "如果只有两周，先做什么"（P0 内部波次）

P0 不做功能删减，只做交付波次排序，确保先"能播起来、能对齐主路径"：

- **波次 1 · 能播**：PLAY-01/05/18、SEC-04、SRC-01/02/13/14、UI-02（本地+音源骨架与播放闭环）。
- **波次 2 · 音源齐全**：SRC-04/05/06/07/21/22、SRC-15/16/17/18、PLAY-12/19/20、SET-11、UI-01/13（网络音源 + 连通状态翻转 + 在线播放链路 + 后台/锁屏 + 定时 + 路由 + 搜索编排）。
- **波次 3 · 核心体验**：LYRIC-01/02/03/04/09/12/16/17/18、PLAY-21、FAV-01/02/03/07、UI-03/04/05/06/07/08/09、SET（歌词封面 + 歌单收藏 + 播放页/搜索页 + 设置）。
- **波次 4 · 完整对齐**：PLAY-02/03/06/07/08/09/10/11/13/14/15/16/17、FX 全组、DUP 全组、DL 全组、CAR 全组、SRC-03/08/09/10/11/12/19/20、LYRIC-05/06/07/08/10/11/13/14/15。

### 8.2 P0（必须做，全功能对齐）

- 音源与扫描：SRC-01~22（除 SRC-03 待等效外均需落地）
- 播放内核：PLAY-01~21
- 歌词封面：LYRIC-01~18
- 歌单收藏：FAV-01~07
- 音效：FX-01~10（边界待 S1）
- 去重：DUP-01~08
- 下载：DL-01~08
- 设置：SET-01~11
- 车机：CAR-01~06
- UI 与主题：UI-01~13（UI-11 待等效）
- 权限与安全：SEC-01~07（合计 131 点）

### 8.3 P1（体验增强，路线图明确项）

- 音质第 1 层 ReplayGain 与音质中心增强（路线图 P0 增强，作为对标安卓之上的增量，非对齐项）
- Windows/Harmony 编译可用性（路线图 P1，需 DevEco 环境）
- 在线音源扩展到安卓八大源 + MusicDL 对接能力（UI-10/11 的完整化，受合规边界约束）
- 应用图标、bundleName 占位符正式化（README TODO）

### 8.4 P2（可选）

- Jellyfin / Emby 音源（路线图 P1，非安卓现状）
- 网络电台（路线图 P1）
- 自定义 JSON 音源（路线图 P1）
- 智能歌单、可视化、相似推荐（路线图 P2）
- m3u 导入导出（路线图 P2）

### 8.5 明确不做（与路线图一致）

- 播客 / RSS
- 有声书
- 网盘 WebDAV 预设
- 多设备云同步
- 内置任何商业平台非官方接口（在线音源由用户自行添加、自担合规责任）

---

## 九、交互说明（关键交互与边界）

1. **播放条 → 播放页**：点击底部播放条任意非按钮区域展开播放页；按钮区域只触发对应控制，不误触展开。
2. **歌词滚动**：播放页每 100ms 取一次位置，高亮当前行；用户拖动歌词行可 seek 到该时间点；偏移设置实时生效。
3. **封面匹配**：无本地封面时按设置自动双源匹配；匹配失败进入冷却，不在每次打开时重复请求。
4. **搜索浮层**：浮层覆盖当前页，返回键先关浮层再退页面；搜索历史可清空。
5. **在线曲目**：受限曲目弱化且禁用播放/下载；可切换音源胶囊重搜；下载完成后转为本地曲目并保留同源歌词 token。
6. **音效调节**：调节参数即时试听；恢复默认需二次确认。
7. **去重删除**：默认仅移出曲库；选择"删除源文件"需二次确认并提示不可恢复。
8. **睡眠定时**：到点行为严格按 PLAY-19 验收；定时中再次进入可取消。
9. **横竖屏**：横屏优先双栏发现页，竖屏优先播放页；切屏保留当前播放与队列状态。

---

## 十、未决问题清单（需团长/用户/S1 决策）

| 编号 | 问题 | 影响范围 | 需谁决策 |
|---|---|---|---|
| Q-01 | 音效链鸿蒙实现边界：audiofx 五类效果器在 HarmonyOS NEXT 可用能力范围与等效方案 | FX-05/06/07/09、P0 范围可行性 | S1 裁决 + 用户确认预期 |
| Q-02 | FNOS authx 签名流如何在 AVPlayer 播放（签名头/Range/重定向保护无法直接交 AVPlayer） | SRC-06/18、PLAY-01、LYRIC-12 | S1 裁决等效方案 |
| Q-03 | SMB/WebDAV 在鸿蒙的枚举与文件访问能力等效（无 smbj 直接对应） | SRC-04/05、DL-01 | S1 裁决 |
| Q-04 | SAF 添加文件夹、MediaStore 删除授权的鸿蒙等效机制 | SRC-03、SEC-03 | S1 裁决 |
| Q-05 | 通知栏/锁屏控制是否以 AVSession 等效、能力与安卓差异 | PLAY-12、CAR | S1 裁决 |
| Q-06 | MediaController 异步连接/pendingActions 的等效架构（鸿蒙无 C/S 同名机制） | PLAY-14 | S1 裁决 |
| Q-07 | 在线音源范围：阶段1 咪咕+酷我 vs 安卓八大源；商业平台非官方接口合规边界 | UI-10/11、LYRIC-05 | 用户确认 + S1 |
| Q-08 | V4A 安装检测在鸿蒙是否保留（鸿蒙生态无 V4A） | FX-07 | 用户决策裁剪或替换 |
| Q-09 | 睡眠定时器/音量/耳机拔出等系统事件在鸿蒙的可用性 | PLAY-02/03/16/19 | S1 裁决 |
| Q-10 | 复核阶段已补读 ViewModels.kt 的 1–900、1401–1998 行并纳入 9 个新功能点；但 `NasRepository.kt` 全篇与 `ViewModels.kt` 的 901–1400 行在读取时触发用户拒绝共享敏感内容（`USER_DECISION=REJECTED_SENSITIVE_SHARING`）。这些区段可能包含 playlist 内部操作、scan 编排、音效等逻辑，本 PRD 未据此新增功能点。需确认：这些区段是否存在尚未纳入的安卓功能点 | SRC/PLAY/DUP/FAV 可能遗漏 | 用户决定是否解除拒绝；若保持拒绝，则按现有 131 点冻结并接受潜在遗漏 |
| Q-11 | bundleName 占位符与应用图标正式化所需信息（包名、Logo 素材） | P1 项 | 用户提供 |
| Q-12 | 本机无 DevEco SDK，编译与真机验证由谁在何环境完成 | 全量验收 | 团长/用户安排 |
| Q-13 | "跟安卓一模一样"在平台等效差异处（音效/通知/文件访问）以"能力等效"还是"界面一致"为验收口径 | 全局验收标准 | 用户拍板 |

---

## 附录 A：对账状态快速索引

- **已实现（13）**：SRC-01/02/13/14/15/16/17、PLAY-05/18、UI-02/12、SEC-05/06
- **部分（27）**：SRC-06/07/08/18/21/22、PLAY-01/15/17/20、LYRIC-05/12/14/15、SET-10/11、CAR-02/04、UI-01/03/04/07/10/13、SEC-04/07
- **平台无对应需等效（12）**：SRC-03、PLAY-04/12/14、FX-05/06/07/09、UI-11、SEC-01/02/03
- **未实现（79）**：其余全部功能点

> 说明：本 PRD 交付后，S1 需针对"平台无对应需等效"12 点逐条给出方案并回填 `docs/03-双端差异对照表.md`；Q1 据第七章验收标准反推测试矩阵并标注真机依赖；所有"待验证"项须在用户 DevEco 环境确认。
