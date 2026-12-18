package com.nasmusic.player.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.nasmusic.player.core.OnlineTrack
import com.nasmusic.player.core.Song
import com.nasmusic.player.core.WEB_MUSIC_SOURCES
import com.nasmusic.player.core.arrangeOnlineResults
import com.nasmusic.player.core.formatDuration
import com.nasmusic.player.core.qualityLabel

/**
 * 顶部搜索框输入时显示的统一结果浮层：
 * 1) 本地文件与当前曲库（含已入库 NAS 歌曲）；
 * 2) 八大公开在线音乐源聚合搜索，支持无损优先与搜索结果直接下载。
 *
 * 点击任一结果只开始播放，不关闭/切换界面，留在搜索页便于连续试听。
 * onPicked 保留但不再在点击结果时触发（返回/关闭由各入口自己的返回按钮负责）。
 */
@Composable
fun SearchResultsPanel(
    vm: MainViewModel,
    playerVm: PlayerViewModel,
    onPicked: (() -> Unit)? = null
) {
    val results by vm.searchResults.collectAsStateWithLifecycle()
    val state by playerVm.state.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val history by vm.searchHistory.collectAsStateWithLifecycle()
    val webResults by vm.webSearchResults.collectAsStateWithLifecycle()
    val webSourceKeys by vm.webSourceKeys.collectAsStateWithLifecycle()
    val musicDlSources by vm.musicDlSources.collectAsStateWithLifecycle()
    val musicDlSelected by vm.musicDlSelected.collectAsStateWithLifecycle()
    val downloading by vm.downloading.collectAsStateWithLifecycle()
    val downloadDone by vm.downloadDone.collectAsStateWithLifecycle()
    val startingTrackId by vm.startingTrackId.collectAsStateWithLifecycle()
    val webSearching by vm.webSearching.collectAsStateWithLifecycle()
    var addTarget by remember { mutableStateOf<Song?>(null) }
    var editTarget by remember { mutableStateOf<Song?>(null) }
    var menuSongId by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize()) {
        // 搜索历史：输入为空时常驻展示，点击直接复用关键词，可单条删除或一键清空
        if (query.isBlank() && history.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Default.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    "搜索历史",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(start = 6.dp)
                )
                TextButton(onClick = { vm.clearSearchHistory() }, modifier = Modifier.padding(start = 8.dp)) {
                    Text("清空历史")
                }
            }
            LazyColumn(Modifier.weight(1f)) {
                items(history, key = { it }) { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 2.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { vm.setQuery(item); vm.rememberSearch(item) }
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(item, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        IconButton(onClick = { vm.removeSearchHistory(item) }) {
                            Icon(Icons.Default.Close, contentDescription = "删除该历史", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
            return@Column
        }

        // 与后台直链预热共用同一排序口径：音质分档（无损最前）+ 档内音源轮流交错，
        // 保证「预热的直链」正是用户首屏看到的那几条。
        val onlineTracks = arrangeOnlineResults(webResults.outcomes.flatMap { it.tracks }, query)

        LazyColumn(Modifier.weight(1f)) {
            items(results, key = { "local:${it.id}" }) { song ->
                    SongRow(
                        song = song,
                        playing = state.currentSong?.id == song.id,
                        onClick = {
                            // 点击后留在搜索界面，便于连续试听；不切回播放页/音乐面板
                            playerVm.playSongs(results, results.indexOf(song))
                        },
                        onLongClick = { menuSongId = song.id },
                        trailing = {
                            SongOptionsMenu(
                                vm = vm,
                                playerVm = playerVm,
                                song = song,
                                onAddToPlaylist = { addTarget = song },
                                onEditTags = { editTarget = song }
                            )
                            SongLongPressMenu(
                                vm = vm, playerVm = playerVm, song = song,
                                expanded = menuSongId == song.id,
                                onDismiss = { menuSongId = null },
                                onAddToPlaylist = { addTarget = song },
                                onEditTags = { editTarget = song }
                            )
                        }
                    )
            }

            item { Spacer(Modifier.height(8.dp)) }
            item {
                // 音源胶囊：与 Web 端「音乐源」栏一致，只保留咪咕 / 网易云 / 酷我 / QQ 四个平台。
                // 服务已连接时直接读 /api/sources 并控制服务端搜索平台；未连接时回落到同名四个内置音源。
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState())
                    ) {
                        if (musicDlSources.isNotEmpty()) {
                            musicDlSources.forEach { source ->
                                val selected = source.id in musicDlSelected ||
                                    (musicDlSelected.isEmpty() && source.default)
                                FilterChip(
                                    selected = selected,
                                    onClick = { vm.toggleMusicDlSource(source.id) },
                                    label = {
                                        Text(
                                            source.label,
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    },
                                    modifier = Modifier.padding(end = 6.dp).widthIn(min = 88.dp)
                                )
                            }
                        } else {
                            WEB_MUSIC_SOURCES.forEach { info ->
                                FilterChip(
                                    selected = info.key.key in webSourceKeys,
                                    onClick = { vm.toggleWebSource(info.key.key) },
                                    label = {
                                        Text(
                                            info.key.shortName,
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    },
                                    modifier = Modifier.padding(end = 6.dp).widthIn(min = 88.dp)
                                )
                            }
                        }
                    }
                    // 搜索中的纯视觉反馈（无任何文字提示），严格由 Flow 的生命周期置位/复位，
                    // 搜索结束或关键词变化即消失，不会出现永久转圈。
                    if (webSearching) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
            // 在线结果与末尾状态小字均按用户要求处理：结果保留，所有提示性文字不显示。
            items(onlineTracks, key = { "web:${it.uid}" }) { track ->
                OnlineTrackRow(
                    track = track,
                    progress = downloading[track.songId],
                    done = track.songId in downloadDone,
                    playing = state.currentSong?.id == track.songId,
                    starting = startingTrackId == track.songId,
                    onClick = {
                        // 点击后留在搜索界面，便于连续试听；不切回播放页/音乐面板
                        vm.playOnlineTrack(track)
                    },
                    onDownload = { vm.downloadOnlineTrack(track) }
                )
            }
            // 空结果：对应 Web 端「没有找到结果」占位，但按用户要求不显示任何文字提示，
            // 只留一个轻微呼吸的音符图标，让「搜完了但确实没有」不至于是一片空白。
            if (!webSearching && query.isNotBlank() && results.isEmpty() && onlineTracks.isEmpty()) {
                item {
                    val breathe by rememberInfiniteTransition(label = "emptyBreathe").animateFloat(
                        initialValue = 0.35f,
                        targetValue = 0.75f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(1400, easing = FastOutSlowInEasing),
                            repeatMode = RepeatMode.Reverse
                        ),
                        label = "emptyAlpha"
                    )
                    Box(
                        Modifier.fillMaxWidth().padding(vertical = 60.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.MusicNote,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = breathe),
                            modifier = Modifier.size(46.dp)
                        )
                    }
                }
            }
        }
    }

    addTarget?.let { song ->
        AddToPlaylistDialog(vm, listOf(song.id), onDismiss = { addTarget = null })
    }
    editTarget?.let { song ->
        EditTagsDialog(song, vm, onDismiss = { editTarget = null })
    }
}

// 在线结果排序口径已下沉到 core/OnlineResults.kt，供 UI 与后台直链预热共用同一顺序。

@Composable
private fun OnlineTrackRow(
    track: OnlineTrack,
    progress: String?,
    done: Boolean,
    playing: Boolean,
    starting: Boolean,
    onClick: () -> Unit,
    onDownload: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()

    // 点击反馈：按下整行轻微缩小 + 主色底加深，松手弹回；这是"点到了"的即时动画。
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.975f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessHigh
        ),
        label = "onlineRowScale"
    )
    // 状态底：正在准备/已经开始播放时持续高亮，与本地列表口径一致。
    val targetBg = when {
        pressed || starting -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        playing -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.38f)
        else -> Color.Transparent
    }
    val bg by animateColorAsState(targetBg, tween(180), label = "onlineRowBg")
    // 音源明确标记为付费/受限的条目做视觉弱化：不新增任何文字提示，
    // 只让"可能下不了"这一状态一眼可辨，播放/准备中时恢复全亮。
    val dim = track.restricted && !playing && !starting

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 3.dp)
            .alpha(if (dim) 0.72f else 1f)
            .scale(scale)
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .clickable(onClick = onClick, interactionSource = interaction, indication = null)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (track.coverUrl.isNotBlank()) {
                AsyncImage(
                    model = track.coverUrl,
                    contentDescription = "专辑封面",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(44.dp).clip(RoundedCornerShape(10.dp))
                )
            } else {
                Box(
                    Modifier.size(44.dp).clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.secondaryContainer)
                )
            }
            // 准备播放中：封面盖半透明层 + 旋转指示器，明确"正在开始播放"。
            if (starting) {
                Box(
                    Modifier.size(44.dp).clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                }
            } else if (playing) {
                // 已开始播放：封面叠一个轻微跳动的播放指示条，持续反馈。
                PlayingBars(modifier = Modifier.size(26.dp))
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (playing || starting) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurface
            )
            Text(
                listOfNotNull(
                    track.artistText,
                    // 对齐 Web 端「专辑」列：有专辑名时一并展示在副标题里。
                    track.album.takeIf { it.isNotBlank() },
                    track.source.shortName,
                    // 付费受限曲目没有公开音质，不再显示误导性的「无损」标签。
                    if (track.restricted) null else qualityLabel(track.maxQuality)
                ).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(6.dp))
        // 部分音源（如 5sing）不返回时长，避免显示成难看的 0:00。
        if (track.durationSec > 0) {
            Text(
                formatDuration(track.durationSec * 1000L),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Spacer(Modifier.width(30.dp))
        }
        DownloadStatusButton(progress = progress, done = done, onDownload = onDownload)
    }
}

