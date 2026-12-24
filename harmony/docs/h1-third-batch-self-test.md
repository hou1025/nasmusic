# H1 第三批（UI 与网络客户端）自测报告 · 静态层

> 角色：何一多（H1）· 日期：2026-12-21 · 任务单：第三批 A/B/C/D + 追加必修缺陷
> 契约版本：安卓最终版 + 三事实源 + CC-01 + CC-02（05-变更单CC-02.md）
> 验收基准：`docs/test-matrix.md` 第五章「冒烟集（P0 最小可跑集 · 16 条）」
> 纪律：本机**无 DevEco SDK / 真机 / 真实 NAS**，全部为**静态源码自查**（入口→Store intent→内核/服务→UI 展示闭环），
> 未编译、未执行 Hypium、未跑真机，**不声称已编译或真机验证**。

## 一、环境与范围

| 项 | 说明 |
|---|---|
| 环境 | Windows / 无 DevEco Studio、无 HarmonyOS SDK、无真机、无 NAS |
| 检查手段 | 源码静态走查 + 脚本核对（import 符号、相对路径、显式类型、any/unknown、接线点调用数） |
| 工程规模 | `entry/src/main/ets/**/*.ets` 共 69 个文件；第三批新增/改造见第三节 |
| 版本口径 | 不写死版本号，以 `docs/00-versions.md` 为准 |

静态脚本核对结果：相对 import 路径缺失 0（并修正 Phase 0 遗留的 2 处 `services/online/sources/*` 路径）；
具名 import 符号不存在 0；`: any` / `: unknown` / `as any` / `as unknown` 命中 0；
第三批新增文件全部带「待 DevEco 编译验证」标记。

## 二、Q1 冒烟集 16 条逐条自测结论

