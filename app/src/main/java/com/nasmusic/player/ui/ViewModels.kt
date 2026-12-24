package com.nasmusic.player.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nasmusic.player.core.AppContainer
import com.nasmusic.player.core.ACTIVE_WEB_SOURCE_KEYS
import com.nasmusic.player.core.DEFAULT_WEB_SOURCE_KEYS
import com.nasmusic.player.core.DownloadFolder
import com.nasmusic.player.core.ViperModules
import com.nasmusic.player.core.toEqString
import com.nasmusic.player.core.NasSource
import com.nasmusic.player.core.AudioTarget
import com.nasmusic.player.core.OnlineSearchBundle
import com.nasmusic.player.core.OnlineTrack
import com.nasmusic.player.core.ScanProgress
import com.nasmusic.player.core.SettingsState
import com.nasmusic.player.core.Song
import com.nasmusic.player.core.SourceType
import com.nasmusic.player.core.WebSourceKey
import com.nasmusic.player.core.arrangeOnlineResults
import com.nasmusic.player.core.friendlyError
import com.nasmusic.player.core.mimeForExt
import com.nasmusic.player.core.nasUri
import com.nasmusic.player.core.parseNasUri
import com.nasmusic.player.data.AudioTags
import com.nasmusic.player.data.ContentRandomReader
import com.nasmusic.player.data.FnosApi
import com.nasmusic.player.data.FnosSession
import com.nasmusic.player.data.LyricCandidate
import com.nasmusic.player.data.Lyrics
import com.nasmusic.player.data.LyricsSource
import com.nasmusic.player.data.NasRandomAccessReader
import com.nasmusic.player.data.OnlineTargetCache
import com.nasmusic.player.data.ServiceSource
import com.nasmusic.player.data.TagReader
import com.nasmusic.player.playback.PlaybackUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * 统一的「可播放歌曲」过滤口径：本地歌曲永远可见；网络歌曲只有在对应音源
 * 探测为连通时才显示。收藏 / 搜索 / 随机漫游等派生列表都必须套用同一函数，
 * 否则断连音源里的歌曲点开必然播放失败（歌曲 Tab 已按此口径过滤）。
 */
fun List<Song>.filterConnected(connectionStatus: Map<String, Boolean>): List<Song> =
    filter { !it.isNas || connectionStatus[it.sourceId] == true }