/**
 * 行尾下载状态按钮：
 * 1) 未下载 → 下载箭头；
 * 2) 解析 / 准备中 → 无限旋转环；下载中 → 平滑推进的环形进度 + 中间百分比；
 * 3) 完成 → 主色勾选圆，带一次弹入动画，且不可重复点击。
 */
@Composable
private fun DownloadStatusButton(progress: String?, done: Boolean, onDownload: () -> Unit) {
    IconButton(onClick = onDownload, enabled = progress == null && !done) {
        when {
            done -> {
                var shown by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) { shown = true }
                val appear by animateFloatAsState(
                    targetValue = if (shown) 1f else 0.35f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMedium
                    ),
                    label = "downloadDoneScale"
                )
                Icon(
                    Icons.Default.CheckCircle,
                    contentDescription = "已下载",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp).scale(appear)
                )
            }
            progress == null -> Icon(
                Icons.Default.Download,
                contentDescription = "下载到本地",
                modifier = Modifier.size(20.dp)
            )
            else -> {
                val pct = progress.removeSuffix("%").toIntOrNull()
                if (pct == null) {
                    // 「解析中 / 准备中」或长度未知（只有 KB 文本）：旋转环表示进行中
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    val animated by animateFloatAsState(
                        targetValue = (pct / 100f).coerceIn(0f, 1f),
                        animationSpec = tween(320),
                        label = "downloadProgress"
                    )
                    Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(
                            progress = { animated },
                            modifier = Modifier.size(28.dp),
                            strokeWidth = 2.5.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            "$pct%",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

/** 播放中封面指示：三根循环跳动的竖条，纯装饰，不含任何文字提示。 */
@Composable
private fun PlayingBars(modifier: Modifier = Modifier) {
    val infinite = rememberInfiniteTransition(label = "playingBars")
    val phase by infinite.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(520, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "playingBarPhase"
    )
    Box(modifier, contentAlignment = Alignment.Center) {
        Row(verticalAlignment = Alignment.Bottom) {
            listOf(0.55f, 1f, 0.72f).forEachIndexed { i, ratio ->
                Box(
                    Modifier
                        .padding(horizontal = 1.dp)
                        .width(3.dp)
                        .height((18 * ratio * (if (i == 1) phase else 1f)).dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.onPrimary)
                )
            }
        }
    }
}
