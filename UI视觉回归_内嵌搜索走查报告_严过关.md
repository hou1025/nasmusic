# UI 视觉回归 + 内嵌搜索走查报告（新方案）

> 执行人：严过关 ｜ 被测包：`app/build/outputs/apk/debug/app-debug.apk`（103,296,298 字节，versionName 2.3.94 / versionCode 131）
> 环境：emulator-5554，1080×2400，density 420；adb 命令均加 `MSYS_NO_PATHCONV=1`
> 方法：每页截图 + `uiautomator dump` bounds 双验证；所有按钮均用 `input tap` / `input swipe` 真点真划
> 未修改任何代码。

## 〇、必答问题

**「本次改动是否还有文字截断 / 半屏 / 遮挡 / 手势冲突？」**

**答：部分。**
- 文字截断：**主界面顶栏五按钮与播放页 5 图标行均通过**（dump 中文字完整、bounds 正常）；**横屏顶栏「设置」右边缘与系统导航栏有约 9px 重叠，存在轻微裁切风险**（低）。
- 半屏：**通过**。音源/音效/设置三页均占满内容区，底部迷你播放器在 y≈2068–2263，无 86% 半屏留白。
- 遮挡：竖屏无遮挡；**横屏右侧系统导航栏压住卡片右缘与顶栏最右侧**（低/中）。
- 手势冲突：**通过**。左右滑五面板、内容区上滑均未误触发播放页或歌词展开。
- 但发现**更严重的非视觉问题**：在线搜索结果**点播失败**（ExoPlayer Source error），且界面无任何错误提示。见 V-01。

---

## 一、通过项清单（附证据）

