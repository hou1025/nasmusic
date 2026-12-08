package com.nasmusic.player.data

import com.nasmusic.player.core.Song
import com.nasmusic.player.core.suspendCatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 曲库元信息批量预下载：扫描入库后把缺歌词/缺封面的歌曲在后台补齐，
 * 这样播放时直接读本地文件，不再等网络，切歌响应更快。
 *
 * 三条保护，避免预下载本身变成新的卡顿源：
 * 1. 串行处理，每首之间留间隔，不并发轰炸歌词/封面服务；
 * 2. shouldYield 回调：正在播放且缓冲不足时暂停，把带宽让给音频；
 * 3. 已有歌词/封面的歌曲直接跳过，绝不重复下载。
 */
class MetadataPrefetcher(
    private val scope: CoroutineScope,
    private val musicRepository: MusicRepository,
    private val lyricsFetcher: LyricsFetcher,
    private val lyricsStore: LyricsStore,
    private val coverFetcher: CoverFetcher,
    private val onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
) {
    private var job: Job? = null

    fun isRunning(): Boolean = job?.isActive == true

    fun cancel() {
        job?.cancel()
        job = null
    }

    /**
     * @param shouldYield 返回 false 时暂停下载（例如音频缓冲不足），用于给播放让路
     */
    fun start(
        enableLyrics: Boolean,
        enableCover: Boolean,
        shouldYield: () -> Boolean = { true },
        onSongDone: (Song) -> Unit = {},
        /** true=启动时重试此前失败的曲目（忽略封面失败冷却），让老曲库也能补齐。 */
        forceRetryFailed: Boolean = false,
        /** 单次最多补齐多少首；0=不限。启动时限量避免全库下载耗电，扫描后仍全量。 */
        maxItems: Int = 0
    ) {
        if (!enableLyrics && !enableCover) return
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            val all = runCatching { musicRepository.allSongs.first() }.getOrDefault(emptyList())
            // 需要补齐的条件：
            // - 歌词：本地歌词文件缺失；
            // - 封面：本地封面缓存缺失；在线曲目即使有网络 artworkUri 也算缺失（它不是本地文件，列表离线时显示不出来）。
            val needsCover = { song: Song -> coverFetcher.cached(song.id) == null }
            val pending = all.filter { song ->
                (enableLyrics && song.lyricsUri.isNullOrBlank()) ||
                    (enableCover && needsCover(song))
            }
            // 启动时限量补齐，避免大曲库一次性全量下载；每次启动接着补下一批。
            val batch = if (maxItems > 0) pending.take(maxItems) else pending
            val total = batch.size
            if (total == 0) return@launch
            onProgress(0, total)
            for ((index, song) in batch.withIndex()) {
                if (!isActive) break
                // 给播放让路：缓冲不足时等待，不抢音频带宽
                while (isActive && !shouldYield()) delay(500)
                if (!isActive) break

                val wasLyrics = song.lyricsUri.isNullOrBlank()
                val wasCover = coverFetcher.cached(song.id) == null

                if (enableLyrics && wasLyrics) prefetchLyrics(song)
                if (enableCover && wasCover) prefetchCover(song, forceRetryFailed)

                onSongDone(song)
                onProgress(index + 1, total)
                // 显式让出调度，避免整批任务占满单线程调度器
                delay(120)
            }
            onProgress(total, total)
        }
    }

    /** 与播放页自动下载同一套逻辑：竞速搜索 → 最佳匹配 → 落盘 → 写库。失败静默。
     *  网易云候选若二次取词失败，回退到其它已带歌词的候选，避免"明明搜到了却没保存"。 */
    private suspend fun prefetchLyrics(song: Song) = withContext(Dispatchers.IO) {
        val durationSec = (song.durationMs / 1000L).toInt()
        val candidates = suspendCatching {
            lyricsFetcher.searchFast(song.title, song.artist, durationSec, LyricsSource.AUTO)
        }.getOrNull().orEmpty()
        if (candidates.isEmpty()) return@withContext
        // 达标候选优先；其中自带歌词的（LRCLIB / 已预取的网易云）排最前，落盘零网络；
        // 需要二次取词的网易云候选放后面。最多试前 3 个，避免无谓请求。
        val qualified = lyricsFetcher.bestMatch(candidates, song.title, song.artist, durationSec)
        val ranked = candidates
            .filter { qualified == null || it.key == qualified.key ||
                lyricsFetcher.bestMatch(listOf(it), song.title, song.artist, durationSec) != null }
            .sortedByDescending { it.lrc?.isNotBlank() == true }
            .take(3)
        for (candidate in ranked) {
            val ready = suspendCatching { lyricsFetcher.prefetch(listOf(candidate)).firstOrNull() ?: candidate }
                .getOrDefault(candidate)
            val text = runCatching { lyricsFetcher.fetch(ready) }.getOrNull()
            if (text.isNullOrBlank()) continue
            val uri = lyricsStore.save(song.id, text)
            musicRepository.setLyricsUri(song.id, uri)
            return@withContext
        }
    }

    /** 封面：先查缓存（跳过已有），再落盘并回填数据库。失败静默。 */
    private suspend fun prefetchCover(song: Song, force: Boolean = false) = withContext(Dispatchers.IO) {
        if (coverFetcher.cached(song.id) != null) return@withContext
        // 在线曲目自带网络封面地址：直接下载落盘（离线也能显示），省一次图片搜索往返；
        // 失败再回退到双源匹配。本地曲目没有网络地址，直接双源匹配。
        val onlineUri = song.artworkUri?.takeIf { it.startsWith("http") }
        val uri = if (onlineUri != null) {
            suspendCatching { coverFetcher.fetchFromUrl(song, onlineUri) }.getOrNull()
                ?: suspendCatching { coverFetcher.fetch(song, force = true) }.getOrNull()
        } else {
            suspendCatching { coverFetcher.fetch(song, force = force) }.getOrNull()
        } ?: return@withContext
        musicRepository.setArtworkUri(song.id, uri)
    }
}
