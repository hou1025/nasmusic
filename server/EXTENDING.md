# 扩展指南：自己加音乐源 / 装依赖库

本工程有两条完全不同的音源链路，先分清改哪条，能少改 90% 的代码。

| | A. 服务端音源（推荐） | B. APP 内置回落音源 |
|---|---|---|
| 实现 | Python `musicdl`（`server/app.py`） | Kotlin 直连公开接口 |
| APP 怎么拿到 | HTTP `/api/sources`、`/api/search` | 编译进 APK |
| 加一个源要改 | 服务端 2~3 处，APP 通常 0 处 | Kotlin 4~6 个文件，需重新出 APK |
| 凭据/风控 | 只留在服务器 | 不携带 |

**结论：想加音源，优先走 A。** APP 的 `MusicDlServiceApi.sources()` 是动态读 `/api/sources` 的，
服务端加了源，APP 不用重新编译就能看到；`SearchSourceLyricAddress.kt` 拼的
`/api/lyric/<token>`、`/api/stream/<token>` 之类地址与音源种类无关，不用改。

---

## 一、A 路线：在服务端加音乐源

主文件 `server/app.py`。它与 `app/app.py`、桌面 `MusicDL-WebPlayer/app.py` 当前**逐字节一致**
（sha256 `ca82e7b9…`）。改完若要三份保持一致，就三份同步；若只想动工程内模板，只改 `server/app.py` 即可，
**桌面服务目录不要动**（除非明确要求），且服务需重启才生效。

### 必改的 2 处

1. `SUPPORTED_SOURCES`（第 40–45 行）——加一条，key **必须是 musicdl 的 client 类名**：
   ```python
   SUPPORTED_SOURCES = {
       'MiguMusicClient':    {'label': '咪咕音乐', 'short': 'Migu',    'default': True},
       'NeteaseMusicClient': {'label': '网易云音乐', 'short': 'Netease', 'default': False},
       'KuwoMusicClient':    {'label': '酷我音乐', 'short': 'Kuwo',    'default': False},
       'QQMusicClient':      {'label': 'QQ音乐',   'short': 'QQ',      'default': False},
       # 'XxxMusicClient':  {'label': '某某音乐', 'short': 'Xxx', 'default': True},
   }
   ```
   `label` 会显示在 APP 的音源胶囊上，`short` 用作服务端下载子目录名，`default` 只影响
   网页端不带 `sources` 参数时的默认勾选。
2. `SOURCE_ORDER`（第 46 行）——把同一个 key 加进去。它决定 `/api/sources` 的返回顺序
   和 `search_stream()` 并发启动顺序。

可用的 client 名以本机 `musicdl` 版本为准，查看方式：
```bash
venv\Scripts\python -c "from musicdl import musicdl; print(list(musicdl.MusicClient(music_sources=['MiguMusicClient']).music_clients))"
```

### 通常不用改，但要确认的 6 处

| 位置 | 为什么一般不用改 | 什么情况要改 |
|---|---|---|
| `ClientManager._build()` 64–68 行 | cfg 与 `music_sources` 都由 `SUPPORTED_SOURCES` 自动生成 | 新源要特殊 `search_size_per_source`、额外 cookie/header 时才单独给该 key 加 cfg |
| `search_stream()` 198 行 `valid = [s for s in SOURCE_ORDER if s in sources]` | 自动纳入新源 | 不需要 |
| `/api/sources` 353–359 行 | 从 `SOURCE_ORDER` 动态生成 | 不需要 |
| `/api/search` 362–370 行 | 只按 `SUPPORTED_SOURCES` 校验传入的 key | 不需要 |
| `_track_payload()` 121–139 行 | `source`/`source_label` 查表得到 | 新源 `song_info.source` 字符串与 client 类名不一致时，补一条映射 |
| `_safe_search()` 220–239 行 | 已用 `inspect.signature` 兼容 `progress_id` 有无 | 新源 `_search` 需要别的额外参数时 |

另外两处按需：`RESULT_EXT_TO_MIME`（50–53 行）在新源返回新格式时补 MIME；
下载分目录（287 行 `SUPPORTED_SOURCES.get(source, {}).get('short', source)`）自动生效，不用改。

### ⚠️ 唯一的坑：APP 端老的选择缓存