| # | 检查项 | 证据 | 结论 |
|---|---|---|---|
| P-01 | 顶栏五按钮文字完整 | `qa_reg_A1.png`；dump：`音乐列表 [92,173][221,219]`、`搜索 [365,173][430,219]`、`音源 [557,173][622,219]`、`音效 [749,173][814,219]`、`设置 [941,173][1006,219]` | ✅ 无「设」字截断 |
| P-02 | 播放页 5 图标行文字完整 | `qa_reg_P3_player.png` 目视：收藏 / 缓存 / 找歌词 / 定时 / 歌单 全部完整 | ✅ |
| P-03 | 音源页全屏 | `qa_reg_B1.png`；最后可点节点 y≈2263，迷你播放器 y≈2068–2263 | ✅ 非半屏 |
| P-04 | 音效页全屏 | `qa_reg_B2.png`；内容延展至 y≈2263 | ✅ |
| P-05 | 设置页全屏 | `qa_reg_B3.png`；滚动列表延展至底部迷你播放器上方，可继续滚动 | ✅ 非半屏 |
| P-06 | 顶栏按钮真实可点 | 逐个 tap：音源→音源页、音效→音效中心、设置→设置页、搜索→搜索页 | ✅ |
| P-07 | 左右滑五面板 | 搜索→音源→音效→设置→音效，每次顶栏高亮同步；证据 `qa_reg_G1.png` 等 | ✅ 无跳页 |
| P-08 | 上滑不误触发 | 在音效页内容区上滑（540,1400→540,700）只滚动内容，未打开播放页/歌词；`qa_reg_G5_vswipe.png` | ✅ |
| P-09 | 收起播放页返回原面板 | 播放页 ∨ 收起后回到「搜索」面板（原面板），`qa_reg_G0_collapsed.png` | ✅ |
| P-10 | 320dp 窄屏顶栏无溢出 | `qa_reg_E8_320.png`；`wm density 337` 后 dump：`音乐列表 [101,166][206,202]`、`设置 [949,166][1002,202]` | ✅ |
| P-11 | 320dp 窄屏设置页正常 | `qa_reg_E9_320.png`；dump 含「音效中心/音乐去重/主题外观/常规行为/扫描过滤/音乐列表/搜索下载文件夹/在线歌词/NAS 缓存/睡眠定时器/关于」 | ✅ |
| P-12 | 内嵌服务已生效 | `adb forward tcp:15000 tcp:5000` 后 `GET /api/sources` 返回 4 个音源（咪咕/网易云/酷我/QQ）；设备 `/proc/net/tcp` 有 127.0.0.1:5000 LISTEN | ✅ |
| P-13 | 在线搜索四音源出结果 | `qa_reg_S10_love.png`；搜索 Love 得 8 条，含 FLAC 标识、封面、时长、下载按钮；dump 有「Keyshia Cole · The Way It Is(International...) · 网易云音乐 · 无损 4:15」等 | ✅ |
| P-14 | 长文本 ellipsis | `qa_reg_S10_love.png` 中副标题「The Way It Is(International...」以省略号收尾，未硬切 | ✅ |
| P-15 | 在线封面加载 | `qa_reg_P3_player.png` 播放页显示 Keyshia Cole 专辑图 | ✅ |
| P-16 | 横屏主界面仍为双栏 | `qa_reg_F4_land.png`：左侧播放卡片 + 右侧「发现/本地音乐/网络音源/我的」Tabs | ✅ 结构未变 |

---

## 二、发现的问题

### V-01【严重】在线搜索结果点播失败，且界面无任何错误提示
- **用户场景**：用户搜到歌，点一下想听，结果一直停在 0:00，播放键还是三角形，没有任何提示。
- **复现步骤**：① 搜索页输入 `Love`；② 等 8 条结果出来；③ 点第一条「Love / Keyshia Cole」。
- **证据**：
  - `qa_reg_P2_play.png`：第一行高亮出现播放中等化条，底部迷你播放器变为「Love / Keyshia Cole · 在线音源」；
  - `qa_reg_P3_player.png`：播放页进度 `0:00 / 4:15`，主按钮为播放三角形，歌词区为空音符占位，**无任何错误文案**；
  - `dumpsys media_session`：`state=PlaybackState {state=ERROR(7), position=0, ..., error=Source error}`，metadata 为 `Love, 在线音源`；
  - logcat：`ExoPlayerImplInternal: Playback error ... Source error`，根因 `androidx.media3.exoplayer.source.UnrecognizedInputFormatException: None of the available extractors (...) could read the stream. {contentIsMalformed=false, dataType=1}`。
- **影响**：内嵌搜索最核心的「搜到→能听」链路断裂；用户不会得到任何解释，只会认为 App 坏了。这是本次「半成品」观感的直接来源。
- **建议**：① 排查 `/api/stream/<token>` 实际返回的 body（很可能是上游 HTML 错误页以 200 返回，或重定向到非音频）；② 在服务端校验上游 Content-Type 并以非 2xx 返回；③ 客户端在 `onPlayerError` 时把错误写到 `PlaybackUiState.error`，播放页显示可重试的错误条，而不是静默停在 0:00。

### V-02【中】横屏顶栏最右侧与系统导航栏重叠，右侧卡片被压住
- **用户场景**：横屏使用时，右上角「设置」和搜索图标贴着系统返回/主页键，右侧卡片右边被遮。
- **证据**：`qa_reg_F4_land.png`（画面最右侧灰色竖条为系统导航栏）；dump 中 `设置 bounds=[2203,71][2277,175]`、`搜索 content-desc bounds=[2321,115][2359,153]`，而系统导航键 bounds 从 `x=2268` 起（`[2268,1025][2394,1080]`），二者水平重叠约 9px；右列卡片背景延伸至导航栏下方。
- **影响**：横屏下「设置」可能只显示「设」半个字，搜索图标靠得太近易误触系统导航。
- **建议**：横屏根布局加 `navigationBarsPadding()` / `windowInsetsPadding(WindowInsets.navigationBars)`，并把顶部 Tabs 行右侧留出至少 16dp 安全边距。

### V-03【低/需复测】搜索框聚焦后面板偶发横向偏移，两个面板同时可见
- **用户场景**：从音源面板点搜索、输入关键词时，界面突然左移，搜索面板和音源面板同时露出半截。
- **证据**：`qa_reg_S1.png`、`qa_reg_S2.png`、`qa_reg_S3.png` 中搜索框左边缘被切、右侧出现「共 0 个网络源 / 飞牛登录」等音源面板内容；但 `qa_reg_S4.png`（切换面板回来后）与 `qa_reg_S5_repro.png`（再次聚焦）均正常。
- **影响**：偶发一次，未稳定复现；若真实存在会表现为「半屏/错位」。
- **建议**：检查 HorizontalPager 与软键盘 `adjustResize` 的联动，聚焦输入框时锁定当前页 index；本项标为**需复测**，不作为确定缺陷。

### V-04【低】歌词未加载且无引导
- **证据**：`qa_reg_P3_player.png` 歌词区为单个音乐符号占位；`qa_reg_P2_play.png` 中搜索结果无歌词标识。
- **说明**：因上游服务在后续验证中持续返回 0 结果，未能确认 `/api/lyric/<token>` 是否被调用及返回内容。
- **建议**：无歌词时按竖屏方案给一个可点「找歌词」入口（播放页 5 图标已有「找歌词」，可把空态做成同一动作的快捷入口）。

### V-05【环境异常，非本次改动结论】走查中途被另一进程替换安装包，导致冷启动崩溃
- **时间线**：20:00–20:15 走查的是 103MB 包；20:16 另一 agent 安装了 **82,317,946 字节**的同版本号包（versionName 仍 2.3.94）；此后冷启动稳定崩溃 `java.lang.IllegalStateException: CompositionLocal LocalLifecycleOwner not present`（`qa_reg_E6_restore.png` 为崩溃后状态）。
- **处理**：我重新安装了团队指定的 103MB 包（20:19），应用恢复正常并完成剩余走查。
- **建议**：请主理人确认哪个包是最终交付包；该崩溃需由对应 agent 单独验证，不计入本次 103MB 包的结论。

---

## 三、未验证项（如实标注）

| 项 | 原因 |
|---|---|
| 中文关键词「周杰伦」「晴天」搜索 | `adb shell input text` 不支持中文（抛 NullPointerException），设备无 ADBKeyboard；改用英文 `Love` 完成等价验证 |
| 拖动进度条 | V-01 播放失败，进度停在 0:00，无法验证 seek |
| `/api/lyric`、`/api/cover` 逐接口验证 | 上游后续持续返回 0 结果，无法取得 token 直连验证；封面已由截图确认加载 |
| 降级（Python 服务不可用） | 服务内嵌在 App 进程内，当前环境无法单独停用；**未验证** |
| 窄屏下播放页 5 图标行 | 320dp 下应用数据被清空、无歌曲，未能进入播放页；仅验证了顶栏与设置页 |

---

## 四、环境恢复确认

- `wm density` 已 reset（Physical density 420，无 Override）。
- `user_rotation=0`、`accelerometer_rotation=0`，当前为竖屏。
- `adb forward tcp:15000` 已随设备重启清除。
- 应用处于可启动状态（最后焦点为 `com.nasmusic.player/.ui.MainActivity`）。
- 证据截图均在 `C:/Users/Administrator/WorkBuddy/2026-11-10-20-36-34/MusicPlayerApp/` 下，命名 `qa_reg_*.png`。