/** 设置页「本机音源服务」的连接状态；state: idle / checking / connected / failed。 */
data class MusicDlServiceStatus(
    val state: String = "idle",
    val url: String = "",
    val detail: String = "",
    val sourceCount: Int = 0
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val context: Context = app.applicationContext
    private val container = AppContainer.get(app)

    val player = container.playbackController
    val settingsState: StateFlow<SettingsState> = container.settings.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsState())

    val songs: StateFlow<List<Song>> = container.musicRepository.allSongs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val favorites: StateFlow<List<Song>> = container.musicRepository.favorites
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val folders: StateFlow<List<String>> = container.musicRepository.folders
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val playlists = container.playlistRepository.playlists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val nasSources = container.nasRepository.sources
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * 各网络音源的连接状态：sourceId -> 是否连通。
     * 进入音乐列表/网络音源页面时探测。断连会静默删除该音源的曲库歌曲（不提示）；
     * 再次连上则自动重新扫描恢复，整个清空/恢复过程对用户无提示打扰。
     */
    private val _nasConnectionStatus = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val nasConnectionStatus: StateFlow<Map<String, Boolean>> = _nasConnectionStatus.asStateFlow()
    private var connectionCheckJob: Job? = null
    // 上一次探测到的连接状态，用于检测「连通→断开」「断开→连通」的翻转；
    // 只有状态真正变化时才删除/重扫，避免每次进入列表都触发全量扫描。
    private var previousNasConnection: Map<String, Boolean> = emptyMap()

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()
    val searchResults: StateFlow<List<Song>> = combine(
        _query.flatMapLatest { q ->
            if (q.isBlank()) flowOf(emptyList()) else container.musicRepository.search(q)
        },
        _nasConnectionStatus
    ) { results, status -> results.filterConnected(status) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // ---------- 在线音源聚合搜索（与本机音源服务的四个平台对齐） ----------
    private val webSearchPrefs = context.getSharedPreferences("nasmusic_web_search", Context.MODE_PRIVATE)
    private val _webSourceKeys = MutableStateFlow(readWebSourceKeys())
    /** 当前启用的在线音源 key：咪咕（服务）/ 网易云 / 酷我 / QQ。 */
    val webSourceKeys: StateFlow<List<String>> = _webSourceKeys.asStateFlow()

    private fun readWebSourceKeys(): List<String> {
        // v2.3.55 一次性迁移：旧配置可能漏选网易云等中文主力音源，导致中文歌搜不到。
        if (!webSearchPrefs.getBoolean("sources_reset_v355", false)) {
            webSearchPrefs.edit()
                .putString("sources", DEFAULT_WEB_SOURCE_KEYS.joinToString(","))
                .putBoolean("sources_reset_v355", true)
                .apply()
            return DEFAULT_WEB_SOURCE_KEYS
        }
        val raw = webSearchPrefs.getString("sources", "") ?: ""
        var keys = if (raw.isBlank()) DEFAULT_WEB_SOURCE_KEYS
        else raw.split(',').map { it.trim() }.filter { it.isNotBlank() }
        if (keys.isEmpty()) keys = DEFAULT_WEB_SOURCE_KEYS
        // v2.3.73 一次性迁移：把「本机音源服务」补进已保存的音源列表。
        if (!webSearchPrefs.getBoolean("sources_add_musicdl_v373", false)) {
            keys = (keys + WebSourceKey.MUSICDL.key).distinct()
            webSearchPrefs.edit().putBoolean("sources_add_musicdl_v373", true).apply()
        }
        // 每次读取都做白名单过滤：老版本保存的 5sing / 酷狗 / 海外三源不会再被并发搜索。
        val finalKeys = keys.filter { it in ACTIVE_WEB_SOURCE_KEYS }.distinct()
            .ifEmpty { DEFAULT_WEB_SOURCE_KEYS }
        if (finalKeys.joinToString(",") != raw) {
            webSearchPrefs.edit().putString("sources", finalKeys.joinToString(",")).apply()
        }
        return finalKeys
    }

    fun toggleWebSource(key: String) {
        if (key !in ACTIVE_WEB_SOURCE_KEYS) return
        val next = if (_webSourceKeys.value.contains(key)) {
            _webSourceKeys.value.filterNot { it == key }
        } else {
            _webSourceKeys.value + key
        }
        // 与参考项目 Web 端 chips 一致：至少保留一个音源，全关会永远搜不到结果。
        if (next.isEmpty()) return
        _webSourceKeys.value = next
        webSearchPrefs.edit().putString("sources", next.joinToString(",")).apply()
    }

    /** 在线搜索进行中标记：由 Flow 显式维护，不再靠 keyword 比对推断。 */
    private val _webSearching = MutableStateFlow(false)
    val webSearching: StateFlow<Boolean> = _webSearching.asStateFlow()

    /**
     * 在线结果直链注册表（对应 MusicDL-WebPlayer 的 TrackRegistry）：
     * 搜索结束后预热首屏结果的公开直链，点击播放/下载时命中缓存即可，省掉一次解析往返。
     */
    private val targetCache = OnlineTargetCache(container.webMusicResolver)

    /** 直接引用的本机音源服务地址：默认就是该服务自带的 http://127.0.0.1:5000，原样引用。 */
    private val _musicDlBaseUrl = MutableStateFlow(container.musicDlServiceApi.baseUrl)
    val musicDlBaseUrl: StateFlow<String> = _musicDlBaseUrl.asStateFlow()

    /** 服务地址变更后触发一次重搜（音源 key 未变，需要显式信号）。 */
    private val _webSearchNonce = MutableStateFlow(0)

    /**
     * 重复搜索去重缓存：同一「关键词 + 音源组合」在 30s 内直接复用上次完整结果，
     * 不再往服务端打新的 SSE 连接。服务端每源 watchdog 35s，重复搜索若不复用会让
     * 多次四路并发叠在一起，这就是「第一次快、再搜一次明显变慢」的根因。
     * 缓存只保存已完整结束（done）的结果，且带 token 的曲目在过期后自动失效重新解析。
     */
    private data class WebSearchCacheEntry(val bundle: OnlineSearchBundle, val at: Long)
    private val webSearchCache = java.util.concurrent.ConcurrentHashMap<String, WebSearchCacheEntry>()
    private fun webSearchCacheKey(query: String, sources: List<String>) =
        "${container.musicDlServiceApi.baseUrl}|${query}|${sources.sorted().joinToString(",")}"

    /** 服务端 /api/sources 原样返回的音源平台，对应 Web 端音源 chips。 */
    private val _musicDlSources = MutableStateFlow<List<ServiceSource>>(emptyList())
    val musicDlSources: StateFlow<List<ServiceSource>> = _musicDlSources.asStateFlow()
    private val _musicDlSelected = MutableStateFlow<List<String>>(emptyList())
    val musicDlSelected: StateFlow<List<String>> = _musicDlSelected.asStateFlow()

    /** 服务连接状态：进设置页就能看到「已连接 / 连不上及原因」，不再填了地址没反应。 */
    private val _musicDlStatus = MutableStateFlow(MusicDlServiceStatus())
    val musicDlStatus: StateFlow<MusicDlServiceStatus> = _musicDlStatus.asStateFlow()

    fun loadMusicDlSources(probe: Boolean = true) {
        viewModelScope.launch {
            if (probe) {
                _musicDlStatus.value = MusicDlServiceStatus(
                    state = "checking",
                    url = container.musicDlServiceApi.baseUrl,
                    detail = "正在检测服务…"
                )
            }
            val result = withContext(Dispatchers.IO) {
                // 模拟器/真机里 127.0.0.1 指向设备自己，先探测可用的主机别名再搜，
                // 否则「音源服务」会一直 0 结果，只剩自研音源的翻唱/虚标无损噪声。
                if (probe) container.musicDlServiceApi.probe()
                container.musicDlServiceApi.check(container.musicDlServiceApi.baseUrl)
            }
            applyServiceCheck(result, triggerSearch = result.ok)
        }
    }

    /** 把一次连接测试的结果同步到地址、音源列表、选中项与状态展示。 */
    private suspend fun applyServiceCheck(
        result: com.nasmusic.player.data.ServiceCheck,
        triggerSearch: Boolean,
        prefix: String = ""
    ) {
        if (result.ok) container.musicDlServiceApi.acceptSources(result.sources)
        _musicDlSources.value = result.sources
        _musicDlSelected.value = withContext(Dispatchers.IO) {
            container.musicDlServiceApi.selectedSourceIds()
        }
        _musicDlBaseUrl.value = container.musicDlServiceApi.baseUrl
        _musicDlStatus.value = if (result.ok) {
            MusicDlServiceStatus(
                state = "connected",
                url = result.url,
                detail = prefix + result.reason,
                sourceCount = result.sources.size
            )
        } else {
            MusicDlServiceStatus(
                state = "failed",
                url = result.url,
                detail = prefix + result.reason
            )
        }
        if (triggerSearch) _webSearchNonce.value += 1
    }

    fun toggleMusicDlSource(id: String) {
        val next = if (id in _musicDlSelected.value) {
            _musicDlSelected.value - id
        } else {
            _musicDlSelected.value + id
        }
        // 与 Web 端 chips 一致：至少一个音源保持开启，全关会永远搜不到结果。
        if (next.isEmpty()) return
        container.musicDlServiceApi.setSelectedSourceIds(next)
        _musicDlSelected.value = container.musicDlServiceApi.selectedSourceIds()
        _webSearchNonce.value += 1
    }

    /**
     * 保存地址并立即测试：地址会自动补 http://，测试结果（含失败原因）显示在卡片上，
     * 成功则刷新服务音源与搜索结果，失败也保留地址以便用户对照修正。
     */
    fun setMusicDlBaseUrl(value: String) {
        val normalized = container.musicDlServiceApi.normalizeUrl(value)
        if (normalized.isBlank()) {
            emit("请先填写服务地址")
            return
        }
        viewModelScope.launch {
            _musicDlStatus.value = MusicDlServiceStatus(
                state = "checking", url = normalized, detail = "正在连接 $normalized …"
            )
            val result = withContext(Dispatchers.IO) {
                container.musicDlServiceApi.check(normalized)
            }
            container.musicDlServiceApi.setBaseUrl(result.url)
            applyServiceCheck(result, triggerSearch = true, prefix = "地址已保存 · ")
            emit(if (result.ok) "音源服务连接成功，可用 ${result.sources.size} 个音源" else result.reason)
        }
    }

    /** 放弃手动地址，让 APP 自动探测可用的主机别名（模拟器 10.0.2.2 等）。 */
    fun autoDetectMusicDlService() {
        viewModelScope.launch {
            _musicDlStatus.value = MusicDlServiceStatus(
                state = "checking", detail = "正在自动查找电脑上的音乐服务…"
            )
            val result = withContext(Dispatchers.IO) {
                container.musicDlServiceApi.clearBaseUrl()
                container.musicDlServiceApi.probe()
                container.musicDlServiceApi.check(container.musicDlServiceApi.baseUrl)
            }
            applyServiceCheck(result, triggerSearch = result.ok, prefix = "自动探测 · ")
            emit(
                if (result.ok) "已找到音源服务：${result.url}"
                else "未找到服务：${result.reason}"
            )
        }
    }

    /** 恢复默认：清除手动地址并重新自动探测。 */
    fun resetMusicDlBaseUrl() {
        viewModelScope.launch {
            container.musicDlServiceApi.clearBaseUrl()
            loadMusicDlSources(probe = true)
            emit("已恢复自动探测")
        }
    }

    /**
     * 输入停顿后才发起网络搜索，避免每敲一个字就打八路请求。
     *
     * 关键：任何一次搜索异常都必须被 catch 住，否则整条 Flow 会终止，
     * 之后无论换成哪首歌都不会再触发搜索（表现为永久「搜索中…」/0 首）。
     */
    val webSearchResults: StateFlow<OnlineSearchBundle> = combine(
        _query.debounce(250),
        _webSourceKeys,
        _webSearchNonce
    ) { query, sources, _ -> query.trim() to sources }
        .flatMapLatest { (query, sources) ->
            callbackFlow {
                if (query.isBlank() || sources.isEmpty()) {
                    _webSearching.value = false
                    targetCache.cancelWarm()
                    trySend(OnlineSearchBundle(query, emptyList()))
                    awaitClose { }
                    return@callbackFlow
                }
                _webSearching.value = true
                // 累积器：任一音源完成就立即把当前已到位的结果发出去，快源先上屏
                val collected = LinkedHashMap<String, com.nasmusic.player.core.OnlineSourceOutcome>()
                val cacheKey = webSearchCacheKey(query, sources)
                val cached = webSearchCache[cacheKey]?.takeIf {
                    System.currentTimeMillis() - it.at < 30_000L
                }
                if (cached != null) {
                    // 完全相同的关键词+音源在短时间内重复搜：直接重放上次完整结果，
                    // 零网络往返，速度与第一字搜索一致（甚至更快）。
                    _webSearching.value = false
                    trySend(cached.bundle)
                    awaitClose { }
                    return@callbackFlow
                }
                trySend(OnlineSearchBundle(query, emptyList()))
                try {
                    val bundle = container.webMusicApi.searchAll(query, sources, limit = 20) { outcome ->
                        synchronized(collected) {
                            collected[outcome.source.key] = outcome
                            trySend(
                                OnlineSearchBundle(query, collected.values.toList())
                            )
                        }
                    }
                    // 参考 Web 版 TrackRegistry：搜索一结束就按「与 UI 完全相同的首屏顺序」
                    // 预热公开直链，点击前几首时不再需要等待解析。新关键词会取消上一批预热。
                    // 服务音源已由服务端解析好直链、播放走 Range 代理，无需预热；
                    // 把预热并发全留给仍需 resolve() 的自研音源首屏条目。
                    targetCache.warm(
                        arrangeOnlineResults(bundle.outcomes.flatMap { it.tracks }, query)
                            .filter { it.source != WebSourceKey.MUSICDL }
                    )
                    // 只缓存有结果且完整结束的批次；空结果不缓存，方便服务恢复后立刻能搜到。
                    if (bundle.outcomes.any { it.tracks.isNotEmpty() }) {
                        webSearchCache[cacheKey] = WebSearchCacheEntry(bundle, System.currentTimeMillis())
                        if (webSearchCache.size > 12) {
                            webSearchCache.entries.minByOrNull { it.value.at }?.let { webSearchCache.remove(it.key) }
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    // 新关键词/音源切换触发 flatMapLatest 取消：这里必须让旧 SSE 立刻断开，
                    // 否则旧请求继续占着服务端四路并发，下一次搜索就会明显变慢。
                    container.musicDlServiceApi.cancelSearch()
                    targetCache.cancelWarm()
                    throw e
                } catch (e: Throwable) {
                    // 单源异常本应被 searchAll 内部吞掉；这里兜底整批失败，保住 Flow 存活
                    container.musicDlServiceApi.cancelSearch()
                    trySend(OnlineSearchBundle(query, collected.values.toList()))
                } finally {
                    _webSearching.value = false
                }
                awaitClose {
                    container.musicDlServiceApi.cancelSearch()
                    targetCache.cancelWarm()
                }
            }
        }
        .catch { emit(OnlineSearchBundle(keyword = "")) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OnlineSearchBundle())

    private val _scan = MutableStateFlow(ScanProgress())
    val scanProgress: StateFlow<ScanProgress> = _scan.asStateFlow()

    private val _permissionGranted = MutableStateFlow(false)
    val permissionGranted: StateFlow<Boolean> = _permissionGranted.asStateFlow()

    // 登录/测试连接的 busy 状态由 ViewModel 持有：页面退出不会取消协程，也不会因状态无处复位而卡住按钮
    private val _fnosLoginBusy = MutableStateFlow(false)
    val fnosLoginBusy: StateFlow<Boolean> = _fnosLoginBusy.asStateFlow()
    private val _onlineTestBusy = MutableStateFlow(false)
    val onlineTestBusy: StateFlow<Boolean> = _onlineTestBusy.asStateFlow()
    private val _onlineSaveBusy = MutableStateFlow(false)
    val onlineSaveBusy: StateFlow<Boolean> = _onlineSaveBusy.asStateFlow()

    private val _message = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val message: SharedFlow<String> = _message.asSharedFlow()

    /**
     * 本地文件删除请求：Android 11+ 必须用 MediaStore.createDeleteRequest 弹系统确认框，
     * 才能删除「其他应用创建的媒体文件」。UI 层用 IntentSender launcher 承接。
     * Pair<IntentSender, songIds> —— 批量删除时一次系统确认框可删多个文件。
     */
    private val _pendingDelete = MutableSharedFlow<Pair<android.content.IntentSender, List<String>>>(extraBufferCapacity = 1)
    val pendingDelete: SharedFlow<Pair<android.content.IntentSender, List<String>>> = _pendingDelete.asSharedFlow()

    private var scanJob: Job? = null

    // 扫描入库后的歌词/封面预下载：与扫描任务独立，扫描完成才启动，
    // 重新扫描/清理缓存时可取消。避让播放：缓冲不足时暂停下载。
    private var prefetchJob: Job? = null
    private val _prefetch = MutableStateFlow<Pair<Int, Int>?>(null)
    /** 预下载进度 (已完成, 总数)；null 表示当前没有预下载任务。 */
    val prefetch: StateFlow<Pair<Int, Int>?> = _prefetch.asStateFlow()

    init {
        refreshPermissions()
        // 设置页「本机音源服务」已移除：清掉旧的手填地址，一律走自动探测，
        // 否则设备自己的 127.0.0.1 会一直覆盖探测到的可用地址。
        container.musicDlServiceApi.clearBaseUrl()
        loadMusicDlSources()
        // 启动时补齐老曲库缺失的歌词/封面：此前只在「扫描完成后」触发，
        // 已入库但当时预取失败（网络/限流）的歌曲永远不会重试，导致列表长期无封面无歌词。
        // 延迟 2 秒避开启动高峰，且只在用户开启了自动下载开关时才跑。
        viewModelScope.launch {
            kotlinx.coroutines.delay(2_000)
            val s = settingsState.value
            if (s.autoDownloadLyrics || s.autoDownloadCover) {
                kickoffMetadataPrefetch(forceRetryFailed = true, maxItems = 40)
            }
        }
    }

    /**
     * 扫描完成后批量补齐缺失的歌词/封面。
     * 遵循用户的自动下载开关；进度通过 prefetch 暴露；给播放让路（缓冲 < 8 秒暂停）。
     */
    private fun kickoffMetadataPrefetch(forceRetryFailed: Boolean = false, maxItems: Int = 0) {
        val settings = settingsState.value
        if (!settings.autoDownloadLyrics && !settings.autoDownloadCover) return
        prefetchJob?.cancel()
        _prefetch.value = 0 to 0
        prefetchJob = viewModelScope.launch {
            val prefetcher = container.newMetadataPrefetcher(viewModelScope) { done, total ->
                _prefetch.value = if (total == 0) null else done to total
            }
            prefetcher.start(
                enableLyrics = settings.autoDownloadLyrics,
                enableCover = settings.autoDownloadCover,
                forceRetryFailed = forceRetryFailed,
                maxItems = maxItems,
                shouldYield = {
                    val st = player.state.value
                    // 没在播放，或正在播本地曲目：无需让路；
                    // 正在播网络曲目且处于缓冲中：暂停预下载，把带宽留给音频
                    !st.isPlaying || st.currentSong?.isNas != true || !st.buffering
                }
                // 预下载写的是数据库；当前播放曲目若正好被补齐，切歌/重新进入时
                // loadExtras 会重新读库拿到最新 URI，无需跨 ViewModel 主动刷新
            )
        }
    }

    fun cancelPrefetch() {
        prefetchJob?.cancel()
        prefetchJob = null
        _prefetch.value = null
        emit("已停止后台下载")
    }

    fun refreshPermissions() {
        _permissionGranted.value = ContextCompat.checkSelfPermission(
            context,
            if (android.os.Build.VERSION.SDK_INT >= 33)
                android.Manifest.permission.READ_MEDIA_AUDIO
            else android.Manifest.permission.READ_EXTERNAL_STORAGE
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    fun setQuery(value: String) { _query.value = value }

    // ---------- 搜索历史 ----------
    private val searchPrefs = context.getSharedPreferences("nasmusic_search", Context.MODE_PRIVATE)
    private val _searchHistory = MutableStateFlow(readSearchHistory())
    val searchHistory: StateFlow<List<String>> = _searchHistory.asStateFlow()

    private fun readSearchHistory(): List<String> {
        val raw = searchPrefs.getString("history", "") ?: ""
        return if (raw.isBlank()) emptyList()
        else runCatching {
            org.json.JSONArray(raw).let { arr ->
                (0 until arr.length()).map { arr.getString(it) }.filter { it.isNotBlank() }.take(20)
            }
        }.getOrDefault(emptyList())
    }

    /** 搜索时记录关键词：去重、置顶、上限 20 条；顺带清理打字中间态污染的历史前缀项。 */
    fun rememberSearch(value: String) {
        val q = value.trim()
        if (q.isBlank()) return
        // 清理：写入完整词 q 时，移除所有「是 q 的真前缀」的旧项（如 Love 到来时移除 Lo/Lov/L），
        // 使升级前已污染的历史在用户下次搜完整词时自动修正。
        val next = (listOf(q) + _searchHistory.value.filterNot {
            it.equals(q, true) || (it.length < q.length && q.startsWith(it, true))
        }).distinct().take(20)
        _searchHistory.value = next
        searchPrefs.edit().putString("history", org.json.JSONArray(next).toString()).apply()
    }

    fun removeSearchHistory(value: String) {
        val next = _searchHistory.value.filterNot { it == value }
        _searchHistory.value = next
        searchPrefs.edit().putString("history", org.json.JSONArray(next).toString()).apply()
    }

    fun clearSearchHistory() {
        _searchHistory.value = emptyList()
        searchPrefs.edit().remove("history").apply()
    }

    fun emit(message: String) { viewModelScope.launch { _message.emit(message) } }

    /** 正在下载到本地的歌曲：songId -> 进度文本，用于菜单防重复点击与状态展示。 */
    private val _downloading = MutableStateFlow<Map<String, String>>(emptyMap())
    val downloading: StateFlow<Map<String, String>> = _downloading.asStateFlow()

    /** 已下载完成的曲目 id：在线结果行据此显示另一种（完成）状态。 */
    private val _downloadDone = MutableStateFlow<Set<String>>(emptySet())
    val downloadDone: StateFlow<Set<String>> = _downloadDone.asStateFlow()

    /**
     * 下载完成后的曲库刷新：先按真实写入 URI 精确登记（列表同帧出现），再短延时
     * 补扫系统媒体库补齐时长/专辑/封面。以前只做一次 scanLocal()，MediaStore
     * 对新文件的 IS_MUSIC 标记有延迟，用户必须再点一次「重新扫描」才看得到；
     * 用系统文件夹选择器选中的 SAF 目录更是完全不进 MediaStore。
     */
    private fun onDownloadCompleted(
        uri: Uri,
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
        mimeType: String,
        sourceToken: String = ""
    ) {
        viewModelScope.launch {
            val state = container.settings.snapshot()
            val folder = if (state.downloadTreeUri.isNotBlank()) {
                runCatching {
                    DocumentFile.fromTreeUri(context, Uri.parse(state.downloadTreeUri))?.name
                }.getOrNull().orEmpty().ifBlank { DownloadFolder.DEFAULT }
            } else DownloadFolder.displayPath(state.downloadFolder)
            val registered = runCatching {
                container.musicRepository.registerDownload(
                    uri, title, artist, album, durationMs, mimeType, folder
                )
            }.getOrNull()
            // 下载后的本地曲目保留当初搜索结果的服务 token，之后点「下载歌词」
            // 仍取同一份 /api/lyric/<token>，而不是回落到第三方歌词站重新匹配。
            if (registered != null && sourceToken.isNotBlank()) {
                container.serviceLyricRegistry.remember(registered.id, sourceToken)
            }
            delay(900)
            runCatching { container.musicRepository.scanLocal() }
            delay(1_500)
            runCatching { container.musicRepository.scanLocal() }
            // 选中的自定义目录不走 MediaStore，顺带扫一遍补齐该目录下其它歌曲。
            if (state.downloadTreeUri.isNotBlank()) {
                runCatching { container.musicRepository.scanFolder(Uri.parse(state.downloadTreeUri)) }
            }
            // 去重：下载文件可能同时被 SAF(doc:) 与 MediaStore(local:) 各登记一条，
            // 合并成一首，避免曲库里出现「下载后两首同名歌」。
            runCatching { container.musicRepository.mergeDuplicateLocalFiles() }
            kickoffMetadataPrefetch()
        }
    }

    /**
     * 把网络音源歌曲下载到本机公共音乐目录。下载与临时缓存分开：
     * 下载持久化且进系统媒体库，完成后重新扫描本地曲库，作为本地歌曲出现。
     */
    fun downloadSong(song: Song) {
        if (!song.isNas) {
            emit("本地歌曲无需下载")
            return
        }
        if (_downloading.value.containsKey(song.id)) {
            emit("「${song.title}」正在下载中")
            return
        }
        viewModelScope.launch {
            _downloading.value = _downloading.value + (song.id to "准备中")
            val result = container.songDownloader.download(song) { done, total ->
                val pct = if (total > 0) "${(done * 100 / total).coerceIn(0, 100)}%" else "${done / 1024}KB"
                _downloading.value = _downloading.value + (song.id to pct)
            }
            _downloading.value = _downloading.value - song.id
            result.fold(
                onSuccess = { uri ->
                    _downloadDone.value = _downloadDone.value + song.id
                    // 让下载的歌曲立刻作为本地曲目进入曲库，无需用户手动刷新
                    onDownloadCompleted(
                        uri = uri,
                        title = song.title,
                        artist = song.artist,
                        album = song.album,
                        durationMs = song.durationMs,
                        mimeType = song.mimeType,
                        sourceToken = container.serviceLyricRegistry.tokenFor(song)
                            .ifBlank { container.musicDlServiceApi.tokenOf(song.uri) }
                    )
                    val saved = container.settings.snapshot()
                    val location = DownloadFolder.effectivePath(saved.downloadFolder, saved.downloadTreeUri)
                    _message.emit("已下载到 $location：${song.title}")
                },
                onFailure = { e ->
                    if (e !is CancellationException)
                        _message.emit("下载失败：${friendlyError(e)}")
                }
            )
        }
    }

    /**
     * 正在「准备播放」的在线曲目 id：点击瞬间即置位，真正开始播放或彻底失败后清除。
     * UI 用它给被点中的行显示准备动画与持续高亮，解决此前"点了没反应"的观感。
     */
    private val _startingTrackId = MutableStateFlow<String?>(null)
    val startingTrackId: StateFlow<String?> = _startingTrackId.asStateFlow()

    /**
     * 解析可播放 / 可下载的真实直链。
     *
     * 先按当前音源的两种音质档位解析；若该音源没有公开音频地址（实测部分版权歌曲
     * 在酷狗的普通 / HQ / SQ 三档都返回「需要付费」，但同一首歌在网易云有官方 320K
     * 公开直链），则自动到其它「已启用」音源再搜同名同歌手的条目，取第一个能解析出
     * 公开直链的版本。
     *
     * 所有地址都是平台公开发布的音频直链，不涉及付费校验绕过、账号提权、Cookie
     * 伪造或加密内容破解；换来的也只是其它平台公开提供的音质（通常 320K / 128K），
     * 不是某个平台的付费无损文件。
     *
     * @return 实际取到直链的曲目（可能是换源后的同名版本）与直链；全部失败返回 null。
     */
    private suspend fun resolveTrackTarget(
        track: OnlineTrack,
        losslessFirst: Boolean
    ): Pair<OnlineTrack, AudioTarget>? {
        // 直链注册表命中（搜索后预热过 / 之前成功解析过）：直接复用，省掉一次网络往返，
        // 与参考项目 Web 端「token 直接取已解析的 download_url」是同一思路。
        targetCache.get(track.uid)?.let { return track to it }
        val order = if (losslessFirst) listOf(true, false) else listOf(false, true)
        for (prefer in order) {
            container.webMusicResolver.resolve(track, prefer).getOrNull()?.let {
                targetCache.put(track, it)
                return track to it
            }
        }
        return findAlternative(track, order)
    }

    /** 到其它已启用音源找同名同歌手、且能拿到公开直链的版本；带总超时，避免卡死。 */
    private suspend fun findAlternative(
        track: OnlineTrack,
        order: List<Boolean>
    ): Pair<OnlineTrack, AudioTarget>? = withTimeoutOrNull(12_000) {
        val others = _webSourceKeys.value
            .filter { it != track.source.key }
            .take(3)
        if (others.isEmpty()) return@withTimeoutOrNull null
        val query = "${track.title} ${track.artistText}".trim()
        val bundle = runCatching {
            container.webMusicApi.searchAll(query, others, limit = 8)
        }.getOrNull() ?: return@withTimeoutOrNull null
        val candidates = bundle.outcomes.asSequence()
            .flatMap { it.tracks.asSequence() }
            .filter { it.source.key != track.source.key && sameSong(it, track) }
            .take(6)
            .toList()
        for (candidate in candidates) {
            for (prefer in order) {
                container.webMusicResolver.resolve(candidate, prefer).getOrNull()
                    ?.let {
                        targetCache.put(candidate, it)
                        // 回填到原结果 uid：下次点同一行可直接命中，不必再换源。
                        targetCache.put(track, it)
                        return@withTimeoutOrNull candidate to it
                    }
            }
        }
        null
    }

    /** 严格匹配：标题一致 + 歌手互含，并排除 Live / 翻唱 / 伴奏等明显不同的版本。 */
    private fun sameSong(a: OnlineTrack, b: OnlineTrack): Boolean {
        // 只保留字母/数字（中文也算字母）：全角括号、空格、标点统一剔除，
        // 避免 Java 正则 \p{Punct} 不认中文括号导致两边归一化结果不一致。
        fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        val ta = norm(a.title)
        if (ta.isBlank() || ta != norm(b.title)) return false
        val variants = listOf("live", "现场", "翻唱", "伴奏", "remix", "纯音乐", "ktv", "instrumental", "dj")
        if (variants.any { ta.contains(it) }) return false
        val aa = norm(a.artistText)
        val ba = norm(b.artistText)
        return aa.isNotBlank() && ba.isNotBlank() && (aa.contains(ba) || ba.contains(aa))
    }

    /**
     * V-01 彻底重试：当前在线曲直链失效（token 进程内注册表旧链接过期）时，
     * 单纯 prepare 同一 URL 无效。这里按当前歌名重新搜索四个音源，
     * 取排序后第一条重新解析新直链并播放；本地歌曲不适用（返回 false）。
     */
    fun replayCurrentBySearch(): Boolean {
        val song = player.state.value.currentSong ?: return false
        if (!song.id.startsWith("web:")) return false
        val keyword = song.title.substringBefore(" - ").trim().ifBlank { return false }
        viewModelScope.launch {
            try {
                val sources = _webSourceKeys.value.ifEmpty { listOf(WebSourceKey.MUSICDL.key) }
                val bundle = container.webMusicApi.searchAll(keyword, sources, limit = 10) { }
                val first = arrangeOnlineResults(bundle.outcomes.flatMap { it.tracks }, keyword).firstOrNull()
                if (first != null) playOnlineTrack(first)
            } catch (_: Throwable) {
                // 重试失败保持静默（用户要求不弹失败提示），已有 error 状态与提示行负责交代。
            }
        }
        return true
    }

    /**
     * 在线搜索结果点击播放：先解析真实直链，再把临时曲目登记到内存曲库，
     * 这样通知栏、锁屏和播放页都能拿到标题/封面，而不需要把网络歌曲写进数据库。
     *
     * 关键改动：点击同步置位 startingTrackId，让列表行立即出现反馈动画；解析/缓存
     * 走完并真正调用播放后才清除。当前音源无公开地址时自动换源，确保能开始播放。
     */
    fun playOnlineTrack(track: OnlineTrack) {
        if (_startingTrackId.value == track.songId && player.state.value.currentSong?.id == track.songId) return
        _startingTrackId.value = track.songId
        viewModelScope.launch {
            try {
                // 在线播放不再让 ExoPlayer 直接访问网络直链：各机型 HttpDataSource 对
                // Range/重定向/证书的兼容不一，容易报 Source error。改为先用 OkHttp
                // 下载到私有缓存（下载链路已验证稳定），再用本地文件 URI 播放。
                // 全程静默：解析或下载失败不弹任何提示（用户要求不显示提示词）。
                //
                // 试听优先走「最高可用有损码率」（官方 320K / 外链 128K）：文件小、
                // 直连稳定、解析一次即成，不会触发无损镜像的限流重试；无损留给用户
                // 主动「下载」的场景。当前音源两档都无公开地址时自动换源。
                val song = if (track.source == WebSourceKey.MUSICDL) {
                    // 本机音源服务：/api/stream/<token> 是服务端 Range 代理，与 Web 端
                    // <audio src> 完全等价，交给 Media3 边下边播。不再走「OkHttp 整首
                    // 下载到缓存再播」—— 那正是同一首歌在对方 APP 秒开、在我们 APP
                    // 要等整首（无损几十 MB）甚至等不到出声的根因。
                    servicePlaybackSong(track)
                } else {
                    val (playable, target) = resolveTrackTarget(track, losslessFirst = false)
                        ?: return@launch
                    // 自研音源直链兼容性不一，必须等整首下载完成、拿到带正确扩展名的
                    // 完整文件再交给播放器；把仍在写入的 .part 提前交给 ExoPlayer
                    // 会导致起播失败/中途断流（v2.3.66 的教训）。
                    val local = runCatching { container.onlinePlaybackCache.prepareForPlayback(playable, target) }
                        .getOrNull() ?: return@launch
                    cachedPlaybackSong(track, local, target)
                }
                container.musicRepository.rememberEphemeral(song)
                // 记住这条搜索结果的下载源 token：点「下载歌词」时直接用
                // /api/lyric/<token> 取服务端已解析好的歌词，不再另找歌词站。
                container.serviceLyricRegistry.rememberSong(
                    song,
                    container.musicDlServiceApi.tokenOf(
                        track.extra.lyricUrl.ifBlank { track.extra.directUrl }
                    ).ifBlank { if (track.source == WebSourceKey.MUSICDL) track.sourceId else "" }
                )
                player.playSongs(listOf(song))
                // 真正开始播放（或明确失败）后再撤掉准备动画；超时兜底避免永久转圈。
                runCatching {
                    withTimeout(12_000) {
                        player.state.first { st ->
                            st.currentSong?.id == song.id && (st.isPlaying || st.error != null)
                        }
                    }
                }
            } finally {
                if (_startingTrackId.value == track.songId) _startingTrackId.value = null
            }
        }
    }

    /**
     * 服务音源播放项：与 Web 端 `audio.src = /api/stream/<token>` 完全同一条链路，
     * 服务端 Range 代理负责转发上游音频，Media3 边下边播并可拖动进度。
     * 封面同样走 /api/cover/<token> 代理，避开上游防盗链。
     */
    private fun servicePlaybackSong(track: OnlineTrack): Song {
        val api = container.musicDlServiceApi
        val token = track.sourceId
        return Song(
            id = track.songId,
            title = track.title,
            uri = api.streamUrl(token),
            sourceType = SourceType.ONLINE,
            artist = track.artistText,
            album = track.album,
            durationMs = track.durationSec * 1000L,
            sourceId = track.source.key,
            folder = track.source.displayName,
            artworkUri = api.coverUrl(token),
            mimeType = "" // ONLINE 不强制 MIME，交给 ExoPlayer 嗅探
        )
    }

    /** 自研音源：整首缓存完成后用本地文件播放。 */
    private fun cachedPlaybackSong(track: OnlineTrack, local: java.io.File, target: AudioTarget): Song =
        Song(
            id = track.songId,
            title = track.title,
            uri = android.net.Uri.fromFile(local).toString(),
            sourceType = SourceType.ONLINE,
            artist = track.artistText,
            album = track.album,
            durationMs = track.durationSec * 1000L,
            sourceId = track.source.key,
            folder = track.source.displayName,
            artworkUri = track.coverUrl.ifBlank { null },
            mimeType = mimeForExt(target.ext),
            bitrate = target.bitrateKbps
        )

    /** 在线搜索结果直接下载：无损优先，失败按音源策略自动回落到最高可用音质。 */
    fun downloadOnlineTrack(track: OnlineTrack) {
        // 重复点击不做任何文字提示：行内已有「解析中 / 百分比」的视觉状态反馈。
        if (_downloading.value.containsKey(track.songId)) return
        viewModelScope.launch {
            _downloading.value = _downloading.value + (track.songId to "解析中")
            // 无损优先 → 高音质回落 → 当前音源全无公开地址时自动换其它音源的同名版本。
            // 换源只取其它平台公开发布的音频地址，不绕过任何付费校验；拿到的也只是
            // 公开音质（320K / 128K），不是某平台的付费无损文件。
            val resolved = resolveTrackTarget(track, losslessFirst = true)
            if (resolved == null) {
                // 解析不到公开地址：只复位行内状态，不弹任何文字提示。
                _downloading.value = _downloading.value - track.songId
                return@launch
            }
            val (_, target) = resolved
            _downloading.value = _downloading.value + (track.songId to "准备中")
            val result = container.webMusicDownloader.download(track, target) { done, total ->
                val pct = if (total > 0) "${(done * 100 / total).coerceIn(0, 100)}%" else "${done / 1024}KB"
                _downloading.value = _downloading.value + (track.songId to pct)
            }
            _downloading.value = _downloading.value - track.songId
            // 全程静默：成功只刷新本地曲库，失败只复位行内状态，不显示任何提示词。
            result.fold(
                onSuccess = { uri ->
                    _downloadDone.value = _downloadDone.value + track.songId
                    onDownloadCompleted(
                        uri = uri,
                        title = track.title,
                        artist = track.artistText,
                        album = track.album,
                        durationMs = track.durationSec * 1000L,
                        mimeType = mimeForExt(target.ext),
                        // 优先用搜索结果自带的歌词原地址 /api/lyric/<token> 解出 token
                        sourceToken = container.musicDlServiceApi.tokenOf(track.extra.lyricUrl)
                            .ifBlank { container.musicDlServiceApi.tokenOf(track.extra.directUrl) }
                            .ifBlank {
                                if (track.source == WebSourceKey.MUSICDL) track.sourceId else ""
                            }
                    )
                },
                onFailure = { }
            )
        }
    }

    // ---------- 本地音乐库 ----------
    fun scanLocal() {
        viewModelScope.launch {
            emit("正在扫描本地音乐…")
            val count = runCatching { container.musicRepository.scanLocal() }
                .getOrElse { emit("扫描失败：${friendlyError(it)}"); return@launch }
            // 历史版本遗留的重复（doc:/local: 指向同一文件）一并合并
            val merged = runCatching { container.musicRepository.mergeDuplicateLocalFiles() }
                .getOrDefault(0)
            emit("扫描完成，共 ${count - merged} 首本地歌曲")
            kickoffMetadataPrefetch()
        }
    }

    fun addFolder(treeUri: Uri) {
        viewModelScope.launch {
            val count = runCatching { container.musicRepository.scanFolder(treeUri) }
                .getOrElse { emit("添加失败：${friendlyError(it)}"); return@launch }
            emit("已从文件夹导入 $count 首歌曲")
            kickoffMetadataPrefetch()
        }
    }

    fun playlistSongs(id: String) = container.playlistRepository.songs(id)

    fun createPlaylist(name: String, songIds: List<String> = emptyList()) {
        viewModelScope.launch {
            val id = container.playlistRepository.create(name)
            if (songIds.isNotEmpty()) container.playlistRepository.addSongs(id, songIds)
            emit("播放列表已创建")
        }
    }

    fun renamePlaylist(id: String, name: String) {
        viewModelScope.launch { container.playlistRepository.rename(id, name) }
    }

    fun deletePlaylist(id: String) {
        viewModelScope.launch { container.playlistRepository.delete(id) }
    }

    fun addToPlaylist(id: String, songIds: List<String>) {
        viewModelScope.launch {
            container.playlistRepository.addSongs(id, songIds)
            emit("已加入播放列表")
        }
    }

    fun removeFromPlaylist(id: String, songId: String) {
        viewModelScope.launch { container.playlistRepository.removeSong(id, songId) }
    }

    fun toggleFavorite(song: Song) {
        viewModelScope.launch {
            val favorite = runCatching { container.musicRepository.toggleFavorite(song.id) }
                .getOrElse { emit("操作失败：${friendlyError(it)}"); return@launch }
            // 列表与播放页里的 Song 都是数据库快照，写库后不会自己变；
            // 通知播放器重读当前曲目/队列，心形图标才会立刻跟着变。
            container.playbackController.reloadCurrentSong()
            emit(if (favorite) "已加入收藏" else "已取消收藏")
        }
    }

    fun updateTags(song: Song, title: String, artist: String, album: String) {
        viewModelScope.launch {
            container.musicRepository.updateTags(song.id, title, artist, album)
            emit("标签已更新（仅本应用内生效）")
        }
    }

    // ---------- NAS / 飞牛音乐 ----------

    /** 登录页「测试连接」：只探测网关是否可达，不需要账号。 */
    suspend fun testFnosConnection(host: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val baseUrl = FnosApi.normalizeHost(host)
            val api = FnosApi(baseUrl, "", "", "fnos_probe")
            try {
                api.probe()
                baseUrl
            } finally {
                api.close()
            }
        }
    }

    /** 登录并顺带验证曲库接口可用；返回规范化后的服务器地址。 */
    suspend fun loginFnos(
        sourceId: String,
        host: String,
        username: String,
        password: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val baseUrl = FnosApi.normalizeHost(host)
            if (username.isBlank()) throw IllegalArgumentException("请输入飞牛 NAS 账号")
            if (password.isEmpty()) throw IllegalArgumentException("请输入密码")
            val api = FnosApi(baseUrl, username.trim(), password, sourceId)
            try {
                // 只校验登录握手；曲库同步在后台进行，失败会在网络源卡片上给出具体错误
                api.login()
                baseUrl
            } finally {
                api.close()
            }
        }
    }

    /**
     * 飞牛登录在 ViewModel 作用域执行：退出登录页不会取消登录，busy 由这里统一复位。
     * 成功时顺带保存音源并启动曲库同步，再通过回调通知页面收尾。
     */
    fun loginFnosAndWait(
        sourceId: String,
        host: String,
        username: String,
        password: String,
        onResult: (Result<String>) -> Unit
    ) {
        viewModelScope.launch {
            _fnosLoginBusy.value = true
            try {
                val result = loginFnos(sourceId, host, username, password)
                result.onSuccess { baseUrl ->
                    val uri = Uri.parse(baseUrl)
                    val source = NasSource(
                        id = sourceId,
                        name = "飞牛音乐",
                        type = SourceType.FNOS,
                        host = uri.host.orEmpty(),
                        port = if (uri.port > 0) uri.port else 0,
                        baseUrl = baseUrl,
                        username = username.trim(),
                        lastScanAt = nasSources.value.find { it.id == sourceId }?.lastScanAt ?: 0L
                    )
                    addFnosSource(source, password)
                }
                withContext(Dispatchers.Main) { onResult(result) }
            } finally {
                _fnosLoginBusy.value = false
            }
        }
    }

    /** 在线音乐源（Subsonic 兼容）连接测试，见 ui/OnlineSourceLoginScreen.kt。 */
    suspend fun testOnlineSource(
        baseUrl: String,
        username: String,
        password: String
    ): Result<String> = withContext(Dispatchers.IO) {
        container.onlineApi.testConnection(baseUrl, username, password)
    }

    /** 测试连接在 VM 作用域执行，页面退出不取消，busy 必定复位。 */
    fun testOnlineSourceAsync(
        baseUrl: String,
        username: String,
        password: String,
        onResult: (Result<String>) -> Unit
    ) {
        viewModelScope.launch {
            _onlineTestBusy.value = true
            try {
                val result = testOnlineSource(baseUrl, username, password)
                withContext(Dispatchers.Main) { onResult(result) }
            } finally {
                _onlineTestBusy.value = false
            }
        }
    }

    /** 保存飞牛源后立即同步曲库，避免用户还要手动点一次扫描。 */
    fun addFnosSource(source: NasSource, password: String) {
        viewModelScope.launch {
            runCatching { container.nasRepository.save(source, password) }
                .onFailure { emit("保存失败：${friendlyError(it)}"); return@launch }
            FnosSession.remove(source.id)
            emit("飞牛音乐已连接，正在同步曲库…")
            scanNasSource(source)
        }
    }

    private suspend fun persistNasSource(source: NasSource, password: String?) {
        container.nasRepository.save(source, password)
    }

    fun saveNasSource(source: NasSource, password: String?) {
        viewModelScope.launch {
            runCatching { persistNasSource(source, password) }
                .onFailure { emit("保存失败：${friendlyError(it)}"); return@launch }
            emit("网络音乐源已保存")
        }
    }

    /** 在线音乐源保存并立即扫描入库（与「保存网络源」共用同一持久化路径）。 */
    fun saveOnlineSourceAndScan(
        source: NasSource,
        password: String,
        onResult: (Result<Unit>) -> Unit
    ) {
        viewModelScope.launch {
            _onlineSaveBusy.value = true
            try {
                val saved = runCatching { persistNasSource(source, password) }
                if (saved.isFailure) {
                    val e = saved.exceptionOrNull()!!
                    emit("保存失败：${friendlyError(e)}")
                    withContext(Dispatchers.Main) { onResult(Result.failure(e)) }
                    return@launch
                }
                scanNasSource(source)
                emit("${source.name} 已添加，正在同步曲库…")
                withContext(Dispatchers.Main) { onResult(Result.success(Unit)) }
            } finally {
                _onlineSaveBusy.value = false
            }
        }
    }

    fun deleteNasSource(id: String) {
        viewModelScope.launch {
            runCatching { container.nasRepository.delete(id) }
                .onFailure { emit("删除失败：${friendlyError(it)}"); return@launch }
            // 清掉播放队列里属于该源的曲目，避免继续播放已失效的地址
            container.playbackController.removeBySourceId(id)
            FnosSession.remove(id)
            emit("网络音乐源及曲库已删除")
        }
    }

    fun scanNasSource(source: NasSource) {
        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            _scan.value = ScanProgress(running = true, sourceId = source.id, message = "开始扫描")
            val count = runCatching {
                container.nasScanner.scan(source) { progress -> _scan.value = progress }
            }.getOrElse { e ->
                // 协程取消（用户点「取消扫描」、或被下一次扫描的 scanJob.cancel() 顶替）不是失败。
                // runCatching 会连 CancellationException 一起捕获，必须单独排除，
                // 否则会把正常的取消误报成「扫描失败：StandaloneCoroutine was cancelled」。
                if (e is CancellationException) return@launch
                // 保留异常类型和原始消息，避免空消息异常只显示「扫描失败」而无法定位
                val detail = friendlyError(e, "")
                    .ifBlank { e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName }
                _scan.value = ScanProgress(error = "扫描失败：$detail")
                emit("扫描失败：$detail")
                return@launch
            }
            _scan.value = ScanProgress(message = "扫描完成，共 $count 首")
            emit("${source.name} 扫描完成，共 $count 首")
            kickoffMetadataPrefetch()
        }
    }

    fun cancelScan() {
        scanJob?.cancel()
        scanJob = null
        _scan.value = ScanProgress(message = "扫描已取消")
    }

    /** 按文件夹浏览 NAS 时，把目录条目映射到已入库的歌曲。 */
    suspend fun nasSong(
        sourceId: String,
        path: String,
        name: String,
        type: SourceType = SourceType.SMB
    ): Song? {
        val id = "nas:$sourceId:$path"
        return container.musicRepository.getById(id)
            ?: Song(
                id = id,
                title = name.substringBeforeLast('.'),
                uri = nasUri(sourceId, path),
                sourceType = type,
                sourceId = sourceId,
                folder = path.substringBeforeLast('/', ""),
                mimeType = com.nasmusic.player.core.mimeForName(name)
            )
    }

    // ---------- 设置 / 缓存 ----------
    fun setThemePalette(value: String) = viewModelScope.launch { container.settings.setThemePalette(value) }
    fun setThemeMode(value: String) = viewModelScope.launch { container.settings.setThemeMode(value) }
    fun setScheduleHours(start: Int, end: Int) = viewModelScope.launch {
        container.settings.setScheduleHours(start, end)
    }
    fun setCacheLimitMb(value: Int) = viewModelScope.launch { container.settings.setCacheLimitMb(value) }
    fun setRestorePlayback(value: Boolean) = viewModelScope.launch { container.settings.setRestorePlayback(value) }
    fun setAutoScan(value: Boolean) = viewModelScope.launch { container.settings.setAutoScan(value) }
    fun setLyricsOffset(value: Long) = viewModelScope.launch { container.settings.setLyricsOffset(value) }
    fun setLyricsSource(value: String) = viewModelScope.launch { container.settings.setLyricsSource(value) }
    fun setAutoDownloadLyrics(value: Boolean) = viewModelScope.launch { container.settings.setAutoDownloadLyrics(value) }
    fun setArtworkTint(value: Boolean) = viewModelScope.launch { container.settings.setArtworkTint(value) }
    /** 竖屏播放页色源：ARTWORK=跟随封面 / THEME=跟随主题色。 */
    fun setPlayerColorSource(value: String) = viewModelScope.launch { container.settings.setPlayerColorSource(value) }
    /** 竖屏水波纹光影开关。 */
    fun setWaterRipple(value: Boolean) = viewModelScope.launch { container.settings.setWaterRipple(value) }
    fun setAutoDownloadCover(value: Boolean) = viewModelScope.launch { container.settings.setAutoDownloadCover(value) }
    /** 搜索 / 网络音源下载文件夹：清洗与回落由 SettingsStore 统一处理。 */
    /** 保存下载目录：treeUri 为系统文件夹选择器选中的目录（空串 = 回到公共「音乐」相对路径）。 */
    fun setDownloadFolder(value: String, treeUri: String? = null) = viewModelScope.launch {
        container.settings.setDownloadFolder(value)
        treeUri?.let { container.settings.setDownloadTreeUri(it) }
        // 保存后明确反馈实际生效的位置，避免「改了不知道下到哪儿」
        val saved = container.settings.snapshot()
        emit("下载位置已更新为：${DownloadFolder.effectivePath(saved.downloadFolder, saved.downloadTreeUri)}")
    }

    // ---------- 音效（蝰蛇 / 车载）----------
    /** 切换音效模式后，若当前在车机宽屏且开启自动切换，车载模式会被优先采用。 */
    fun setSoundMode(value: String) = viewModelScope.launch { container.settings.setSoundMode(value) }
    fun setViperPreset(value: String) = viewModelScope.launch { container.settings.setViperPreset(value) }
    fun setCarPreset(value: String) = viewModelScope.launch { container.settings.setCarPreset(value) }
    fun setSoundCustomEq(values: IntArray) = viewModelScope.launch {
        container.settings.setSoundCustomEq(values.toEqString())
    }
    fun setSoundBass(value: Int) = viewModelScope.launch { container.settings.setSoundBass(value) }
    fun setSoundClarity(value: Int) = viewModelScope.launch { container.settings.setSoundClarity(value) }
    fun setSoundSurround(value: Int) = viewModelScope.launch { container.settings.setSoundSurround(value) }
    fun setSoundReverb(value: Int) = viewModelScope.launch { container.settings.setSoundReverb(value) }
    fun setSoundLoudness(value: Int) = viewModelScope.launch { container.settings.setSoundLoudness(value) }
    fun setViperModule(module: Int, enabled: Boolean) = viewModelScope.launch {
        val current = container.settings.snapshot().viperModules
        container.settings.setViperModules(if (enabled) current or module else current and module.inv())
    }
    fun setCarSeat(value: String) = viewModelScope.launch { container.settings.setCarSeat(value) }
    fun setCarNoise(value: String) = viewModelScope.launch { container.settings.setCarNoise(value) }
    fun setCarDucking(value: Boolean) = viewModelScope.launch { container.settings.setCarDucking(value) }
    fun setCarAutoEnable(value: Boolean) = viewModelScope.launch { container.settings.setCarAutoEnable(value) }
    /** 恢复音效全部参数为默认直通。 */
    fun resetSoundEffect() = viewModelScope.launch {
        container.settings.resetSoundEffect()
        emit("音效已恢复默认")
    }
    /** 检测设备是否安装了 ViPER4Android（提示用户避免双重叠加）。 */
    fun isViperInstalled(): Boolean =
        com.nasmusic.player.playback.AudioEffectChain(context).isViperInstalled()

    /** 清掉在线封面缓存，之后按需要重新匹配。 */
    fun clearCoverCache() {
        viewModelScope.launch {
            container.coverFetcher.clear()
            emit("封面缓存已清空")
        }
    }

    // ---------- 扫描过滤（时长阈值 / 排除文件夹） ----------
    fun setMinDurationSec(value: Int) {
        viewModelScope.launch {
            container.settings.setMinDurationSec(value)
            val removed = container.musicRepository.purgeFiltered()
            emit(if (value == 0) "已关闭短音频过滤" else "已忽略短于 ${value}s 的音频，移除 $removed 首")
        }
    }

    /** 加入黑名单并立即把匹配到的歌曲从索引中移除；磁盘/NAS 上的原文件不会被删除。 */
    fun excludeFolder(rule: String) {
        val clean = rule.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            container.settings.addExcludedFolder(clean)
            container.musicRepository.deleteFolder(clean)
            // 移除文件夹是即时生效的批量操作，不再弹出提示打扰
        }
    }

    fun restoreFolder(rule: String) {
        viewModelScope.launch {
            container.settings.removeExcludedFolder(rule)
            emit("已恢复「$rule」，重新扫描后歌曲会回到音乐库")
        }
    }

    fun purgeFiltered() {
        viewModelScope.launch {
            container.musicRepository.purgeFiltered()
            // 静默清理，不再显示长时间停留的提示
        }
    }

    fun rescanAfterRestore() {
        viewModelScope.launch {
            val count = runCatching { container.musicRepository.scanLocal() }
                .getOrElse { emit("扫描失败：${friendlyError(it)}"); return@launch }
            emit("重新扫描完成，共 $count 首本地歌曲")
        }
    }

    /**
     * 删除本地音乐文件（MediaStore 真实文件 + 曲库索引）。
     * 若删的是正在播放的曲目，先切到下一首再删，避免播放中断。
     */
    fun deleteLocalSong(song: Song, onResult: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            if (player.state.value.currentSong?.id == song.id) player.next()
            // Android 11+：直接 resolver.delete 删不了「别的应用创建的媒体文件」（返回 0），
            // 必须走系统确认框授权。系统删完文件后，由 onDeleteConfirmed 清本应用索引。
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val uri = runCatching { android.net.Uri.parse(song.uri) }.getOrNull()
                if (uri != null && uri.scheme == "content") {
                    val sender = runCatching {
                        android.provider.MediaStore.createDeleteRequest(context.contentResolver, listOf(uri))
                            .intentSender
                    }.getOrNull()
                    if (sender != null) {
                        _pendingDelete.emit(sender to listOf(song.id))
                        return@launch
                    }
                }
                emit("删除失败：无法获取系统删除授权")
            } else {
                // Android 10 及以下：WRITE_EXTERNAL_STORAGE 可直接删
                val deleted = runCatching { container.musicRepository.deleteLocalSong(song) }
                    .getOrDefault(false)
                if (deleted) {
                    emit("已删除本地文件：${song.title}")
                    kickoffMetadataPrefetch()
                } else {
                    emit("删除失败：该文件不存在或没有删除权限")
                }
                onResult(deleted)
            }
        }
    }

    /** 系统删除确认框返回后调用：confirmed=true 时批量清理本应用索引。 */
    fun onDeleteConfirmed(songIds: List<String>, confirmed: Boolean) {
        if (!confirmed) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                songIds.forEach { container.musicRepository.removeFromIndex(it) }
            }
            emit(if (songIds.size > 1) "已删除 ${songIds.size} 首本地文件" else "已删除本地文件")
            kickoffMetadataPrefetch()
        }
    }

    /**
     * 批量「真删源文件」—— 音乐去重的删除动作。
     *
     * 本地文件：Android 11+ 用 MediaStore.createDeleteRequest 一次系统确认框删多个，
     *           确认后由 onDeleteConfirmed 清索引；Android 10 及以下直接删并清索引。
     * 网络源（SMB / WebDAV / 飞牛）：直接删除服务器上的源文件，再清本应用索引。
     * 在线音源：服务器文件不属于本 APP，跳过并提示。
     * 注意：这是不可逆操作，调用方（去重页）必须先在底部确认按钮上做二次确认。
     */
    fun deleteSongsBatch(songs: List<Song>, onResult: (Int) -> Unit = {}) {
        if (songs.isEmpty()) { onResult(0); return }
        viewModelScope.launch {
            val currentId = player.state.value.currentSong?.id
            if (currentId != null && songs.any { it.id == currentId }) player.next()

            val local = songs.filter { it.sourceType == SourceType.LOCAL }
            val remote = songs.filter {
                it.sourceType == SourceType.SMB || it.sourceType == SourceType.WEBDAV ||
                    it.sourceType == SourceType.FNOS
            }
            val skipped = songs.count { it.sourceType == SourceType.ONLINE }
            var submitted = 0

            if (local.isNotEmpty()) {
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    val pairs = local.mapNotNull { song ->
                        val u = runCatching { Uri.parse(song.uri) }.getOrNull()
                        if (u != null && u.scheme == "content") u to song.id else null
                    }
                    val uris = pairs.map { it.first }
                    val sender = if (uris.isEmpty()) null else runCatching {
                        android.provider.MediaStore.createDeleteRequest(
                            context.contentResolver, uris
                        ).intentSender
                    }.getOrNull()
                    if (sender != null) {
                        _pendingDelete.emit(sender to pairs.map { it.second })
                        submitted += pairs.size
                    } else {
                        emit("本地文件删除失败：无法获取系统删除授权")
                    }
                    // 非 MediaStore content:// 的本地条目，走仓库直删兜底
                    local.filter { song -> pairs.none { it.second == song.id } }.forEach { song ->
                        val ok = runCatching { container.musicRepository.deleteLocalSong(song) }
                            .getOrDefault(false)
                        if (ok) submitted++
                    }
                } else {
                    local.forEach { song ->
                        val ok = runCatching { container.musicRepository.deleteLocalSong(song) }
                            .getOrDefault(false)
                        if (ok) submitted++
                    }
                }
            }

            remote.forEach { song ->
                val ok = runCatching { container.nasRepository.deleteRemote(song) }.getOrDefault(false)
                if (ok) {
                    submitted++
                    withContext(Dispatchers.IO) { container.musicRepository.removeFromIndex(song.id) }
                }
            }

            val tail = if (skipped > 0) "，${skipped} 首在线音源不能删服务器文件已跳过" else ""
            if (submitted > 0 || skipped > 0) emit("已提交删除 $submitted 首源文件$tail")
            else emit("删除失败：该音源不支持删除，或无权限")
            kickoffMetadataPrefetch()
            onResult(submitted)
        }
    }

    /**
     * 删除网络歌曲在本机的缓存（音频/歌词/封面），不动服务器上的源文件。
     * 正在播放的曲目若用着缓存，先切下一首再删，避免播到一半断掉。
     */
    /**
     * 删除网络源服务器上的源文件（仅 SMB/WebDAV 支持，飞牛不支持）。
     * 不可恢复，调用方必须先二次确认。
     */
    fun deleteRemoteSong(song: Song, onResult: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            if (player.state.value.currentSong?.id == song.id) player.next()
            val ok = runCatching { container.nasRepository.deleteRemote(song) }.getOrDefault(false)
            if (ok) {
                emit("已从服务器删除：${song.title}")
                kickoffMetadataPrefetch()
            } else {
                emit("删除失败：该音源不支持删除，或无权限")
            }
            onResult(ok)
        }
    }

    fun clearCachedSong(song: Song) {
        viewModelScope.launch {
            if (player.state.value.currentSong?.id == song.id) player.next()
            withContext(Dispatchers.IO) {
                container.nasCache.remove(song.id)
                container.lyricsStore.delete(song.id)
                container.coverFetcher.forget(song.id)
                container.musicRepository.setLyricsUri(song.id, null)
                container.musicRepository.setArtworkUri(song.id, null)
                container.playbackController.refreshQueueUris()
            }
            emit("已删除「${song.title}」在本机的缓存，服务器文件未改动")
        }
    }

    fun clearDownloadedLyrics() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                container.lyricsStore.clear()
                container.musicRepository.clearDownloadedLyrics()
            }
            emit("已清除全部下载的歌词")
        }
    }

    fun clearCache() {
        viewModelScope.launch {
            // 保留正在播放那首的缓存文件，否则清完缓存的瞬间播放就断了
            val keepId = player.state.value.currentSong?.id
            withContext(Dispatchers.IO) { container.nasCache.clear(keepId) }
            // 队列里其它曲目原先指向已被删除的 file:// 文件，重建成在线 URI，切换时才不会报错
            player.refreshQueueUris()
            emit("缓存已清空")
        }
    }

    suspend fun cacheState(): Pair<Int, Long> = withContext(Dispatchers.IO) {
        container.nasCache.cachedCount() to container.nasCache.cachedSizeBytes()
    }

    fun enforceCacheLimit() = viewModelScope.launch {
        withContext(Dispatchers.IO) { container.nasCache.enforceLimit() }
    }

    suspend fun ensureSongs(songs: List<Song>) = container.musicRepository.saveSongs(songs)

    suspend fun browseNas(sourceId: String, path: String) = withContext(Dispatchers.IO) {
        val browser = container.nasRepository.browserFor(sourceId)
        try {
            browser.listDir(path)
        } finally {
            runCatching { browser.close() }
        }
    }

    /** 轻量连通性探测：只发一次最小请求，不再为了探测把整个曲库拉下来。 */
    suspend fun pingNas(sourceId: String) = withContext(Dispatchers.IO) {
        val browser = container.nasRepository.browserFor(sourceId)
        try {
            browser.ping()
        } catch (e: java.io.IOException) {
            // 连接可能已失效：销毁缓存浏览器，重建后再试一次
            container.nasRepository.invalidateBrowser(sourceId)
            val fresh = container.nasRepository.browserFor(sourceId)
            try { fresh.ping() } finally { runCatching { fresh.close() } }
        } finally {
            runCatching { browser.close() }
        }
    }

    /**
     * 进入网络音源歌曲列表时调用：逐个探测已保存音源是否可连通，并按连接状态维护曲库。
     * - 连通 → 该音源歌曲保留/显示；
     * - 连通→断开（状态翻转）→ 静默删除该音源在曲库中的歌曲、清歌单引用与播放队列，不弹任何提示；
     * - 断开→连通（状态翻转）→ 自动重新扫描该音源，歌曲重新回到列表，同样无提示。
     * 状态未变化时不做任何写库/扫描，避免每次进入列表都全量扫描。
     */
    fun refreshNasConnections() {
        connectionCheckJob?.cancel()
        connectionCheckJob = viewModelScope.launch {
            val snapshot = nasSources.value.filter { it.type != SourceType.LOCAL }
            if (snapshot.isEmpty()) {
                _nasConnectionStatus.value = emptyMap()
                previousNasConnection = emptyMap()
                return@launch
            }
            // 并发探测，避免某个音源网络超时拖住整个列表
            val probes = snapshot.map { source ->
                async(Dispatchers.IO) {
                    val connected = runCatching {
                        // 轻量探测：飞牛只发 /initialization/state、在线源只发 ping.view。
                        // 旧实现走 listDir 会让飞牛翻页拉完整个曲库、在线源分页拉全库，
                        // 每次进音乐列表都要几秒~几十秒，这是「连接很慢」的根因。
                        pingNas(source.id)
                        true
                    }.getOrDefault(false)
                    source to connected
                }
            }
            val results = probes.awaitAll()
            val status = results.associate { (source, connected) -> source.id to connected }
            _nasConnectionStatus.value = status

            // 只处理状态翻转，避免重复清理/重扫
            val prev = previousNasConnection
            for ((source, connected) in results) {
                // 首次探测（prev 中无记录）只建立基线，不进入删除/重扫分支：
                // 冷启动或新加源时网络常未就绪，若此时探测失败就删库会造成误删。
                if (!prev.containsKey(source.id)) continue
                val wasConnected = prev[source.id] == true
                if (wasConnected && !connected) {
                    // 刚刚断开：静默清空该音源曲库，不提示
                    container.nasRepository.clearSongsFor(source.id)
                    container.playbackController.removeBySourceId(source.id)
                    FnosSession.remove(source.id)
                } else if (!wasConnected && connected) {
                    // 重新连上：静默重新扫描该音源恢复列表，不提示
                    runCatching { container.nasScanner.scan(source) { } }
                }
            }
            previousNasConnection = status
        }
    }

    /** 某音源当前是否连通；未探测过时默认不显示，避免断网仍展示旧列表。 */
    fun isNasConnected(sourceId: String): Boolean =
        _nasConnectionStatus.value[sourceId] == true
}

