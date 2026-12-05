package com.nasmusic.player.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nasmusic.player.core.AppContainer
import com.nasmusic.player.core.DedupeEngine
import com.nasmusic.player.core.DedupePair
import com.nasmusic.player.core.DedupeProgress
import com.nasmusic.player.core.DedupeSettings
import com.nasmusic.player.core.DuplicateGroup
import com.nasmusic.player.core.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 「音乐去重」页面状态。
 *
 * 设计对齐独立去重项目的 Scanner：分析在后台协程跑、分批把配对交给 UI（边算边出）、
 * 随时可停止、阈值只重新分组不重新分析。可限定扫描文件夹（本地目录 + NAS / 飞牛 /
 * WebDAV 共享目录）。删除动作调用 MainViewModel.deleteSongsBatch，真删源文件。
 */
/** 曲库中可供限定扫描的文件夹。 */
data class FolderOption(
    val key: String,
    val label: String,
    val path: String,
    val sourceLabels: List<String>,
    val count: Int
)

class DedupeViewModel(app: Application) : AndroidViewModel(app) {
    private val container = AppContainer.get(app)
    private val prefs = app.getSharedPreferences("nasmusic_dedupe", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(
        DedupeSettings(threshold = prefs.getFloat("threshold", 0.56f))
    )
    val settings: StateFlow<DedupeSettings> = _settings.asStateFlow()

    private val _progress = MutableStateFlow(DedupeProgress())
    val progress: StateFlow<DedupeProgress> = _progress.asStateFlow()

    private val _groups = MutableStateFlow<List<DuplicateGroup>>(emptyList())
    val groups: StateFlow<List<DuplicateGroup>> = _groups.asStateFlow()

    private val _ignored = MutableStateFlow(
        prefs.getStringSet("ignored", emptySet())?.toSet() ?: emptySet()
    )
    val ignored: StateFlow<Set<String>> = _ignored.asStateFlow()

    private val _selected = MutableStateFlow<Set<String>>(emptySet())
    val selected: StateFlow<Set<String>> = _selected.asStateFlow()

    /** null = 全部曲库；否则只分析该文件夹内的音乐。 */
    private val _folderScope = MutableStateFlow<String?>(prefs.getString("folder_scope", null))
    val folderScope: StateFlow<String?> = _folderScope.asStateFlow()

    /** 来源范围：all = 本地+网络一起；local = 只本地；network = 只网络音源。 */
    private val _sourceScope = MutableStateFlow(prefs.getString("source_scope", "all") ?: "all")
    val sourceScope: StateFlow<String> = _sourceScope.asStateFlow()

    /** 全曲库本地 / 网络数量，供扫描范围选择显示。 */
    private val _libraryComposition = MutableStateFlow(0 to 0)
    val libraryComposition: StateFlow<Pair<Int, Int>> = _libraryComposition.asStateFlow()

    private val _folderOptions = MutableStateFlow<List<FolderOption>>(emptyList())
    val folderOptions: StateFlow<List<FolderOption>> = _folderOptions.asStateFlow()

    private val _scopeSize = MutableStateFlow(0)
    val scopeSize: StateFlow<Int> = _scopeSize.asStateFlow()

    /** 扫描范围内本地 / 网络歌曲数量，让用户确认是跨来源合并查重。 */
    private val _scopeComposition = MutableStateFlow(0 to 0)
    val scopeComposition: StateFlow<Pair<Int, Int>> = _scopeComposition.asStateFlow()

    private val _message = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val message: SharedFlow<String> = _message.asSharedFlow()

    private val lock = Any()
    private var songs: List<Song> = emptyList()
    private val pairs = ArrayList<DedupePair>()
    @Volatile
    private var stopFlag = false
    private var job: Job? = null

    init {
        start()
    }

    fun start(folder: String? = _folderScope.value) {
        if (_progress.value.running) return
        job?.cancel()
        stopFlag = false
        job = viewModelScope.launch {
            _progress.value = DedupeProgress(
                running = true, phase = "analyzing", message = "正在读取曲库…"
            )
            val all = runCatching {
                withContext(Dispatchers.IO) { container.musicRepository.allSongs.first() }
            }.getOrElse {
                _progress.value = DedupeProgress(
                    phase = "error", message = "读取曲库失败：${it.message.orEmpty()}"
                )
                return@launch
            }
            _folderOptions.value = buildFolderOptions(all)
            val localCount = all.count { it.sourceType == com.nasmusic.player.core.SourceType.LOCAL }
            _libraryComposition.value = localCount to (all.size - localCount)
            // 先按来源范围（本地 / 网络 / 全部）筛，再叠加文件夹范围
            val bySource = when (_sourceScope.value) {
                "local" -> all.filter { it.sourceType == com.nasmusic.player.core.SourceType.LOCAL }
                "network" -> all.filter { it.sourceType != com.nasmusic.player.core.SourceType.LOCAL }
                else -> all
            }
            val snapshot = folder?.let { f -> bySource.filter { folderKey(it) == f } } ?: bySource
            _scopeSize.value = snapshot.size
            _scopeComposition.value = snapshot.count { it.sourceType == com.nasmusic.player.core.SourceType.LOCAL } to
                snapshot.count { it.sourceType != com.nasmusic.player.core.SourceType.LOCAL }
            songs = snapshot
            synchronized(lock) { pairs.clear() }
            _groups.value = emptyList()
            _selected.value = emptySet()

            if (snapshot.size < 2) {
                _progress.value = DedupeProgress(
                    phase = "done", done = snapshot.size, total = snapshot.size,
                    message = "曲库不足 2 首，无需去重"
                )
                return@launch
            }

            val cfg = _settings.value
            withContext(Dispatchers.Default) {
                DedupeEngine.analyze(
                    songs = snapshot,
                    cfg = cfg,
                    onProgress = { done, total, found ->
                        _progress.value = _progress.value.copy(
                            phase = "matching", done = done, total = total, pairsFound = found,
                            message = "比对中 $done/$total，已找到 $found 对相似"
                        )
                    },
                    onPairs = { batch ->
                        synchronized(lock) { pairs.addAll(batch) }
                        regroup()
                    },
                    shouldStop = { stopFlag || !isActive }
                )
            }
            regroup()
            val stopped = stopFlag
            val found = _groups.value.size
            _progress.value = _progress.value.copy(
                running = false,
                phase = if (stopped) "cancelled" else "done",
                done = snapshot.size,
                total = snapshot.size,
                message = when {
                    stopped -> "已停止，当前找到 $found 组重复"
                    found == 0 -> "分析完成：${songs.size} 首歌曲，未发现重复"
                    else -> "分析完成：${songs.size} 首歌曲，发现 $found 组重复"
                }
            )
        }
    }

    fun stop() {
        if (_progress.value.running) {
            stopFlag = true
            _progress.value = _progress.value.copy(message = "正在停止…")
        }
    }

    /** 文件夹来源：优先用 Song.folder，缺失时用 uri 的父目录，保证本地与网络源都能分组。 */
    private fun folderKey(s: Song): String = s.folder.ifBlank {
        s.uri.substringBeforeLast('/', "")
    }

    private fun buildFolderOptions(all: List<Song>): List<FolderOption> =
        all.groupBy { folderKey(it) }
            .filter { (key, _) -> key.isNotBlank() }
            .map { (key, list) ->
                FolderOption(
                    key = key,
                    label = key.substringAfterLast('/').substringAfterLast(92.toChar()).ifBlank { key },
                    path = key,
                    sourceLabels = list.map { it.sourceLabel }.distinct(),
                    count = list.size
                )
            }
            .sortedByDescending { it.count }

    /** 切换扫描文件夹并立即重新分析；null = 回到全部曲库。 */
    fun setFolder(folder: String?) {
        _folderScope.value = folder
        if (folder == null) prefs.edit().remove("folder_scope").apply()
        else prefs.edit().putString("folder_scope", folder).apply()
        job?.cancel()
        stopFlag = true
        _progress.value = _progress.value.copy(running = false)
        start(folder)
    }

    /** 切换来源范围（全部 / 本地 / 网络）并立即重新分析。 */
    fun setSourceScope(scope: String) {
        val v = if (scope in setOf("local", "network")) scope else "all"
        _sourceScope.value = v
        prefs.edit().putString("source_scope", v).apply()
        job?.cancel()
        stopFlag = true
        _progress.value = _progress.value.copy(running = false)
        start(_folderScope.value)
    }

    /** 相似率下限即时生效：配对已按更宽的 ceiling 存着，只重新分组。 */
    fun setThreshold(value: Float) {
        val v = value.coerceIn(0.35f, 0.95f)
        _settings.value = _settings.value.copy(threshold = v)
        prefs.edit().putFloat("threshold", v).apply()
        regroup()
    }

    private fun regroup() {
        val snapshot = songs
        if (snapshot.isEmpty()) return
        val allPairs = synchronized(lock) { pairs.toList() }
        val gs = DedupeEngine.buildGroups(snapshot, allPairs, _settings.value.threshold)
        val ignoredSet = _ignored.value
        _groups.value = gs.filterNot { ignoredSet.contains(it.id) }
        // 重新分组后默认按「音质最差」口径选中：每组只保留音质分最高的一首，
        // 其余较差副本全部选中，用户点底部「确定删除」前可在清单里逐首核对。
        // 用户手动取消的项在下一次重分组时重置。
        _selected.value = _groups.value.flatMap { g ->
            val best = g.items.maxByOrNull { DedupeEngine.qualityScore(it.song) }?.song?.id
            g.items.filter { it.song.id != best }.map { it.song.id }
        }.toSet()
    }

    fun toggleSelected(id: String) {
        _selected.value = _selected.value.toMutableSet().apply {
            if (!add(id)) remove(id)
        }
    }

    fun selectAllNonKeepers() {
        _selected.value = _groups.value.flatMap { g -> g.items.drop(1).map { it.song.id } }.toSet()
    }

    fun clearSelection() { _selected.value = emptySet() }

    /**
     * 一键「按音质选差」：每组只保留音质分最高的一首，其余（音质较差的副本）全部选中。
     * 与 keeper 排序同口径，配合结果页每首歌的音质标签，可直接核对要删的是不是自己想要的。
     */
    fun selectWorstQuality() {
        val ids = _groups.value.flatMap { g ->
            val best = g.items.maxByOrNull { DedupeEngine.qualityScore(it.song) }?.song?.id
            g.items.filter { it.song.id != best }.map { it.song.id }
        }.toSet()
        _selected.value = ids
        viewModelScope.launch {
            _message.emit("已按音质选中 ${ids.size} 首较差副本，每组保留音质最好的一首")
        }
    }

    fun ignoreGroup(id: String) {
        val next = _ignored.value + id
        _ignored.value = next
        prefs.edit().putStringSet("ignored", next).apply()
        _groups.value = _groups.value.filterNot { it.id == id }
        _selected.value = _selected.value.filter { id2 ->
            _groups.value.any { g -> g.items.any { it.song.id == id2 } }
        }.toSet()
        viewModelScope.launch { _message.emit("已忽略该组，可在右上角恢复") }
    }

    fun restoreIgnored() {
        _ignored.value = emptySet()
        prefs.edit().remove("ignored").apply()
        start()
    }

    /** 次要动作：仅从本应用曲库索引移除，不删除磁盘/服务器文件；重新扫描可恢复。 */
    fun removeSelectedFromLibrary(onDone: () -> Unit = {}) {
        val ids = _selected.value.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                ids.forEach { container.musicRepository.removeFromIndex(it) }
            }
            _selected.value = emptySet()
            _message.emit("已移出曲库 ${ids.size} 首（文件未删除，重新扫描可恢复）")
            onDone()
            start()
        }
    }

    /** 单曲彻底删除后刷新（真实删除由 MainViewModel 负责，需系统确认）。 */
    fun refreshAfterDelete() { start() }

    fun emit(msg: String) { viewModelScope.launch { _message.emit(msg) } }
}