`MusicDlServiceApi.selectedSourceIds()`（282–298 行）默认把 `/api/sources` 全部音源加载进来，
但这个"全选"由一次性迁移标记 `KEY_SERVICE_SOURCES_ALL = "musicdl_service_sources_all_v384"`
（369 行）控制。已经跑过 v2.3.84+ 的 APP 保存过一份固定列表，**服务端新增的源不会自动被勾上**。
三选一：

- 在 APP 设置里手动打开新音源（最简单，不用改代码）；
- 把 369 行常量改成新名字（如 `..._v390`），做一次新的全选迁移，需重新出 APK；
- 清除 APP 数据后首次启动。

---

## 二、安装库 / 依赖

文件：`server/requirements.txt`（当前三行）：
```text
flask>=3.0
musicdl>=2.12
requests>=2.31
```

装到运行服务的那个 venv：
```bash
python -m venv venv
venv\Scripts\pip install -r server\requirements.txt   # Windows
# 或： source venv/bin/activate && pip install -r server/requirements.txt
venv\Scripts\python server\app.py                       # 重启服务
```

要加库就在这个文件加一行，再重新 `pip install -r`。几点说明：

- **"加音源"最常见的真实动作其实是升级 `musicdl`**：新平台 client 往往在新版本才提供。
  桌面实测版本是 `musicdl 2.14.2`，`requirements.txt` 写的是宽泛下限 `>=2.12`；
  升级前先确认 `_safe_search()` 的签名兼容分支仍然有效（它是为 2.14 去掉 `progress_id` 写的）。
- `flask`（HTTP/SSE 服务）、`requests`（代理上游音频/封面/歌词）是服务自身依赖，别删。
- 新源若需要额外 Python 包（加密/签名库等），同样加到 `requirements.txt`。
- **这些库和 `musicdl` 自带的凭据只装在服务器上，不进 APK**；APP 只引用 HTTP 地址。

---

## 三、B 路线：加 APP 内置回落音源（可选，需重新出 APK）

只有当服务未连接、仍想让 APP 自己搜到某个平台时才需要。按依赖顺序改：

1. `core/OnlineMusicModels.kt`：`WebSourceKey` 枚举（10–26 行）加常量；
   `WEB_MUSIC_SOURCES`（35–42 行）加 `WebSourceInfo`；**`ACTIVE_WEB_SOURCE_KEYS`（48 行）是白名单，
   必须同步**，否则新 key 在并发搜索阶段被丢弃。
2. `data/OnlineMusicSearchApi.kt`：`searchSource()` 的 `when`（140–154 行）加分支；
   照 `searchKuwo()` / `searchQQ()` 写一个 `searchXxx(query, limit)` 返回 `List<OnlineTrack>`；
   跨境源把 key 加进 `OVERSEAS_SOURCES`（840 行）拿到 12s 超时档。
3. `core/PlayableTrackFilter.kt`：新源的解析参数若不属于现有
   `songId/songType/hash/sqHash/hqHash/albumMid/files` 集合，要在 `hasResolutionParams()` 里补，
   否则 `hasPlayableRoute()` 会把结果当"无用链接"全过滤掉（v2.3.89 修过的就是这个坑）。
4. `data/OnlineMusicResolver.kt` / `data/OnlineMusicDownloader.kt`：按新源参数补直链解析与下载分支，
   否则"能搜不能播"。
5. `ui/SearchScreen.kt`（约 208 行）遍历 `WEB_MUSIC_SOURCES` 生成胶囊，通常自动出现，不用改。

歌词/封面/地址相关文件（`SearchSourceLyricAddress.kt`、`LyricsFetcher.kt`、`Preferences.kt`、
`ServiceLyricRegistry.kt`）与音源种类无关，两条路线都不用动。

---

## 四、改完怎么验证

```bash
python -m py_compile server/app.py                 # 1. 语法
curl http://127.0.0.1:5000/api/sources             # 2. 新源出现在列表里
curl "http://127.0.0.1:5000/api/search?q=等&sources=XxxMusicClient"   # 3. 有 source_start + result
bash .verify/run-verify3.sh                        # 4. 扩展点清单自检（含三份 app.py 一致性）
```

APP 端再确认：设置里能看到新音源胶囊并已勾选 → 搜一首 → 播放 → 下载 → 下载歌词，
链路走的是 `/api/stream|cover|lyric|download/<token>`，与具体音源无关。