| # | 用例ID | 步骤（静态走查路径） | 期望 | 实际（静态结论） | 是否通过 |
|---|---|---|---|---|---|
| 1 | TC-SRC-02 | `Index.boot:79-99` → `hasReadMediaPermission:283` → `requestMediaPermission:135` → `musicLibrary.scanLocalSongs` → `nasScanner.scanLocal` → `libraryStore.intentLoad` → `SongList` | 授权后扫描出本机歌曲、空态与引导正确 | 授权/拒绝/返回重检三段齐备，本地扫描落 RDB 后由 `libraryStore.songs` 驱动 V2 列表 | 静态通过（真机待 RT-02） |
| 2 | TC-SRC-04 | `NasSourcesPage` 扫描 → `nasScanner.scanSmb:230` → `Smb2Browser.connect/list:...` → `applyScanResults:275` → RDB | SMB 共享递归列出音频并入库 | 纯 ArkTS SMB2 帧编解码 + 目录枚举路径闭合；NTLMv2/方言细节列真机待验 | 静态通过（真机待 RT-03） |
| 3 | TC-SRC-13 | `SourceSettings.save:143` / 编辑回填 `loadEdit:39` → `musicLibrary.saveSource` → `NasSourcesPage.reload` | 增删改音源可持久化并回显 | id 复用编辑、删除走 `deleteSource`，列表从 preferences 重读 | 静态通过 |
| 4 | TC-SRC-14 | `SourceSettings.buildSource:99` → `musicLibrary.encryptPassword`（HUKS）→ `saveSource` → `passwordOf` 解密 | 密文持久化、重启可解密 | 只存 `passwordEncrypted` 密文，不落明文；`StreamUriResolver.passwordOf` 解密使用 | 静态通过（真机待验） |
| 5 | TC-PLAY-01 | `Index/PlayerPage` intent → `PlaybackStore` → `PlaybackController` → `PlaybackCore.play` → `startBackgroundTask` + `avSessionBridge.activate` | 锁屏/息屏音频不中断 | 后台 AUDIO 持续任务 + AVSession 会话均在启动链；退出由 `PlaybackLifecycle` 统一释放 | 静态通过（真机待 RT-05） |
| 6 | TC-PLAY-05 | `Index.playSongs:171` → `playbackStore.intentSetQueue` → `IntentHandler.setQueue` → `playSongs(...,positionMs)` → `playbackCore.play` + `seek` | 指定索引/进度精确起播 | `PendingIntent.secondValue` 传递 positionMs，未就绪先缓冲、`markReady` 按序 flush | 静态通过 |
| 7 | TC-PLAY-10 | `EntryAbility.bootstrap:77` → `restorePlayback` → `PlaybackStateStore.restore` → `rdbDatabase.songsByIds`；退出 `onBackground:99` / `onDestroy:112` → `PlaybackLifecycle` | 曲目/进度/模式恢复；退出前真正落盘 | `flushOnBackground` 第一道闸门 + `beginShutdown` 先 `await flushPendingSave()` 再 `await playbackCore.release()`；模块级单例强持有 Promise + 持续任务保活 | 静态通过（真机待 RT-07） |
| 8 | TC-PLAY-12 | `AvSessionBridge.activate:46` → 命令回调 → `AppAvCommandTarget` → Store intent；`AppPlaybackObserver` 同步元数据/状态 | 锁屏/通知可见元数据与控制 | `setCommandTarget` + `updateMetadata`/`updatePlaybackState` 外部调用点已闭合，非轮询 | 静态通过（真机待 RT-05） |
| 9 | TC-PLAY-19-A/B | `PlayerPage` 睡眠定时 → `sleepTimer.start` → `tick:37` 到期 → `playbackStore.intentPause` | 播放中暂停+提示；已暂停仅提示、绝不开始播放 | 到期只发目标状态=paused 的幂等显式暂停，且**不进 pending 缓冲**；`else` 分支仅提示无播放意图 | 静态通过（真机边界 10 轮待 RT-08） |
| 10 | TC-LYRIC-01 | `AppPlaybackObserver.onSongChanged` → `lyricsRepository.onSongChanged` → `load` → `LrcParser.parse` → `playerUiStore`；`onPlaybackStateChanged` 驱动 `intentUpdatePosition` | [offset:] + 双时间戳 + 用户 offset 叠加 | 文件 offset 在 `Lyrics`，用户 offset 在 `PlayerUiStore.intentUpdatePosition` 叠加，不重复叠加 | 静态通过 |
| 11 | TC-FAV-03 | `SongList.onToggleFavorite` → `libraryStore.intentToggleFavorite` → `rdbDatabase.toggleFavorite`；重扫 `NasScanner.applyScanResults:282-298` 合并旧收藏 | 收藏持久化且重扫不清零 | 差集替换 + `favorites` 映射合并，旧 `isFavorite` 保真（BUG-105 修复） | 静态通过 |
| 12 | TC-UI-05 | `SearchOverlay` → `searchStore.onInput`（250ms 防抖）→ `execute` 三源聚合 → 在线胶囊 `setActiveSource` | 本地/曲库/在线三类结果 + 音源可切换 | 三源分段渲染、30s 复用、单源失败不影响其它源；胶囊只过滤不重发请求 | 静态通过（真机待 RT-14） |
| 13 | TC-CAR-05 | `AvSessionBridge.setSessionActivity` → `EntryAbility` → `Routes.INDEX`；`Routes.PLAYER` 由播放条打开 | 通知冷启动路由对齐 | wantAgent 指向 EntryAbility，路由表集中 `common/Routes.ets`，main_pages 11 页齐备 | 静态通过（真机待 RT-12） |
| 14 | TC-SEC-04-A/B | `Index.hasReadMediaPermission` / `requestMediaPermission` / `onPageShow` / 权限引导区 | 拒绝不反复弹框、开启后自动扫描 | `permissionAsked` 单次弹框守卫 + 引导文案 + 返回重检，不绕过系统弹窗 | 静态通过（真机待 RT-02） |
| 15 | DC-03 | `avSessionBridge` audio 会话 + `AppPlaybackObserver` 元数据/状态同步 + 命令目标 | AVSession 通知锁屏等效 MediaSession | `displayArtist` 含来源标识，`setAVPlaybackState` 跟随位置流；样式差异按 CC-01-Q13 能力等效 | 静态通过（真机待 RT-05） |
| 16 | XC-01 | `ErrorMapper` 单一事实源 → `PlaybackCore.onPlayerError` / `LocalStreamProxy.writeProxyError` / UI | 中文文案逐字一致、静默类不弹 UI | 502 拒绝、200 拒绝、播放错误均走 `messageFor`；E-PLAY-005/006 静默类文案空且 `isSilent` | 静态通过（真机抽检待 RT-13） |

> **口径订正（Q1 07:41 复核 / G2 完整复核）**：上表 16/16 仅为**源码链路存在性走查闭环**，
> 不是矩阵 8.3/8.4 的「用例通过」。执行方式含「真机/真机+NAS/编译」的 11 项仍按 RT-01~15 全部未执行；
> Q1 独立判定为「冒烟静态通过 5 / 需真机 11 / 不通过 0」。**交付与回传中不得表述为"冒烟全过"**。

## 三、追加必修缺陷修复结论（单列）

