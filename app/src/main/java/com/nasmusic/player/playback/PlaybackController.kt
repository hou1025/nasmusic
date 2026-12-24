@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nasmusic.player.playback

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.nasmusic.player.core.Song
import com.nasmusic.player.core.toMediaItem
import com.nasmusic.player.data.MusicRepository
import com.nasmusic.player.data.NasCacheManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PlaybackUiState(
    val connected: Boolean = false,
    val isPlaying: Boolean = false,
    val currentSong: Song? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val shuffle: Boolean = false,
    // 系统媒体音量档位：播放器没有可靠的音量变化回调，由 250ms 心跳顺带读取，
    // 这样用户按硬件音量键后 UI 也会同步，音量浮层与系统始终一致。
    val volume: Int = 0,
    val maxVolume: Int = 15,
    val buffering: Boolean = false,
    val error: String? = null,
    val queue: List<Song> = emptyList(),
    /** 最近真正播放过的歌曲 id（最新在前），用于「最近播放」展示，与当前队列无关。 */
    val recentSongIds: List<String> = emptyList()
)

/** UI 侧统一通过 MediaController 控制 Service 中的播放器，UI 状态由播放器事件驱动刷新。 */
class PlaybackController(
    context: Context,
    private val musicRepository: MusicRepository,
    private val nasCache: NasCacheManager
) {
    private val appContext = context.applicationContext
    // 最近播放历史：与播放队列分开，切歌时按 id 记录，冷启动后仍保留。
    private val historyPrefs = appContext.getSharedPreferences("nasmusic_recent", Context.MODE_PRIVATE)
    private var recentSongIds: List<String> = emptyList()
    private val audioManager =
        appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val sessionToken = SessionToken(
        appContext, ComponentName(appContext, PlaybackService::class.java)
    )
    private val controllerFuture = MediaController.Builder(appContext, sessionToken).buildAsync()

    private var controller: MediaController? = null
    private var currentSongId: String? = null
    // 冷启动时 Controller 仍在异步连接，期间的用户操作先暂存，连接就绪后按序补发，
    // 避免"点了没反应"。补发只在主线程执行，与 Controller 回调线程一致。
    private val pendingActions = mutableListOf<(MediaController) -> Unit>()

    private fun withController(action: (MediaController) -> Unit) {
        val c = controller
        if (c != null) action(c) else pendingActions += action
    }

    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()
    /**
     * 歌词专用播放位置：100ms 粒度、不做 1 秒取整。
     * 主 state 的 positionMs 为降低全页重组频率按秒取整，用来算当前歌词行会
     * 滞后最多 1 秒，表现为「歌词与播放不同步」；这里单独发一条轻量流给歌词组件。
     */
    private val _lyricsPositionMs = MutableStateFlow(0L)
    val lyricsPositionMs: StateFlow<Long> = _lyricsPositionMs.asStateFlow()

    init {
        // 载入持久化最近播放历史；只保留 id，歌曲内容在 UI 侧按 id 从曲库映射。
        recentSongIds = readRecentHistory()
        _state.value = _state.value.copy(recentSongIds = recentSongIds)
    }

    private fun readRecentHistory(): List<String> {
        val raw = historyPrefs.getString("ids", "") ?: ""
        return if (raw.isBlank()) emptyList()
        else raw.split(',').map { it.trim() }.filter { it.isNotBlank() }.take(30)
    }

    /** 切歌时记录：同曲去重并置顶，最多保留 30 首。 */
    private fun rememberRecent(songId: String) {
        val next = (listOf(songId) + recentSongIds.filterNot { it == songId }).distinct().take(30)
        if (next == recentSongIds) return
        recentSongIds = next
        _state.value = _state.value.copy(recentSongIds = next)
        historyPrefs.edit().putString("ids", next.joinToString(",")).apply()
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) = publish()
        override fun onPlaybackStateChanged(playbackState: Int) = publish()
        override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
            refreshCurrentSong()
            refreshQueue()
            publish()
        }
        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
            refreshQueue()
            publish()
        }
        override fun onRepeatModeChanged(repeatMode: Int) = publish()
        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = publish()
        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) = publish()
        override fun onPlayerError(error: PlaybackException) {
            val reason = error.message.orEmpty()
            _state.value = _state.value.copy(
                buffering = false,
                error = when {
                    reason.contains("Source error", true) || reason.contains("DataSource", true) ->
                        "播放失败：网络不可用、路径失效或没有访问权限，请检查后重试"
                    reason.isNotBlank() -> "播放失败：$reason"
                    else -> "播放失败，请重试"
                }
            )
        }
    }

    init {
        controllerFuture.addListener(
            {
                val c = runCatching { controllerFuture.get() }.getOrNull()
                if (c != null) {
                    controller = c
                    c.addListener(listener)
                    // 补发连接前暂存的用户操作
                    pendingActions.forEach { runCatching { it(c) } }
                    pendingActions.clear()
                    refreshCurrentSong()
                    refreshQueue()
                    publish()
                    startTicker()
                }
            },
            ContextCompat.getMainExecutor(appContext)
        )
    }

    private fun startTicker() {
        scope.launch {
            while (isActive) {
                publish(fromTicker = true)
                // 歌词位置不受主 state 去抖影响，每 100ms 独立推进
                publishLyricsPosition(controller?.currentPosition ?: 0L)
                delay(100L)
            }
        }
    }

    /**
     * 发布 UI 状态。250ms 心跳只在位置按 1s 粒度取整后才更新，
     * 且整体按值去抖（new == old 不发布），避免无变化也触发全页重组。
     */
    private fun publish(fromTicker: Boolean = false) {
        val c = controller
        val duration = c?.duration ?: C.TIME_UNSET
        val position = c?.currentPosition ?: 0L
        val publishedPosition =
            if (fromTicker && c?.isPlaying == true) (position / 1000L) * 1000L else position
        val old = _state.value
        val new = old.copy(
            connected = c != null,
            isPlaying = c?.isPlaying ?: false,
            positionMs = publishedPosition,
            durationMs = if (duration == C.TIME_UNSET || duration < 0) {
                old.currentSong?.durationMs ?: 0L
            } else duration,
            repeatMode = c?.repeatMode ?: Player.REPEAT_MODE_OFF,
            shuffle = c?.shuffleModeEnabled ?: false,
            volume = currentVolume(),
            maxVolume = maxVolume(),
            buffering = c?.playbackState == Player.STATE_BUFFERING
        )
        if (new == old) return
        _state.value = new
        // seek / 暂停 / 切歌等事件驱动的状态变化，歌词位置立即跟上
        publishLyricsPosition(position)
    }

    /** 按 100ms 量化，值不变就不发，避免无意义重组。 */
    private fun publishLyricsPosition(rawMs: Long) {
        val quantized = (rawMs / 100L) * 100L
        if (quantized != _lyricsPositionMs.value) _lyricsPositionMs.value = quantized
    }

    private fun currentVolume(): Int = runCatching {
        audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
    }.getOrDefault(0)

    private fun maxVolume(): Int = runCatching {
        audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    }.getOrDefault(15).coerceAtLeast(1)

    /**
     * 设定系统媒体音量档位（0..maxVolume）。不改播放器增益，用户按硬件音量键的结果
     * 由 publish() 心跳读回，UI 与系统始终一致；不弹系统音量条，播放页自己的浮层有百分比反馈。
     */
    fun setVolume(index: Int) {
        val target = index.coerceIn(0, maxVolume())
        runCatching {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        }
        publish()
    }

    /** 相对增减音量，供音量浮层的 +/- 按钮使用。 */
    fun adjustVolume(delta: Int) = setVolume(currentVolume() + delta)

    private fun refreshCurrentSong() {
        val id = controller?.currentMediaItem?.mediaId
        if (id == currentSongId) return
        currentSongId = id
        scope.launch {
            val song = id?.let { runCatching { musicRepository.getById(it) }.getOrNull() }
            // 异步查库期间可能已连续切歌，只有结果仍对应当前曲目才写入，
            // 否则后到的旧查询会把 currentSong 覆盖成过期歌曲。
            if (controller?.currentMediaItem?.mediaId != id) return@launch
            _state.value = _state.value.copy(currentSong = song)
            // 真正播放的曲目写入「最近播放」历史，与队列顺序无关
            if (id != null && song != null) rememberRecent(id)
            publish()
        }
    }

    /**
     * 缓存被清理后重建队列 URI。
     *
     * 队列里的 NAS 曲目若命中过缓存，MediaItem 存的是 `file://…/xxx.cache`；缓存一删，
     * 播到那首就报「无法播放」。这里用最新 URI（缓存没了自然回落到在线地址）重建队列，
     * 并保持当前曲目、播放进度与播放状态。
     */
    fun refreshQueueUris() {
        withController { c ->
            val songs = _state.value.queue
            if (songs.isEmpty() || songs.size != c.mediaItemCount) return@withController
            val items = songs.map { it.toMediaItem(nasCache.playbackUri(it)) }
            val unchanged = (0 until c.mediaItemCount).all { i ->
                c.getMediaItemAt(i).localConfiguration?.uri == items[i].localConfiguration?.uri
            }
            if (unchanged) return@withController
            val index = c.currentMediaItemIndex
            val position = c.currentPosition
            val wasPlaying = c.isPlaying
            c.setMediaItems(items, index, position)
            c.prepare()
            if (wasPlaying) c.play()
        }
    }

    private var refreshQueueJob: Job? = null

    /**
     * 收藏 / 标签修改后强制重读当前曲目，让播放页的心形、歌名等信息立即刷新。
     *
     * [refreshCurrentSong] 有「mediaId 未变就直接返回」的短路逻辑，正常切歌够用，
     * 但同一首歌的数据被外部改动时不会被触发，所以这里单独留一个不求值 id 差异的入口。
     * 队列也一并重读，保证队列列表里的收藏标记同步更新。
     */
    fun reloadCurrentSong() {
        val id = controller?.currentMediaItem?.mediaId ?: currentSongId
        if (id == null) {
            refreshQueue()
            return
        }
        currentSongId = id
        scope.launch {
            val song = runCatching { musicRepository.getById(id) }.getOrNull()
            if (controller?.currentMediaItem?.mediaId != id) return@launch
            _state.value = _state.value.copy(currentSong = song)
            publish()
        }
        refreshQueue()
    }

    private fun refreshQueue() {
        val c = controller ?: return
        val ids = (0 until c.mediaItemCount).map { c.getMediaItemAt(it).mediaId }
        // 取消上一次未完成的队列查询：快速切歌时旧结果后到会把 queue 覆盖成过期列表。
        refreshQueueJob?.cancel()
        refreshQueueJob = scope.launch {
            val songs = runCatching { musicRepository.getByIds(ids) }.getOrDefault(emptyList())
            if (!isActive) return@launch
            _state.value = _state.value.copy(queue = songs)
        }
    }

    fun playSongs(songs: List<Song>, startIndex: Int = 0) {
        if (songs.isEmpty()) return
        clearError()
        withController { c ->
            val items = songs.map { it.toMediaItem(nasCache.playbackUri(it)) }
            c.setMediaItems(items, startIndex.coerceIn(0, songs.lastIndex), 0L)
            c.prepare()
            c.play()
        }
    }

    fun playSong(song: Song) = playSongs(listOf(song), 0)

    fun addToQueue(songs: List<Song>) {
        withController { c ->
            val items = songs.map { it.toMediaItem(nasCache.playbackUri(it)) }
            c.addMediaItems(items)
        }
    }

    /** 「下一首播放」：插在当前播放项之后，而不是追加到队尾（代码审查报告 #11）。 */
    fun playNext(songs: List<Song>) {
        if (songs.isEmpty()) return
        clearError()
        withController { c ->
            val items = songs.map { it.toMediaItem(nasCache.playbackUri(it)) }
            val insertAt = if (c.mediaItemCount == 0) 0 else c.currentMediaItemIndex + 1
            c.addMediaItems(insertAt.coerceAtMost(c.mediaItemCount), items)
        }
    }

    fun playPause() {
        clearError()
        withController { c ->
            if (c.isPlaying) c.pause() else {
                if (c.mediaItemCount == 0) return@withController
                c.play()
            }
        }
    }

    /**
     * 上一曲 / 下一曲：切歌后自动开始播放。
     * Media3 的 seekToNext/PreviousMediaItem 只移动队列指针，暂停状态下不会自动 play，
     * 表现为「点了没反应」——切了歌但是不响。这里显式 play()，并保留原播放状态：
     * 当前正在播放则继续播放；暂停时点切歌也直接开始播放（符合大多数播放器的预期）。
     */
    fun next() = withController { c ->
        clearError()
        if (c.mediaItemCount > 1) c.seekToNextMediaItem()
        c.play()
        publish()
    }

    fun previous() = withController { c ->
        clearError()
        if (c.mediaItemCount > 1) c.seekToPreviousMediaItem()
        c.play()
        publish()
    }

    fun seekTo(positionMs: Long) {
        val pos = positionMs.coerceAtLeast(0L)
        withController { c ->
            c.seekTo(pos)
            publish()
        }
    }

    fun seekBy(deltaMs: Long) {
        withController { c -> seekTo((c.currentPosition) + deltaMs) }
    }

    fun cycleRepeatMode() {
        withController { c ->
            c.repeatMode = when (c.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
            publish()
        }
    }

    fun toggleShuffle() {
        withController { c ->
            c.shuffleModeEnabled = !c.shuffleModeEnabled
            publish()
        }
    }

    /**
     * 单个「播放模式」键轮换：顺序播放 → 单曲循环 → 列表循环 → 顺序播放 …
     * 随机键已按需求取消；若此前处于随机态，先退出随机再进入单曲循环，避免出现无入口的隐藏状态。
     */
    fun cyclePlayMode() {
        withController { c ->
            if (c.shuffleModeEnabled) {
                c.shuffleModeEnabled = false
                c.repeatMode = Player.REPEAT_MODE_ONE
            } else {
                c.repeatMode = when (c.repeatMode) {
                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ONE
                    Player.REPEAT_MODE_ONE -> Player.REPEAT_MODE_ALL
                    else -> Player.REPEAT_MODE_OFF
                }
            }
            publish()
        }
    }

    /**
     * 竖屏播放页专用「四态轮换」：顺序(OFF) → 单曲(ONE) → 列表(ALL) → 随机(OFF,shuffle=true) → 顺序。
     * 与 [cyclePlayMode] 的三态区别：本方法恢复随机态（用户拍板"恢复随机播放"）。
     * 由竖屏播放页模式键调用；横屏/发现页仍走三态 cyclePlayMode，行为不变。
     * 两个字段一起设，保证「单曲循环」不会和「随机」同时生效造成语义冲突。
     */
    fun cyclePlayModeWithShuffle() {
        withController { c ->
            when {
                c.shuffleModeEnabled -> {
                    // 随机态 → 顺序（退出随机）
                    c.shuffleModeEnabled = false
                    c.repeatMode = Player.REPEAT_MODE_OFF
                }
                c.repeatMode == Player.REPEAT_MODE_OFF -> {
                    c.repeatMode = Player.REPEAT_MODE_ONE
                }
                c.repeatMode == Player.REPEAT_MODE_ONE -> {
                    c.repeatMode = Player.REPEAT_MODE_ALL
                }
                else -> {
                    // 列表循环 → 随机（OFF + shuffle=true）
                    c.repeatMode = Player.REPEAT_MODE_OFF
                    c.shuffleModeEnabled = true
                }
            }
            publish()
        }
    }

    /**
     * 一次性设定「播放模式」（顺序 / 列表循环 / 单曲循环 / 随机）。
     * 播放模式菜单里直接点选某一项时用这个，避免循环切换要点好几次；
     * 两个字段一起设，保证「单曲循环」不会和「随机」同时生效造成语义冲突。
     */
    fun setPlayMode(repeatMode: Int, shuffle: Boolean) {
        withController { c ->
            c.repeatMode = repeatMode
            c.shuffleModeEnabled = shuffle
            publish()
        }
    }

    fun retry() {
        clearError()
        withController { c ->
            c.prepare()
            c.play()
        }
    }

    fun clearError() {
        if (_state.value.error != null) _state.value = _state.value.copy(error = null)
    }

    fun stop() {
        withController { c ->
            c.stop()
            publish()
        }
    }

    /**
     * 删除网络音乐源后调用：移除队列中属于该源（mediaId 以 nas:<sourceId>: 开头）的曲目，
     * 若正在播放的歌也被移除则停止播放，避免继续读取已失效的源。
     *
     * 关键点：删的若不是当前播放项，必须**原地移除**而不是重建整个队列。
     * 原实现无条件 `setMediaItems(keep, 0, ...)`，会把正在播放的歌拽回队列第一首并重新
     * prepare，表现为「删了一个没在用的音源，当前播放却被打断/跳到别的歌」。
     */
    fun removeBySourceId(sourceId: String) {
        withController { c ->
            val prefix = "nas:$sourceId:"
            val items = (0 until c.mediaItemCount).map { c.getMediaItemAt(it) }
            val removed = items.indices.filter { items[it].mediaId?.startsWith(prefix) == true }
            if (removed.isEmpty()) {
                // 该音源压根不在队列里，播放器完全不用动。
                refreshQueue()
                publish()
                return@withController
            }
            val currentId = c.currentMediaItem?.mediaId
            val removedCurrent = currentId != null && currentId.startsWith(prefix)
            // 从后往前按连续区间删除：区间高位先删，低位的索引才不会失效；
            // Media3 会保持当前曲目与播放进度不变，不打断无关的播放。
            var rangeStart = -1
            var rangeEnd = -1
            for (i in removed.asReversed()) {
                if (rangeEnd == -1) {
                    rangeStart = i
                    rangeEnd = i
                } else if (i == rangeStart - 1) {
                    rangeStart = i
                } else {
                    c.removeMediaItems(rangeStart, rangeEnd + 1)
                    rangeStart = i
                    rangeEnd = i
                }
            }
            if (rangeEnd != -1) c.removeMediaItems(rangeStart, rangeEnd + 1)

            if (removedCurrent || c.mediaItemCount == 0) {
                c.stop()
                currentSongId = null
                refreshCurrentSong()
            }
            refreshQueue()
            publish()
        }
    }
}