class PlayerViewModel(app: Application) : AndroidViewModel(app) {
    private val container = AppContainer.get(app)
    val state: StateFlow<PlaybackUiState> = container.playbackController.state
    /** 歌词同步专用位置（100ms 精度），只驱动歌词高亮/滚动，不触发全页重组。 */
    val lyricsPositionMs: StateFlow<Long> = container.playbackController.lyricsPositionMs
    val settingsState: StateFlow<SettingsState> = container.settings.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsState())

    private val _lyrics = MutableStateFlow<Lyrics?>(null)
    val lyrics: StateFlow<Lyrics?> = _lyrics.asStateFlow()

    private val _audioTags = MutableStateFlow<AudioTags?>(null)
    val audioTags: StateFlow<AudioTags?> = _audioTags.asStateFlow()

    private val _sleepRemainingMs = MutableStateFlow(0L)
    val sleepRemainingMs: StateFlow<Long> = _sleepRemainingMs.asStateFlow()

    private val _message = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val message: SharedFlow<String> = _message.asSharedFlow()

    private val _lyricCandidates = MutableStateFlow<List<LyricCandidate>>(emptyList())
    val lyricCandidates: StateFlow<List<LyricCandidate>> = _lyricCandidates.asStateFlow()
    private val _lyricsBusy = MutableStateFlow(false)
    val lyricsBusy: StateFlow<Boolean> = _lyricsBusy.asStateFlow()
    private val _lyricsVersion = MutableStateFlow(0)
    private val autoFetchAttempted = mutableSetOf<String>()
    private val lyricsInFlight = mutableSetOf<String>()

    /** songId -> 本地封面 URI；下载完成后立即生效，无需重新扫描媒体库。 */
    private val _coverOverrides = MutableStateFlow<Map<String, String>>(emptyMap())
    val coverOverrides: StateFlow<Map<String, String>> = _coverOverrides.asStateFlow()
    private val coverAttempted = mutableSetOf<String>()
    private val coverInFlight = mutableSetOf<String>()

    private var sleepJob: Job? = null
    // 网络曲目切歌时延后加载的附加信息任务（歌词/封面/标签），新切歌时取消上一首的
    private var extrasJob: Job? = null

    init {
        viewModelScope.launch {
            combine(
                state.map { it.currentSong }.distinctUntilChangedBy { it?.id },
                settingsState.map { it.lyricsOffsetMs }.distinctUntilChangedBy { it },
                _lyricsVersion
            ) { song, offset, _ -> song to offset }
                .collect { (song, offset) ->
                    // 歌词/封面即时加载：本地歌词文件与已缓存封面都是磁盘读取，不抢带宽，
                    // 必须立刻显示，否则切歌后歌词/封面要等好几秒才出现。
                    loadExtras(song, offset)
                    // 网络曲目的在线匹配（搜索/下载）才延后，给音频首块让路；本地曲目即时。
                    extrasJob?.cancel()
                    if (song?.isNas == true) {
                        extrasJob = viewModelScope.launch {
                            delay(600)
                            maybeFetchCover(song)
                            maybeAutoFetch(song)
                        }
                    } else {
                        maybeFetchCover(song)
                        maybeAutoFetch(song)
                    }
                }
        }
    }

    private suspend fun loadExtras(song: Song?, offset: Long) = withContext(Dispatchers.IO) {
        if (song == null) {
            _lyrics.value = null
            _audioTags.value = null
            return@withContext
        }
        // 重新取一次索引，确保刚下载的 lyricsUri 立即生效
        val current = container.musicRepository.getById(song.id) ?: song
        // 网络曲目不读内嵌标签（那要发 Range 请求抢带宽、拖慢切歌），
        // 只用同名 .lrc / 已下载的歌词文件；内嵌歌词由后续 extrasJob 补。
        val tags = if (current.isNas) null else runCatching { readTags(current) }.getOrNull()
        _audioTags.value = tags
        _lyrics.value = runCatching {
            container.lyricsLoader.load(current, tags?.embeddedLyrics, offset)
        }.getOrNull()
    }

    private fun readTags(song: Song): AudioTags {
        if (!song.isNas) {
            return TagReader.read(
                ContentRandomReader(getApplication<Application>(), Uri.parse(song.uri))
            )
        }
        val (sourceId, path) = parseNasUri(song.uri) ?: return AudioTags()
        val browser = container.nasRepository.browserFor(sourceId)
        val access = browser.open(path)
        try {
            return TagReader.read(NasRandomAccessReader(access, song.sizeBytes))
        } finally {
            runCatching { access.close() }
            runCatching { browser.close() }
        }
    }

    fun playSongs(songs: List<Song>, startIndex: Int = 0) = container.playbackController.playSongs(songs, startIndex)
    fun playSong(song: Song) = container.playbackController.playSong(song)
    fun addToQueue(songs: List<Song>) = container.playbackController.addToQueue(songs)
    /** 「下一首播放」：在当前项之后插入，而不是追加到队尾（内核组需实现 PlaybackController.playNext）。 */
    fun playNext(songs: List<Song>) = container.playbackController.playNext(songs)
    fun playPause() = container.playbackController.playPause()
    fun next() = container.playbackController.next()
    fun previous() = container.playbackController.previous()
    fun seekTo(ms: Long) = container.playbackController.seekTo(ms)
    fun cycleRepeat() = container.playbackController.cycleRepeatMode()
    fun cyclePlayMode() = container.playbackController.cyclePlayMode()
    /** 竖屏模式键专用：四态轮换（顺序→单曲→列表→随机），横屏仍用三态 cyclePlayMode。 */
    fun cyclePlayModeWithShuffle() = container.playbackController.cyclePlayModeWithShuffle()
    fun toggleShuffle() = container.playbackController.toggleShuffle()
    /** 播放模式菜单直接点选某一项：一次设定循环模式与随机，避免语义冲突。 */
    fun setPlayMode(repeatMode: Int, shuffle: Boolean) =
        container.playbackController.setPlayMode(repeatMode, shuffle)
    /** 音量：设定绝对档位 / 相对增减，底层读写系统 STREAM_MUSIC。 */
    fun setVolume(index: Int) = container.playbackController.setVolume(index)
    fun adjustVolume(delta: Int) = container.playbackController.adjustVolume(delta)
    fun retry() = container.playbackController.retry()
    fun clearError() = container.playbackController.clearError()

    // ---------- 在线封面 ----------
    private fun setCover(songId: String, uri: String) {
        _coverOverrides.value = _coverOverrides.value + (songId to uri)
    }

    /** 播放时自动补齐封面：本地缓存缺失就后台下载落盘；失败静默，播放页显示动态占位。
     *  在线曲目虽带网络 artworkUri，但那不是本地文件，离线显示不出来，同样要落盘。 */
    private fun maybeFetchCover(song: Song?) {
        if (song == null || !settingsState.value.autoDownloadCover) return
        container.coverFetcher.cached(song.id)?.let {
            setCover(song.id, it)
            return
        }
        // 已有本地封面文件的跳过；网络地址（http）不算本地封面，继续落盘。
        val art = song.artworkUri
        if (art != null && !art.startsWith("http") && art.isNotBlank()) return
        if (!coverAttempted.add(song.id) || !coverInFlight.add(song.id)) return
        viewModelScope.launch {
            var ok = false
            try {
                // 在线曲目优先用自带封面地址直下（省一次图片搜索），失败再双源匹配。
                val onlineUrl = art?.takeIf { it.startsWith("http") }
                val uri = (if (onlineUrl != null) {
                    runCatching { container.coverFetcher.fetchFromUrl(song, onlineUrl) }.getOrNull()
                } else null) ?: runCatching { container.coverFetcher.fetch(song) }.getOrNull()
                if (uri != null) {
                    container.musicRepository.setArtworkUri(song.id, uri)
                    setCover(song.id, uri)
                    ok = true
                }
            } finally {
                coverInFlight.remove(song.id)
                // 失败不标记为已尝试，下次播放这首歌时可自动重试。
                if (!ok) coverAttempted.remove(song.id)
            }
        }
    }

    /** 菜单里的「重新匹配封面」：忽略缓存重新下载。 */
    fun refreshCover(song: Song) {
        viewModelScope.launch {
            container.coverFetcher.forget(song.id)
            coverAttempted.remove(song.id)
            val uri = runCatching { container.coverFetcher.fetch(song, force = true) }.getOrNull()
            if (uri != null) {
                container.musicRepository.setArtworkUri(song.id, uri)
                setCover(song.id, uri)
                _message.emit("封面已更新")
            } else {
                container.musicRepository.setArtworkUri(song.id, null)
                _coverOverrides.value = _coverOverrides.value - song.id
                _message.emit("没有找到匹配的封面，将显示动态背景")
            }
        }
    }

    // ---------- 在线歌词 ----------
    private fun maybeAutoFetch(song: Song?) {
        if (song == null || _lyrics.value != null) return
        if (!settingsState.value.autoDownloadLyrics) return
        if (!autoFetchAttempted.add(song.id)) return
        viewModelScope.launch {
            val ok = downloadBest(song, silent = true)
            // 失败不标记为已尝试，下次播放这首歌时可自动重试。
            if (!ok) autoFetchAttempted.remove(song.id)
        }
    }

    /** 手动下载：列出候选供用户挑选。 */
    fun searchLyrics(song: Song) {
        viewModelScope.launch {
            _lyricsBusy.value = true
            val list = runCatching { searchCandidates(song) }
                .getOrElse {
                    _message.emit("歌词搜索失败：${friendlyError(it)}")
                    _lyricsBusy.value = false
                    return@launch
                }
            _lyricCandidates.value = list
            _lyricsBusy.value = false
            if (list.isEmpty()) _message.emit("没有找到歌词，可换歌词源或检查网络")
        }
    }

    fun dismissLyricsCandidates() { _lyricCandidates.value = emptyList() }

    fun autoDownloadLyrics(song: Song) {
        viewModelScope.launch { downloadBest(song, silent = false) }
    }

    fun selectLyrics(song: Song, candidate: LyricCandidate) {
        viewModelScope.launch { applyCandidate(song, candidate, silent = false) }
    }

    fun clearLyrics(song: Song) {
        viewModelScope.launch {
            container.lyricsStore.delete(song.id)
            container.musicRepository.setLyricsUri(song.id, null)
            autoFetchAttempted.remove(song.id)
            _lyricsVersion.value++
            _message.emit("已删除下载的歌词")
        }
    }

    private suspend fun searchCandidates(song: Song): List<LyricCandidate> =
        container.lyricsFetcher.search(
            song.title,
            song.artist,
            (song.durationMs / 1000L).toInt(),
            LyricsSource.fromKey(settingsState.value.lyricsSource)
        )

    /** 自动下载走竞速搜索：拿到足够匹配就返回，慢源不再拖时间。 */
    private suspend fun fastCandidates(song: Song): List<LyricCandidate> =
        container.lyricsFetcher.searchFast(
            song.title,
            song.artist,
            (song.durationMs / 1000L).toInt(),
            LyricsSource.fromKey(settingsState.value.lyricsSource)
        )

    /** @return 是否成功保存歌词，供自动下载失败后清除 attempted 标记以便重试。 */
    private suspend fun downloadBest(song: Song, silent: Boolean): Boolean {
        if (!lyricsInFlight.add(song.id)) return false
        _lyricsBusy.value = true
        try {
            // 歌词源选项真正生效：选「搜索下载源 / 自动」时才走服务四音源同一 token 的
            // /api/lyric/<token>；显式选 LRCLIB / 网易云时直接走指定第三方源。
            // 服务端四个音源（咪咕 / 网易云 / 酷我 / QQ）的每条结果都有独立 token，
            // 因此歌词覆盖与搜索结果里的四路音源完全一致。
            val preferred = LyricsSource.fromKey(settingsState.value.lyricsSource)
            val useServiceSource = preferred == LyricsSource.SERVICE
            val token = if (useServiceSource) withContext(Dispatchers.IO) {
                container.serviceLyricRegistry.tokenFor(song)
                    .ifBlank { container.musicDlServiceApi.tokenOf(song.uri) }
                    .ifBlank { container.musicDlServiceApi.tokenOf(song.artworkUri.orEmpty()) }
            } else ""
            val serviceLyric = if (token.isBlank()) "" else runCatching {
                withContext(Dispatchers.IO) { container.musicDlServiceApi.lyricForToken(token) }
            }.getOrDefault("")
            if (serviceLyric.isNotBlank()) {
                container.serviceLyricRegistry.remember(song.id, token)
                val uri = container.lyricsStore.save(song.id, serviceLyric)
                container.musicRepository.setLyricsUri(song.id, uri)
                autoFetchAttempted.add(song.id)
                _lyricCandidates.value = emptyList()
                _lyricsVersion.value++
                if (!silent) _message.emit("歌词已保存（搜索音源同一条歌词）")
                downloadServiceCover(song, token, respectSetting = silent)
                return true
            }
            val list = runCatching { fastCandidates(song) }
                .getOrElse {
                    if (!silent) _message.emit("歌词下载失败：${friendlyError(it)}")
                    return false
                }
            // 按匹配分从高到低逐个尝试，取第一个真正能拿到歌词的候选。
            // 修复：匹配分最高的网易云候选常无歌词（翻唱/伴奏/Jay 版），旧逻辑只取 best 一个就误判失败。
            val resolved = container.lyricsFetcher.fetchBestAvailable(
                list, song.title, song.artist, (song.durationMs / 1000L).toInt()
            )
            if (resolved == null) {
                if (!silent) _message.emit("没有找到可用歌词，可手动选择其它结果或换歌词源")
                return false
            }
            return applyCandidate(song, resolved.first, silent, readyText = resolved.second)
        } finally {
            _lyricsBusy.value = false
            lyricsInFlight.remove(song.id)
        }
    }

    /** @return 是否成功保存歌词。readyText 为 fetchBestAvailable 已取回的歌词，避免重复网络请求。 */
    private suspend fun applyCandidate(
        song: Song,
        candidate: LyricCandidate,
        silent: Boolean,
        readyText: String? = null
    ): Boolean {
        val text = if (!readyText.isNullOrBlank()) readyText else runCatching {
            container.lyricsFetcher.fetch(candidate)
        }.getOrElse {
            if (!silent) _message.emit("歌词获取失败：${friendlyError(it)}")
            return false
        }
        if (text.isNullOrBlank()) {
            if (!silent) _message.emit("该结果没有可用歌词")
            return false
        }
        val uri = container.lyricsStore.save(song.id, text)
        container.musicRepository.setLyricsUri(song.id, uri)
        autoFetchAttempted.add(song.id)
        _lyricCandidates.value = emptyList()
        _lyricsVersion.value++
        if (!silent) _message.emit("歌词已保存：${candidate.title}")
        // 歌词落盘后顺带把封面也存下来：用户主动下载时不受「自动下载封面」开关限制，
        // 后台自动下载则遵循开关；封面失败完全静默，不影响歌词已经保存成功。
        downloadCoverAlongside(song, candidate, respectSetting = silent)
        return true
    }

    /** 服务音源歌词落盘后，顺带取同一 token 的 /api/cover/<token> 保存封面。 */
    private fun downloadServiceCover(song: Song, token: String, respectSetting: Boolean) {
        if (respectSetting && !settingsState.value.autoDownloadCover) return
        if (token.isBlank() || container.coverFetcher.cached(song.id) != null) return
        viewModelScope.launch {
            val url = container.musicDlServiceApi.coverUrl(token)
            val uri = runCatching { container.coverFetcher.fetchFromUrl(song, url) }.getOrNull()
            if (uri != null) {
                container.musicRepository.setArtworkUri(song.id, uri)
                setCover(song.id, uri)
            }
        }
    }

    /**
     * 下载歌词时同步保存封面。
     * - 已有本地封面缓存：直接复用，不重复走网络；
     * - 候选自带专辑图（网易云）：直接下载该地址，少一次搜索且匹配更准；
     * - 没有地址：回退到封面双源匹配，并强制重试绕过失败冷却。
     */
    private fun downloadCoverAlongside(song: Song, candidate: LyricCandidate, respectSetting: Boolean) {
        if (respectSetting && !settingsState.value.autoDownloadCover) return
        container.coverFetcher.cached(song.id)?.let {
            setCover(song.id, it)
            return
        }
        viewModelScope.launch {
            val direct = candidate.coverUrl.takeIf { it.isNotBlank() }
                ?.let { runCatching { container.coverFetcher.fetchFromUrl(song, it) }.getOrNull() }
            val uri = direct ?: runCatching { container.coverFetcher.fetch(song, force = true) }.getOrNull()
            if (uri != null) {
                container.musicRepository.setArtworkUri(song.id, uri)
                setCover(song.id, uri)
                if (!respectSetting) _message.emit("封面已随歌词一起保存")
            }
        }
    }

    fun adjustLyricsOffset(deltaMs: Long) {
        viewModelScope.launch {
            val next = settingsState.value.lyricsOffsetMs + deltaMs
            container.settings.setLyricsOffset(next)
            loadExtras(state.value.currentSong, next)
        }
    }

    fun toggleFavorite(song: Song) {
        viewModelScope.launch {
            val favorite = runCatching { container.musicRepository.toggleFavorite(song.id) }
                .getOrElse { _message.emit("操作失败：${friendlyError(it)}"); return@launch }
            // song 来自 state.currentSong 快照，不主动重读的话心形图标会一直保持旧状态，
            // 只有切歌/重启后才"突然变对"。这里写库后立刻刷新当前曲目与队列。
            container.playbackController.reloadCurrentSong()
            _message.emit(if (favorite) "已加入收藏" else "已取消收藏")
        }
    }

    fun cacheCurrentSong() {
        val song = state.value.currentSong ?: return
        viewModelScope.launch {
            if (!song.isNas) {
                _message.emit("本地歌曲无需缓存")
                return@launch
            }
            val ok = runCatching { container.nasCache.cacheSong(song) }
                .getOrElse { _message.emit("缓存失败：${friendlyError(it)}"); return@launch }
            _message.emit(if (ok) "已缓存当前歌曲，断网可继续播放" else "缓存失败")
        }
    }

    fun cacheQueue() {
        viewModelScope.launch {
            val count = runCatching { container.nasCache.cachePlaylist(state.value.queue) }
                .getOrElse { _message.emit("缓存失败：${friendlyError(it)}"); return@launch }
            _message.emit("已缓存 $count 首歌曲")
        }
    }

    fun startSleepTimer(minutes: Int) {
        sleepJob?.cancel()
        if (minutes <= 0) {
            _sleepRemainingMs.value = 0L
            return
        }
        sleepJob = viewModelScope.launch {
            var remaining = minutes * 60_000L
            while (remaining > 0) {
                _sleepRemainingMs.value = remaining
                delay(1000L)
                remaining -= 1000L
            }
            _sleepRemainingMs.value = 0L
            // playPause() 是 toggle 语义：播放中→暂停，暂停中→播放。若倒计时内用户
            // 已手动暂停，到点直接 toggle 会反过来「开始播放」。这里用 state 的
            // isPlaying 先判定：只有确实在播放时才切换（此时切换即暂停），已暂停则
            // 什么都不做，从而保证「到点只暂停、绝不开始播放」。
            // 注：PlaybackController 未对外暴露 pause() 或 MediaController，state
            // 是本类唯一可用的播放状态来源，故采用该守卫方式。
            if (state.value.isPlaying) {
                container.playbackController.playPause()
                _message.emit("睡眠定时器结束，已暂停播放")
            } else {
                // 已暂停/未播放时不做任何操作，文案也不要谎报"已暂停"
                _message.emit("睡眠定时器结束")
            }
        }
    }

    fun cancelSleepTimer() {
        sleepJob?.cancel()
        sleepJob = null
        _sleepRemainingMs.value = 0L
    }
}