| 编号 | 修复结论 | 文件:行号 |
|---|---|---|
| BUG-20261221-101 | EntryAbility 接入 `flushOnBackground`（退后台前置落盘）与 `beginShutdown`（退出链），移除旧 `playbackService.release()` 同步 fire-and-forget；方案为「模块级单例强持有 Promise + AUDIO 持续任务保活 + 双闸门」，落盘 Promise 不随 Ability 销毁被取消；`shutdown` 内顺序 `await flushPendingSave()` → `await playbackCore.release()` | `entryability/EntryAbility.ets:99,112`；`playback/PlaybackLifecycle.ets:34,45,66-92` |
| BUG-20261221-102 | Subsonic 构造走 `normalizeBaseUrl`：显式 http 保留、缺省补 https、非法 host/协议 E-NET-006 中文错误；SourceSettings 保存与测试连接同口径 | `services/OnlineMusicApi.ets:62-74`；`core/UrlNormalizer.ets:33-45`；`pages/SourceSettings.ets:89-97` |
| BUG-20261221-103 | 按安卓 `requirePartialContent` 对齐：上游 200 全量拒绝、只接受 206 且 Content-Range 非空并校验起始；拒绝回 502 + ErrorMapper 中文文案，不再谎报 206/写空头 | `services/net/LocalStreamProxy.ets:123-140,219-236,256-272` |
| BUG-20261221-104 | 自测示例补 AC-DUP-01 同名同大小同码率 → SAME_AUDIO 组与 keeper 口径 | `core/DedupeEngine.ets:575-578` |
| BUG-20261221-105 | 整源替不再「先删后插」：`songIdsBySourceId` 取旧快照，`songsByIds` 取旧 `isFavorite` 映射合并后 `putSongs` upsert，收藏不清零 | `repository/NasScanner.ets:282-298`；`services/store/RdbDatabase.ets:273-287` |
| BUG-20261221-106 | 只按差集 `oldIds − newIds` 清歌单引用（`purgePlaylistSongsByIds`），不再在 put 之后反查当前 songs 表误删仍在库引用 | `repository/NasScanner.ets:299-303`；`services/store/RdbDatabase.ets:307-316,451-454` |
| BUG-20261221-107 | 断连分支调整为「先取 id 快照 → 按快照清引用 → 再删 songs」，清引用不再恒为空操作 | `repository/NasScanner.ets:359-365` |
| BUG-20261221-108 | `isAllowedScheme` 协议白名单（http/https），`normalizeBaseUrl` 对 `ftp://x` 直接抛错；API 层统一映射 E-NET-006 中文文案；`isValidHost` 也拒绝非法协议 | `core/UrlNormalizer.ets:16-31,38-41,64-76`；`services/OnlineMusicApi.ets:64-71` |
| BUG-20261221-109 | 睡眠定时改发幂等显式暂停 `intentPause`，**绕过 pending 命令缓冲**并在 handler 内二次守 `isPlaying`；Controller `pause()` 幂等，绝不反向起播 | `services/SleepTimer.ets:41-50`；`state/PlaybackStore.ets:57,183-192`；`playback/PlaybackController.ets:323-328` |

## 四、静态自查风险与待 DevEco / 真机验证项

1. ArkUI V2 装饰器（`@ComponentV2/@Local/@Param/@Event/@Monitor`）与 V1 组件混用已全部统一为 V2；`@Monitor('songs')` 与 `@Entry` 组合需 DevEco 编译确认。
2. `@ohos.net.http` 的 `RequestMethod` 枚举无 PROPFIND，WebDAV 采用 `POST + X-HTTP-Method-Override: PROPFIND`（差异表 Q-03「WebDAV method 待 DevEco 验证」）；若目标服务端不支持 override，需按实际 SDK 补 rcp 自定义方法。
3. SMB2 纯 ArkTS 最小子集：guest/anonymous 会话可用，NTLMv2 challenge-response / 签名协商与 QUERY_DIRECTORY FileId 拼装需真机抓包验证；凭据共享当前显式抛中文提示，不静默当空库。
4. `socket.TCPSocket` 的 `message`/`getLocalAddress` 回调与返回结构按 API 12 标准写法，跨平台 SDK 小版本差异需真机验证。
5. `fileIo`/`preferences`/`relationalStore`/`avSession`/`backgroundTaskManager`/`wantAgent`/`HUKS` 具体 API 签名与权限语义需 DevEco 编译确认；`module.json5` 的 `icon`/`startWindowIcon` 引用已配自绘 `resources/base/media/icon.png`。
6. AVPlayer 音频焦点策略、耳机拔出设备变更回调、DSP 档位还原度（Q-01）、媒体库登记（DL-07）、封面像素取色、通知冷启动参数传递等列真机验证。
7. `router.getParams()` 与 `requestPermissionsFromUser().then` 使用上下文类型推断（非 any/unknown）；建议 Hypium 用例补齐可执行断言替代纯函数自测注释。

## 五、签名打包说明（要点，待用户 DevEco 环境执行）

1. DevEco Studio 打开 `harmony/`，`hvigorw assembleHap`（或 Build → Build Hap）产出未签名 HAP；
2. AppGallery Connect 创建应用（bundleName 采用 CC-01 定稿 `com.nasmusic.harmony`）、生成证书与 p7b Profile，将证书/Profile/keystore 配到 `build-profile.json5` 的 signingConfigs；
3. 重新打签名 HAP；`module.json5` 已声明 INTERNET / READ_MEDIA(user_grant) / KEEP_BACKGROUND_RUNNING 最小权限；
4. 上架材料清单：签名 HAP、应用图标与截图、隐私政策与权限说明、软件著作权、版本说明与分级信息；
5. 本批不代替用户提交审核、不注册账号、不承诺过审时间。
