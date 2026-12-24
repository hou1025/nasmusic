@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class
)

package com.nasmusic.player.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.activity.compose.BackHandler
import androidx.navigation.NavController
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Cached
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.nasmusic.player.core.Song
import com.nasmusic.player.core.formatDuration
import com.nasmusic.player.core.formatSize
import com.nasmusic.player.data.LyricCandidate
import com.nasmusic.player.playback.PlaybackUiState
import com.nasmusic.player.data.Lyrics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** 顶部标签：封面 / 歌词两个视图，第三个位置留给「音乐列表」入口。 */
private enum class PlayerTab(val label: String) {
    COVER("封面"), LYRICS("歌词")
}

@Composable
private fun TabLabel(label: String, active: Boolean, onClick: () -> Unit) {
    val foreground = MaterialTheme.colorScheme.onSurface
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 8.dp)
    ) {
        Text(
            label,
            style = if (active) MaterialTheme.typography.titleMedium
            else MaterialTheme.typography.bodyMedium,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
            color = if (active) foreground else foreground.copy(alpha = 0.68f)
        )
        Spacer(Modifier.height(4.dp))
        Box(
            Modifier
                .width(20.dp)
                .height(3.dp)
                .background(
                    if (active) MaterialTheme.colorScheme.primary else Color.Transparent,
                    RoundedCornerShape(2.dp)
                )
        )
    }
}

/**
 * 顶栏文字按钮：以文字代替图标，横竖屏通用。
 * 高度与内边距可由调用方指定——车机用大触控目标，手机竖屏用紧凑胶囊。
 *
 * 竖屏 compact 模式的视觉规范：
 *  - 胶囊外形（50% 圆角）、统一高度，替代原来零散的灰色小方块；
 *  - 任意时刻只有当前面板带柔和主色胶囊底，切换时颜色平滑过渡，不再有「第一个永远有底色」；
 *  - 未选中用低对比描边胶囊，整体清爽不抢眼；按下时轻微缩放给出触感反馈。
 */
/**
 * 播放页「音乐」面板：与音乐库「歌曲」Tab 同源，顶部带来源筛选行（全部/网络音乐源/本地音乐），
 * 按拼音首字母排序，点选即播放。筛选状态与列表滚动位置由外部持有，切换面板后不丢失。
 */
@Composable
private fun PlayerMusicListPanel(
    songs: List<Song>,
    state: PlaybackUiState,
    vm: MainViewModel,
    playerVm: PlayerViewModel,
    filter: Int,
    onFilterChange: (Int) -> Unit,
    listState: LazyListState,
    onSongPicked: (() -> Unit)? = null
) {
    if (songs.isEmpty()) {
        Box(Modifier.fillMaxSize()) { EmptyState("暂无歌曲，请先扫描本地音乐或添加 NAS 音乐源") }
        return
    }
    val network = songs.filter { it.isNas }
    val local = songs.filter { !it.isNas }
    val hasNetwork = network.isNotEmpty()
    // 没有网络源时强制回到「全部」，不显示筛选栏，本地歌曲平铺
    val effectiveFilter = if (!hasNetwork) 0 else filter
    val baseShown = when (effectiveFilter) {
        1 -> network
        2 -> local
        else -> songs
    }
    val sorted = remember(baseShown) {
        baseShown.sortedWith(
            compareBy<Song> { s ->
                val c = com.nasmusic.player.core.Pinyin.initialLetter(s.title)
                if (c == '#') '{' else c
            }.thenBy { it.title.lowercase() }
        )
    }
    // 筛选栏占一个 item，字母索引需要相应偏移
    val headerOffset = if (hasNetwork) 1 else 0
    val letterToIndex = remember(sorted) {
        sorted.mapIndexedNotNull { i, s ->
            val c = com.nasmusic.player.core.Pinyin.initialLetter(s.title)
            if (c in 'A'..'Z') c to (i + headerOffset) else null
        }.distinctBy { it.first }.associate { it.first to it.second }
    }
    val indexScope = rememberCoroutineScope()
    // 长按歌曲行弹出操作菜单（含删除本地文件）：竖屏「音乐」面板此前只有点选播放。
    var menuSongId by remember { mutableStateOf<String?>(null) }
    var addTarget by remember { mutableStateOf<Song?>(null) }
    var editTarget by remember { mutableStateOf<Song?>(null) }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            // 来源筛选行：全部 / 网络音乐源 / 本地音乐
            if (hasNetwork) {
                item(key = "source_filter") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val options = listOf(0 to "全部", 1 to "网络音乐源", 2 to "本地音乐")
                        options.forEach { (value, label) ->
                            val selected = effectiveFilter == value
                            Surface(
                                onClick = {
                                    if (value != effectiveFilter) {
                                        onFilterChange(value)
                                        indexScope.launch { listState.scrollToItem(0) }
                                    }
                                },
                                shape = RoundedCornerShape(20.dp),
                                color = if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                                contentColor = if (selected) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            ) {
                                Text(
                                    label,
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                        }
                    }
                }
            }
            if (sorted.isEmpty()) {
                item(key = "filter_empty") {
                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        Text(
                            when (effectiveFilter) {
                                1 -> "暂无网络音乐源歌曲"
                                2 -> "暂无本地歌曲"
                                else -> "暂无歌曲"
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            items(sorted, key = { it.id }) { song ->
                SongRow(
                    song = song,
                    playing = state.currentSong?.id == song.id,
                    onClick = { playerVm.playSongs(sorted, sorted.indexOf(song)); onSongPicked?.invoke() },
                    onLongClick = { menuSongId = song.id },
                    trailing = {
                        // 菜单锚点落在被长按的这一行尾部，小菜单栏就近弹出。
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
        }
        addTarget?.let { AddToPlaylistDialog(vm, listOf(it.id), onDismiss = { addTarget = null }) }
        editTarget?.let { EditTagsDialog(it, vm, onDismiss = { editTarget = null }) }
        AlphabetIndexBar(
            availableLetters = letterToIndex.keys.sorted(),
            onPick = { ch ->
                letterToIndex[ch]?.let { idx ->
                    indexScope.launch { listState.scrollToItem(idx) }
                }
            },
            modifier = Modifier.align(Alignment.CenterEnd),
            allowHorizontalPager = true // 竖屏位于 HorizontalPager 内，横向滑动让给面板切换
        )
    }
}

@Composable
private fun TopTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    minHeight: Dp = 38.dp,
    horizontalPadding: Dp = 8.dp,
    active: Boolean = false,
    color: Color? = null,
    // 紧凑模式：竖屏顶栏用胶囊按钮
    compact: Boolean = false,
    // 当前面板：只有它带柔和主色胶囊底，任何时刻仅一个按钮有底色
    highlighted: Boolean = false
) {
    val scheme = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()

    // 顶栏胶囊：当前项柔和主色底 + 主色文字，未选中透明底 + 细描边。
    // 用 animateColorAsState 让滑动切换时底色平滑过渡，不再瞬间跳变。
    val targetBg = when {
        compact && highlighted -> scheme.primary.copy(alpha = 0.16f)
        compact -> Color.Transparent
        highlighted -> scheme.primaryContainer.copy(alpha = 0.5f)
        else -> scheme.surfaceVariant.copy(alpha = 0.35f)
    }
    val pillBg by animateColorAsState(targetBg, tween(220), label = "pillBg")
    val targetText = when {
        compact && highlighted -> scheme.primary
        compact -> scheme.onSurface.copy(alpha = 0.78f)
        highlighted -> scheme.primary
        else -> color ?: if (active) scheme.primary else scheme.onSurface.copy(alpha = 0.88f)
    }
    val resolvedColor by animateColorAsState(targetText, tween(220), label = "pillText")
    val pillBorder = if (compact && highlighted) {
        BorderStroke(1.dp, scheme.primary.copy(alpha = 0.55f))
    } else if (compact) {
        BorderStroke(1.dp, scheme.outline.copy(alpha = 0.30f))
    } else null
    // 按压轻微缩放，给点击一个明确的触感反馈
    val scale by animateFloatAsState(
        if (pressed) 0.93f else 1f,
        spring(dampingRatio = 0.5f, stiffness = 480f),
        label = "pillScale"
    )
    val pad = if (compact) 11.dp else horizontalPadding
    val shape = if (compact) RoundedCornerShape(50) else RoundedCornerShape(8.dp)
    Surface(
        shape = shape,
        color = pillBg,
        border = pillBorder,
        modifier = modifier
            .height(if (compact) 36.dp else minHeight)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            // 顶栏按钮不显示系统默认的灰色按压/焦点方块，保持胶囊底色干净
            .clickable(
                onClick = onClick,
                interactionSource = interaction,
                indication = null
            )
    ) {
        Box(
            Modifier.fillMaxSize().padding(horizontal = pad),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text,
                style = if (compact) MaterialTheme.typography.labelLarge
                else MaterialTheme.typography.bodyMedium,
                color = resolvedColor,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

/**
 * 歌词自动跟随：用户正在手动滚动时暂停跟随；停止滚动 3 秒后再恢复。
 * 手机/车机两份播放页共用，避免一处修了另一处仍旧“拽回”。
 */
@Composable
private fun rememberLyricsAutoFollow(
    listState: LazyListState,
    currentLine: Int,
    active: Boolean
) {
    val resumeAt = remember { mutableLongStateOf(0L) }
    LaunchedEffect(listState) {
        var wasScrolling = false
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (scrolling) {
                wasScrolling = true
                resumeAt.longValue = Long.MAX_VALUE
            } else if (wasScrolling) {
                wasScrolling = false
                // 缩短恢复等待：以前 3 秒内高亮/滚动都不跟播放走，观感像不同步
                resumeAt.longValue = System.currentTimeMillis() + 1_500L
            }
        }
    }
    LaunchedEffect(currentLine, active) {
        if (!active || currentLine < 0) return@LaunchedEffect
        // 分段等待：用户在等待期间再次滚动时，deadline 会被推后，循环重新读取。
        while (true) {
            val remaining = resumeAt.longValue - System.currentTimeMillis()
            if (remaining <= 0) break
            delay(minOf(remaining, 100L))
        }
        if (listState.isScrollInProgress) return@LaunchedEffect
        // 让当前行落在第 3 行附近而不是贴顶，滚动用统一时长的缓动，切行更顺滑
        val target = (currentLine - 2).coerceAtLeast(0)
        if (listState.firstVisibleItemIndex != target) listState.animateScrollToItem(target)
    }
}

/** 歌词区上下边缘渐隐，配合逐行渐变形成柔和的淡入淡出。 */
private fun Modifier.lyricsFade(): Modifier = this
    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
    .drawWithContent {
        drawContent()
        drawRect(
            brush = Brush.verticalGradient(
                0f to Color.Transparent,
                0.14f to Color.Black,
                0.86f to Color.Black,
                1f to Color.Transparent
            ),
            blendMode = BlendMode.DstIn
        )
    }

/**
 * 内容区上下边缘渐隐：只降低内容自身透明度，不叠加任何纯色遮罩。
 * 这样列表卡片淡出后直接透出页面原渐变，不会像覆盖 background 那样出现灰粉色块。
 */
private fun Modifier.contentEdgeFade(
    top: Dp = 10.dp,
    bottom: Dp = 28.dp
): Modifier = this
    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
    .drawWithContent {
        drawContent()
        val h = size.height
        if (h <= 0f) return@drawWithContent
        val topStop = (top.toPx() / h).coerceIn(0f, 0.4f)
        val bottomStop = ((h - bottom.toPx()) / h).coerceIn(0.6f, 1f)
        drawRect(
            brush = Brush.verticalGradient(
                0f to Color.Transparent,
                topStop to Color.Black,
                bottomStop to Color.Black,
                1f to Color.Transparent
            ),
            blendMode = BlendMode.DstIn
        )
    }

private fun blendColor(base: Color, other: Color, ratio: Float): Color {
    val t = ratio.coerceIn(0f, 1f)
    return Color(
        red = base.red + (other.red - base.red) * t,
        green = base.green + (other.green - base.green) * t,
        blue = base.blue + (other.blue - base.blue) * t
    )
}

/**
 * 单个播放模式键：列表循环 / 单曲循环 / 随机播放各占一个可见按键。
 * 点一下直接切到该模式，再点一下回到顺序播放；三个模式互斥，不会同时亮。
 * 外形与普通圆形播控键完全一致，保持播放页原有的极简图标风格。
 */
@Composable
private fun ModeButton(
    label: String,
    icon: ImageVector,
    active: Boolean,
    size: Dp,
    iconRatio: Float,
    foreground: Color,
    onClick: () -> Unit
) {
    CircleButton(onClick = onClick, size = size, active = active) {
        Icon(
            icon,
            contentDescription = label,
            tint = if (active) MaterialTheme.colorScheme.primary
            else foreground.copy(alpha = 0.72f),
            modifier = Modifier.size(size * iconRatio)
        )
    }
}

/**
 * 音量键：同样的极简圆形播控键，点开是一条跟随主题的音量条 + 百分比。
 * 音量取自系统 STREAM_MUSIC，硬件音量键的变化也会由播放状态心跳同步回来。
 */
@Composable
private fun VolumeButton(
    volume: Int,
    maxVolume: Int,
    playerVm: PlayerViewModel,
    size: Dp,
    iconRatio: Float,
    foreground: Color
) {
    var expanded by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val max = maxVolume.coerceAtLeast(1)
    val muted = volume <= 0
    val percent = (volume * 100f / max).toInt().coerceIn(0, 100)
    Box {
        CircleButton(onClick = { expanded = true }, size = size) {
            Icon(
                if (muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                contentDescription = "音量",
                tint = foreground.copy(alpha = 0.72f),
                modifier = Modifier.size(size * iconRatio)
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            Column(
                Modifier
                    .width(240.dp)
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                Text(
                    "音量 $percent%",
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurface.copy(alpha = 0.72f)
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { playerVm.adjustVolume(-1) },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.VolumeDown,
                            contentDescription = "减小音量",
                            tint = scheme.onSurface.copy(alpha = 0.8f)
                        )
                    }
                    Slider(
                        value = volume.toFloat().coerceIn(0f, max.toFloat()),
                        onValueChange = { playerVm.setVolume((it + 0.5f).toInt()) },
                        valueRange = 0f..max.toFloat(),
                        steps = (max - 1).coerceAtLeast(0),
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = { playerVm.adjustVolume(1) },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = "增大音量",
                            tint = scheme.onSurface.copy(alpha = 0.8f)
                        )
                    }
                }
            }
        }
    }
}

/**
 * 圆形播放控制键（第二版）：
 * - 从真实触点扩散的一层柔光渐变，取代原来生硬的描边扩散圆环；
 * - 果冻式回弹 + 按下时提亮，去掉匀速旋转的扫光环（观感太像加载圈）；
 * - 主按钮用「播放进度环」表达状态，播放中带缓慢呼吸的外发光。
 */
@Composable
private fun CircleButton(
    onClick: () -> Unit,
    size: Dp,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    active: Boolean = false,
    playing: Boolean = false,
    progress: Float = -1f,
    content: @Composable () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val foreground = scheme.onSurface
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()

    // 记录手指按下的真实位置，柔光从这里扩散
    var pressPoint by remember { mutableStateOf<Offset?>(null) }
    LaunchedEffect(interaction) {
        interaction.interactions.collect { event ->
            if (event is PressInteraction.Press) pressPoint = event.pressPosition
        }
    }

    val scale by animateFloatAsState(
        if (pressed) 0.90f else 1f,
        spring(dampingRatio = 0.42f, stiffness = 420f)
    )
    val lift by animateFloatAsState(if (pressed) 1f else 0f, tween(160))

    var taps by remember { mutableStateOf(0) }
    val ripple = remember { Animatable(1f) }
    LaunchedEffect(taps) {
        if (taps == 0) return@LaunchedEffect
        ripple.snapTo(0f)
        ripple.animateTo(1f, tween(520, easing = FastOutSlowInEasing))
    }
    val rippleProgress by ripple.asState()

    val infinite = rememberInfiniteTransition()
    // 暂停时不注册子动画：InfiniteTransition 无子动画即停摆，避免后台常开 60fps 重绘
    val breathe = if (playing) {
        infinite.animateFloat(
            0f, 1f,
            infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing), RepeatMode.Reverse)
        ).value
    } else 0f
    val breath = if (playing) 0.13f + 0.11f * breathe else 0f

    // 五个键统一同一套中性色：只靠尺寸与进度环区分主次，不再有紫色实心键
    val fillBrush = Brush.radialGradient(
        listOf(
            foreground.copy(
                alpha = when {
                    filled -> 0.16f
                    active -> 0.13f
                    else -> 0.10f
                } + 0.05f * lift
            ),
            foreground.copy(alpha = 0.045f)
        )
    )
    val borderColor = foreground.copy(
        alpha = (if (filled) 0.24f else 0.16f) + 0.10f * lift
    )

    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val radius = this.size.minDimension / 2f
            if (filled) {
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(foreground.copy(alpha = breath * 0.55f), Color.Transparent)
                    ),
                    radius = radius * 1.36f
                )
                // 进度环：不旋转、不闪烁，直接显示本曲播放进度
                if (progress >= 0f) {
                    val ringRadius = radius - 3.dp.toPx()
                    drawCircle(
                        color = foreground.copy(alpha = 0.18f),
                        radius = ringRadius,
                        style = Stroke(width = 2.2.dp.toPx())
                    )
                    val sweep = 360f * progress.coerceIn(0f, 1f)
                    if (sweep > 0.5f) {
                        drawArc(
                            color = foreground.copy(alpha = 0.88f),
                            startAngle = -90f,
                            sweepAngle = sweep,
                            useCenter = false,
                            topLeft = Offset(center.x - ringRadius, center.y - ringRadius),
                            size = Size(ringRadius * 2f, ringRadius * 2f),
                            style = Stroke(width = 2.4.dp.toPx())
                        )
                        val end = Math.toRadians(-90.0 + sweep)
                        drawCircle(
                            color = foreground,
                            radius = 2.4.dp.toPx(),
                            center = Offset(
                                center.x + ringRadius * cos(end).toFloat(),
                                center.y + ringRadius * sin(end).toFloat()
                            )
                        )
                    }
                }
            }
            // 触点柔光：填充式径向渐变，边缘自然化开
            if (rippleProgress < 0.999f) {
                val p = rippleProgress
                val start = pressPoint ?: center
                val reach = radius * 1.12f * (0.35f + 0.65f * p)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            foreground.copy(alpha = (1f - p) * 0.20f),
                            Color.Transparent
                        ),
                        center = start,
                        radius = reach
                    ),
                    radius = reach,
                    center = start
                )
            }
        }
        Box(
            Modifier
                .size(size)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .background(fillBrush, CircleShape)
                .border(1.dp, borderColor, CircleShape)
                .clip(CircleShape)
                .clickable(interactionSource = interaction, indication = null) {
                    taps++
                    onClick()
                },
            contentAlignment = Alignment.Center
        ) {
            content()
        }
    }
}

/**
 * 无封面时的动态视觉：缓慢漂移的极光光斑 + 扩散声波 + 随播放律动的均衡条，
 * 颜色跟随当前封面主色/主题色，暂停时自动放缓变淡，不再是静态空块。
 */
@Composable
private fun AnimatedCoverPlaceholder(
    accent: Color,
    primary: Color,
    foreground: Color,
    playing: Boolean,
    shape: RoundedCornerShape,
    modifier: Modifier = Modifier
) {
    val infinite = rememberInfiniteTransition()
    val phase by infinite.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Restart)
    )
    val pulse by infinite.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Reverse)
    )
    val activity = if (playing) 1f else 0.38f

    Box(
        modifier
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(
                        blendColor(primary, accent, 0.55f).copy(alpha = 0.42f),
                        blendColor(primary, accent, 0.22f).copy(alpha = 0.20f)
                    )
                )
            )
            .border(1.dp, foreground.copy(alpha = 0.10f), shape)
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val t = phase * 2f * Math.PI.toFloat()
            val blobs = listOf(
                Triple(0.30f, 0.32f, 0f),
                Triple(0.72f, 0.62f, 2.1f),
                Triple(0.44f, 0.78f, 4.2f)
            )
            blobs.forEachIndexed { index, (bx, by, offset) ->
                val cx = w * (bx + 0.10f * cos(t + offset))
                val cy = h * (by + 0.09f * sin(t * 0.8f + offset))
                val r = w * 0.52f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            (if (index == 1) accent else primary).copy(
                                alpha = (0.22f + 0.07f * pulse) * activity
                            ),
                            Color.Transparent
                        ),
                        center = Offset(cx, cy),
                        radius = r
                    ),
                    radius = r,
                    center = Offset(cx, cy)
                )
            }
            for (i in 0..2) {
                val p = (phase + i / 3f) % 1f
                drawCircle(
                    color = foreground.copy(alpha = (1f - p) * 0.10f * activity),
                    radius = w * (0.18f + 0.34f * p),
                    center = Offset(w / 2f, h / 2f),
                    style = Stroke(width = 1.2.dp.toPx())
                )
            }
            val barW = w * 0.022f
            val gap = w * 0.030f
            val total = 7 * barW + 6 * gap
            val startX = (w - total) / 2f
            for (i in 0 until 7) {
                val wave = sin(t * 2.2f + i * 0.85f).coerceAtLeast(0f)
                val barH = h * (0.030f + 0.075f * wave) * activity
                drawRoundRect(
                    color = foreground.copy(alpha = 0.22f + 0.16f * activity),
                    topLeft = Offset(startX + i * (barW + gap), h * 0.84f - barH / 2f),
                    size = Size(barW, barH),
                    cornerRadius = CornerRadius(barW / 2f)
                )
            }
        }
        Icon(
            Icons.Default.MusicNote,
            contentDescription = null,
            tint = foreground.copy(alpha = 0.72f),
            modifier = Modifier
                .size(72.dp)
                .align(Alignment.Center)
                .graphicsLayer {
                    val s = 1f + 0.045f * pulse * activity
                    scaleX = s
                    scaleY = s
                }
        )
    }
}

/** 取封面缩略图的主色：量化直方图 + 跳过近黑近白与低饱和像素，无需额外依赖。 */
private fun dominantOf(bitmap: Bitmap): Color? {
    val buckets = HashMap<Int, IntArray>()
    val step = maxOf(1, minOf(bitmap.width, bitmap.height) / 48)
    var y = 0
    while (y < bitmap.height) {
        var x = 0
        while (x < bitmap.width) {
            val pixel = bitmap.getPixel(x, y)
            if ((pixel ushr 24) > 200) {
                val r = (pixel shr 16) and 0xFF
                val g = (pixel shr 8) and 0xFF
                val b = pixel and 0xFF
                val high = maxOf(r, g, b)
                val low = minOf(r, g, b)
                if (high in 40..245 && high - low > 22) {
                    val key = ((r / 32) shl 8) or ((g / 32) shl 4) or (b / 32)
                    val acc = buckets.getOrPut(key) { IntArray(4) }
                    acc[0] += r
                    acc[1] += g
                    acc[2] += b
                    acc[3] += 1
                }
            }
            x += step
        }
        y += step
    }
    val best = buckets.values.maxByOrNull { it[3] } ?: return null
    if (best[3] < 4) return null
    return Color(
        red = best[0].toFloat() / best[3] / 255f,
        green = best[1].toFloat() / best[3] / 255f,
        blue = best[2].toFloat() / best[3] / 255f
    )
}

/** 用现有 Coil 加载一张 64px 缩略图取主色，避免引入 Palette 依赖或阻塞主线程。 */
private suspend fun loadArtworkAccent(context: Context, uri: String?): Color? {
    if (uri.isNullOrBlank()) return null
    return withContext(Dispatchers.IO) {
        try {
            val request = ImageRequest.Builder(context)
                .data(uri)
                .allowHardware(false)
                .size(64)
                .build()
            // 复用全局 Coil 实例，避免每次换歌都新建 loader（重复线程池/缓存开销）
            val drawable = (context.imageLoader.execute(request) as? SuccessResult)?.drawable
            val bitmap = when (drawable) {
                is BitmapDrawable -> drawable.bitmap
                null -> null
                else -> {
                    // Coil 也可能返回非 BitmapDrawable（矢量/自定义），统一绘制到小位图再取色
                    val sample = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
                    drawable.setBounds(0, 0, 48, 48)
                    drawable.draw(android.graphics.Canvas(sample))
                    sample
                }
            }
            bitmap?.let { dominantOf(it) }
        } catch (_: Exception) {
            null
        }
    }
}

private data class ArtworkAccent(
    val color: Color,
    val fromArtwork: Boolean,
    val enabled: Boolean
)

/** 换歌时主色做 760ms 渐变，背景不会硬切。 */
@Composable
private fun rememberArtworkAccent(uri: String?, enabled: Boolean): ArtworkAccent {
    val context = LocalContext.current
    val primary = MaterialTheme.colorScheme.primary
    var extracted by remember { mutableStateOf<Color?>(null) }
    LaunchedEffect(uri, enabled) {
        extracted = null
        if (enabled) extracted = loadArtworkAccent(context, uri)
    }
    val target = extracted ?: primary
    val animated by animateColorAsState(
        target,
        tween(760, easing = FastOutSlowInEasing)
    )
    return ArtworkAccent(animated, extracted != null && enabled, enabled)
}

/**
 * 播放页背景与列表页共用同一组基底色，只在此基础上叠一层封面主色；
 * 这样页面之间切换不会跳色，同时每首歌有自己的视觉个性。
 */
@Composable
private fun playerBackdrop(accent: ArtworkAccent): Brush {
    val base = LocalAppBackdropColors.current
    if (!accent.enabled) return base.brush()
    val dark = LocalIsDarkTheme.current
    val strength = if (accent.fromArtwork) 1f else 0.32f
    return Brush.verticalGradient(
        listOf(
            blendColor(base.top, accent.color, (if (dark) 0.34f else 0.22f) * strength),
            blendColor(base.mid, accent.color, (if (dark) 0.15f else 0.09f) * strength),
            base.bottom
        )
    )
}

/**
 * 竖屏专属「QQ 音乐炫彩」沉浸背景：封面取色主导，顶部大面积高饱和扩散 + 斜向叠层，
 * 中部过渡到混合色，底部保留深色收底保证播控文字可读。
 * 只被竖屏调用；横屏仍用 [playerBackdrop]，互不影响。
 */
@Composable
private fun phoneBackdrop(accent: ArtworkAccent): Brush {
    val base = LocalAppBackdropColors.current
    val dark = LocalIsDarkTheme.current
    val strength = if (accent.fromArtwork) 1f else 0.30f
    val topColor = blendColor(base.top, accent.color, (if (dark) 0.50f else 0.38f) * strength)
    val midColor = blendColor(base.mid, accent.color, (if (dark) 0.24f else 0.16f) * strength)
    val lowColor = blendColor(base.bottom, accent.color, 0.10f * strength)
    // 轻微斜向（左上→右下）线性渐变，让光感不再规整居中，更接近主流播放器的流动渐变。
    // 用 linearGradient + 无穷坐标覆盖整屏，避免多段竖向渐变叠加导致重组。
    return Brush.linearGradient(
        colors = listOf(topColor, midColor, lowColor, base.bottom),
        start = Offset.Zero,
        end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY)
    )
}

/**
 * 文字可读性检查（Halftone 的「dynamic colours with checks that keep text readable」）：
 * 背景顶部越亮，前景越趋向深色；背景越暗则用浅色前景。取封面混合色与基底色的中间值判断，
 * 保证炫彩背景上歌名/歌词/播控文字都有足够对比度。
 */
@Composable
private fun phoneForeground(accent: ArtworkAccent): Color {
    val base = LocalAppBackdropColors.current
    val dark = LocalIsDarkTheme.current
    val strength = if (accent.fromArtwork) 1f else 0.30f
    val sample = blendColor(base.top, accent.color, (if (dark) 0.50f else 0.38f) * strength)
    // 感知亮度（sRGB 加权）
    val luminance = 0.2126f * sample.red + 0.7152f * sample.green + 0.0722f * sample.blue
    // 主题文字色始终作为对比基准：亮背景取深色文字，暗背景取浅色文字。
    return if (luminance > 0.55f) {
        if (dark) Color(0xFF121212) else MaterialTheme.colorScheme.onSurface
    } else {
        if (dark) Color(0xFFF5F5F7) else MaterialTheme.colorScheme.onSurface
    }
}

/**
 * 竖屏「独立播放页」——按用户确认的水纹彩胶宣传图重做：
 * 顶栏（收起∨ + 页面指示点 + 歌词/更多）→ 斜封面 + 水纹彩胶唱片并排 →
 * 歌名 + 音质/来源标签 → 双行歌词 → 交互图标行 → 进度条 → 播控行。
 * 深青绿玻璃质感背景（TEAL 主题种子 + 封面取色），功能全部用 NasMusic 真实能力。
 * 作为覆盖全屏的独立页存在（playerOpen 状态），不占五面板。
 */
@Composable
private fun WatercolorPlayerScreen(
    song: Song,
    state: PlaybackUiState,
    lyrics: Lyrics?,
    currentLine: Int,
    effectiveArtwork: String?,
    accent: ArtworkAccent,
    foreground: Color,
    backdrop: Brush,
    songActions: PhoneSongActions,
    playerVm: PlayerViewModel,
    onClose: () -> Unit,
    onExpandLyrics: () -> Unit,
    onReplaySearch: () -> Unit
) {
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableStateOf(0f) }
    // V-01：播放失败时给克制提示，5 秒后自动消失（不刺眼红框、有交代）。
    LaunchedEffect(state.error) {
        if (state.error != null) {
            kotlinx.coroutines.delay(5_000L)
            playerVm.clearError()
        }
    }
    val maxDuration = (state.durationMs.takeIf { it > 0 } ?: song.durationMs)
        .coerceAtLeast(1L).toFloat()
    val sliderValue = (if (dragging) dragValue else state.positionMs.toFloat()).coerceIn(0f, maxDuration)
    val playProgress = (sliderValue / maxDuration).coerceIn(0f, 1f)
    val modeLabel = when {
        state.shuffle -> "随机播放"
        state.repeatMode == Player.REPEAT_MODE_ONE -> "单曲循环"
        state.repeatMode == Player.REPEAT_MODE_ALL -> "列表循环"
        else -> "顺序播放"
    }
    val formatLabel = song.mimeType.substringAfterLast('/').ifBlank { "音频" }.uppercase()
    val qualityTag = qualityTagOf(song, formatLabel)

    Box(
        Modifier
            .fillMaxSize()
            .background(backdrop)
            .statusBarsPadding()
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp)
        ) {
            // 顶栏：收起∨ + 页面指示点 + 歌词 + 更多
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onClose, modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = "收起播放页",
                        tint = foreground.copy(alpha = 0.9f), modifier = Modifier.size(30.dp))
                }
                // 顶栏中间：当前歌曲名（用户要求三点改歌名），单行居中、省略号。
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(
                        song.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }
                IconButton(onClick = onExpandLyrics, modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Default.Lyrics, contentDescription = "歌词",
                        tint = foreground.copy(alpha = 0.9f), modifier = Modifier.size(22.dp))
                }
                IconButton(onClick = songActions.onSongInfo, modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Default.MoreVert, contentDescription = "更多",
                        tint = foreground.copy(alpha = 0.9f), modifier = Modifier.size(24.dp))
                }
            }

            // Hero：斜封面 + 水纹彩胶并排（占上半）
            BoxWithConstraints(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                // 略降上限腾出垂直空间给歌词区（用户要求歌词更舒展）。
                val discSize = minOf(maxWidth * 0.44f, maxHeight * 0.68f).coerceIn(150.dp, 280.dp)
                val offsetPx = with(LocalDensity.current) { discSize.toPx() * 0.20f }
                val coverShape = RoundedCornerShape(20.dp)
                // 斜封面（左后方）
                Box(
                    Modifier
                        .size(discSize * 0.74f)
                        .graphicsLayer { rotationZ = -8f }
                        .shadow(18.dp, coverShape, ambientColor = accent.color.copy(alpha = 0.45f))
                        .border(1.dp, Color.White.copy(alpha = 0.12f), coverShape)
                        .clip(coverShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (!effectiveArtwork.isNullOrBlank()) {
                        AsyncImage(model = effectiveArtwork, contentDescription = "专辑封面",
                            contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    } else {
                        Icon(Icons.Default.MusicNote, contentDescription = null,
                            tint = foreground.copy(alpha = 0.6f), modifier = Modifier.size(48.dp))
                    }
                }
                // 水纹彩胶（右前方）
                Box(Modifier.graphicsLayer { translationX = offsetPx }) {
                    WatercolorVinylDisc(
                        artwork = effectiveArtwork,
                        accent = accent.color,
                        foreground = foreground,
                        playing = state.isPlaying,
                        discSize = discSize
                    )
                }
            }

            // 歌名 + 音质/来源标签
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(song.title, style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold, color = foreground,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(song.artist.ifBlank { "未知歌手" }, style = MaterialTheme.typography.bodyMedium,
                        color = foreground.copy(alpha = 0.78f), maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(6.dp))
                    Surface(shape = RoundedCornerShape(5.dp), color = foreground.copy(alpha = 0.12f),
                        contentColor = foreground.copy(alpha = 0.8f)) {
                        Text(qualityTag, style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    SourceBadge(song)
                }
            }

            // 双行歌词（当前行亮、下一行淡）；无歌词时显示唱片占位，不留大片空白
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 200.dp)
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                PhoneHeroLyrics(lyrics, currentLine, foreground)
            }

            // 交互图标行：收藏 / 缓存 / 找歌词 / 定时 / 歌单
            Row(
                Modifier.fillMaxWidth().padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                val a = songActions
                val labels = listOf("收藏", "缓存", "找歌词", "定时", "歌单")
                val clicks = listOf(a.onToggleFavorite, a.onCache, a.onLyrics, a.onSleep, a.onPlaylist)
                val icons = listOf(Icons.Default.Favorite, Icons.Default.Cached,
                    Icons.Default.Lyrics, Icons.Default.Alarm, Icons.Default.Add)
                labels.forEachIndexed { index, label ->
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.18f))
                            .clickable(onClick = clicks[index])
                            .padding(4.dp),
                        verticalArrangement = Arrangement.Center
                    ) {
                        val resolved = if (index == 0 && !a.isFavorite) Icons.Default.FavoriteBorder else icons[index]
                        Icon(resolved, contentDescription = label,
                            tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        Text(label, style = MaterialTheme.typography.labelSmall,
                            color = foreground.copy(alpha = 0.78f), maxLines = 1, softWrap = false)
                    }
                }
            }

            // V-01：播放失败淡色提示 + 两种重试（不刺眼、可自动消失）。
            // 「重试」适合临时网络故障；「换源重搜」按歌名重新解析新直链，适合 token 失效。
            if (state.error != null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.error.copy(alpha = 0.10f))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        "播放失败",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.85f),
                        maxLines = 1
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "重试",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        modifier = Modifier.clickable(onClick = { playerVm.retry() })
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "换源重搜",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        modifier = Modifier.clickable(onClick = onReplaySearch)
                    )
                }
                Spacer(Modifier.height(4.dp))
            }

            // 进度条：01:12 — 滑块 — 04:30
            Slider(
                value = sliderValue,
                onValueChange = { dragging = true; dragValue = it },
                onValueChangeFinished = { playerVm.seekTo(dragValue.toLong()); dragging = false },
                valueRange = 0f..maxDuration,
                colors = SliderDefaults.colors(
                    thumbColor = foreground,
                    activeTrackColor = foreground.copy(alpha = 0.88f),
                    inactiveTrackColor = foreground.copy(alpha = 0.24f)
                ),
                modifier = Modifier.fillMaxWidth().height(18.dp)
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween) {
                Text(formatDuration(state.positionMs), style = MaterialTheme.typography.labelSmall,
                    color = foreground.copy(alpha = 0.76f))
                Text(formatDuration(state.durationMs.takeIf { it > 0 } ?: song.durationMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = foreground.copy(alpha = 0.76f))
            }

            // 播控行：循环 / 上一首 / 播放大圆钮 / 下一首 / 队列
            Row(
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    ModeButton(
                        label = modeLabel,
                        icon = when {
                            state.shuffle -> Icons.Default.Shuffle
                            state.repeatMode == Player.REPEAT_MODE_ONE -> Icons.Default.RepeatOne
                            else -> Icons.Default.Repeat
                        },
                        active = state.shuffle || state.repeatMode != Player.REPEAT_MODE_OFF,
                        size = 38.dp, iconRatio = 0.52f, foreground = foreground,
                        onClick = { playerVm.cyclePlayModeWithShuffle() }
                    )
                    Text(modeLabel, style = MaterialTheme.typography.labelSmall,
                        color = if (state.shuffle || state.repeatMode != Player.REPEAT_MODE_OFF)
                            MaterialTheme.colorScheme.primary else foreground.copy(alpha = 0.62f),
                        maxLines = 1, softWrap = false)
                }
                CircleButton(onClick = { playerVm.previous() }, size = 48.dp) {
                    Icon(Icons.Default.SkipPrevious, contentDescription = "上一首",
                        tint = foreground, modifier = Modifier.size(26.dp))
                }
                CircleButton(
                    onClick = { playerVm.playPause() }, size = 68.dp, filled = true,
                    playing = state.isPlaying, progress = playProgress
                ) {
                    Icon(if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (state.isPlaying) "暂停" else "播放",
                        tint = foreground, modifier = Modifier.size(34.dp))
                }
                CircleButton(onClick = { playerVm.next() }, size = 48.dp) {
                    Icon(Icons.Default.SkipNext, contentDescription = "下一首",
                        tint = foreground, modifier = Modifier.size(26.dp))
                }
                CircleButton(onClick = songActions.onQueue, size = 38.dp) {
                    Icon(Icons.Default.LibraryMusic, contentDescription = "队列",
                        tint = foreground.copy(alpha = 0.8f), modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

/**
 * 竖屏播放页（面板0），按 RetroMusicPlayer 参考图重做：
 * 大封面居中占上半 → 进度条(时间-滑块-时间) → 歌名大字 → 歌手小字 → 五个播控键 → 底部小图标行。
 * 干净布局、无中间空白、无自动切歌词 Hero；炫彩取色仅做背景，不喧宾夺主。
 */
@Composable
private fun RetroPlayerPane(
    song: Song,
    effectiveArtwork: String?,
    state: PlaybackUiState,
    accent: ArtworkAccent,
    foreground: Color,
    formatLabel: String,
    playing: Boolean,
    playerVm: PlayerViewModel,
    songActions: PhoneSongActions,
    onCollapse: () -> Unit,
    onExpandLyrics: () -> Unit
) {
    val coverShape = RoundedCornerShape(20.dp)
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableStateOf(0f) }
    val maxDuration = (state.durationMs.takeIf { it > 0 } ?: song.durationMs)
        .coerceAtLeast(1L).toFloat()
    val sliderValue = (if (dragging) dragValue else state.positionMs.toFloat()).coerceIn(0f, maxDuration)
    val playProgress = (sliderValue / maxDuration).coerceIn(0f, 1f)
    val modeLabel = when {
        state.shuffle -> "随机播放"
        state.repeatMode == Player.REPEAT_MODE_ONE -> "单曲循环"
        state.repeatMode == Player.REPEAT_MODE_ALL -> "列表循环"
        else -> "顺序播放"
    }
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // 大封面：居中、占可用高约 48%，圆角 + 悬浮投影，尺寸受窗口约束（矮屏不溢出）
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            val coverSize = minOf(maxWidth * 0.92f, maxHeight * 0.96f).coerceIn(160.dp, 420.dp)
            Box(
                Modifier
                    .size(coverSize)
                    .shadow(20.dp, coverShape,
                        ambientColor = accent.color.copy(alpha = 0.4f),
                        spotColor = accent.color.copy(alpha = 0.3f))
                    .border(1.dp, Color.White.copy(alpha = 0.10f), coverShape)
            ) {
                if (!effectiveArtwork.isNullOrBlank()) {
                    AsyncImage(
                        model = effectiveArtwork,
                        contentDescription = "专辑封面",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(coverSize).clip(coverShape)
                    )
                } else {
                    AnimatedCoverPlaceholder(
                        accent = accent.color, primary = accent.color,
                        foreground = foreground, playing = playing,
                        shape = coverShape, modifier = Modifier.size(coverSize)
                    )
                }
            }
        }
        // 进度条：时间 - 滑块 - 时间
        Slider(
            value = sliderValue,
            onValueChange = { dragging = true; dragValue = it },
            onValueChangeFinished = { playerVm.seekTo(dragValue.toLong()); dragging = false },
            valueRange = 0f..maxDuration,
            colors = SliderDefaults.colors(
                thumbColor = foreground,
                activeTrackColor = foreground.copy(alpha = 0.88f),
                inactiveTrackColor = foreground.copy(alpha = 0.22f)
            ),
            modifier = Modifier.fillMaxWidth().height(18.dp)
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(formatDuration(state.positionMs), style = MaterialTheme.typography.labelSmall,
                color = foreground.copy(alpha = 0.76f))
            Text(formatDuration(state.durationMs.takeIf { it > 0 } ?: song.durationMs),
                style = MaterialTheme.typography.labelSmall,
                color = foreground.copy(alpha = 0.76f))
        }
        Spacer(Modifier.height(10.dp))
        // 歌名大字 + 歌手小字（全局唯一歌名处）
        Text(song.title, style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold, color = foreground,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(song.artist.ifBlank { "未知歌手" }, style = MaterialTheme.typography.bodyMedium,
                color = foreground.copy(alpha = 0.72f), maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(6.dp))
            Surface(shape = RoundedCornerShape(5.dp),
                color = foreground.copy(alpha = 0.10f),
                contentColor = foreground.copy(alpha = 0.72f)) {
                Text(formatLabel, style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp))
            }
        }
        Spacer(Modifier.height(14.dp))
        // 五个播控键：模式 / 上一首 / 播放(大圆钮+进度环) / 下一首 / 随机(音量位)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                ModeButton(
                    label = modeLabel,
                    icon = when {
                        state.repeatMode == Player.REPEAT_MODE_ONE -> Icons.Default.RepeatOne
                        state.repeatMode == Player.REPEAT_MODE_ALL -> Icons.Default.Repeat
                        else -> Icons.Default.Repeat
                    },
                    active = state.repeatMode != Player.REPEAT_MODE_OFF,
                    size = 38.dp, iconRatio = 0.52f, foreground = foreground,
                    onClick = { playerVm.cyclePlayModeWithShuffle() }
                )
                Text(modeLabel, style = MaterialTheme.typography.labelSmall,
                    color = if (state.repeatMode != Player.REPEAT_MODE_OFF)
                        MaterialTheme.colorScheme.primary else foreground.copy(alpha = 0.62f),
                    maxLines = 1, softWrap = false)
            }
            CircleButton(onClick = { playerVm.previous() }, size = 48.dp) {
                Icon(Icons.Default.SkipPrevious, contentDescription = "上一首",
                    tint = foreground, modifier = Modifier.size(26.dp))
            }
            CircleButton(
                onClick = { playerVm.playPause() }, size = 68.dp, filled = true,
                playing = state.isPlaying, progress = playProgress
            ) {
                Icon(
                    if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (state.isPlaying) "暂停" else "播放",
                    tint = foreground, modifier = Modifier.size(34.dp)
                )
            }
            CircleButton(onClick = { playerVm.next() }, size = 48.dp) {
                Icon(Icons.Default.SkipNext, contentDescription = "下一首",
                    tint = foreground, modifier = Modifier.size(26.dp))
            }
            // 第五键：随机开关（替代音量，贴合参考图 循环/上一/播/下一/随机）
            CircleButton(onClick = { playerVm.toggleShuffle() }, size = 38.dp,
                active = state.shuffle) {
                Icon(Icons.Default.Shuffle, contentDescription = "随机播放",
                    tint = if (state.shuffle) MaterialTheme.colorScheme.primary
                    else foreground.copy(alpha = 0.72f),
                    modifier = Modifier.size(20.dp))
            }
        }
        Spacer(Modifier.height(12.dp))
        // 底部小图标行：收起 / 队列 / 收藏 / 歌词 / 更多
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onCollapse) {
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = "收起",
                    tint = foreground.copy(alpha = 0.72f), modifier = Modifier.size(24.dp))
            }
            IconButton(onClick = { songActions.onQueue() }) {
                Icon(Icons.Default.LibraryMusic, contentDescription = "播放队列",
                    tint = foreground.copy(alpha = 0.72f), modifier = Modifier.size(22.dp))
            }
            IconButton(onClick = songActions.onToggleFavorite) {
                Icon(if (song.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    contentDescription = "收藏",
                    tint = if (song.isFavorite) MaterialTheme.colorScheme.primary
                    else foreground.copy(alpha = 0.72f),
                    modifier = Modifier.size(22.dp))
            }
            IconButton(onClick = onExpandLyrics) {
                Icon(Icons.Default.Lyrics, contentDescription = "歌词",
                    tint = foreground.copy(alpha = 0.72f), modifier = Modifier.size(22.dp))
            }
            IconButton(onClick = songActions.onSongInfo) {
                Icon(Icons.Default.MoreVert, contentDescription = "歌曲信息",
                    tint = foreground.copy(alpha = 0.72f), modifier = Modifier.size(22.dp))
            }
        }
    }
}

/**
 * 竖屏五面板顶栏：五个文字按钮固定「音乐/搜索/音源/音效/设置」，当前页高亮，
 * 点击切页；与下方 HorizontalPager 左右滑动联动。无其它图标，保持主流 APP 的干净顶栏。
 */
@Composable
private fun PhonePagerTopBar(
    currentPane: Int,
    onPane: (Int) -> Unit,
    foreground: Color,
    alpha: Float,
    onDoubleFirst: () -> Unit = {}
) {
    // 首项按用户要求改名「音乐列表」（点歌进独立播放页的入口）
    val labels = listOf("音乐列表", "搜索", "音源", "音效", "设置")
    // 双击「音乐列表」回到列表顶部（旧版能力，重构后恢复）。
    var lastFirstTap by remember { mutableStateOf(0L) }
    Row(
        Modifier
            .fillMaxWidth()
            .graphicsLayer { this.alpha = alpha }
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        labels.forEachIndexed { index, label ->
            val selected = currentPane == index
            Box(
                Modifier
                    .weight(if (index == 0) 1.5f else 1f) // 首项「音乐列表」4 字给更宽空间防截断
                    .clip(RoundedCornerShape(50))
                    .background(
                        if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                        else Color.Transparent
                    )
                    .clickable(onClick = {
                        if (index == 0) {
                            val now = System.currentTimeMillis()
                            if (now - lastFirstTap < 300L) {
                                onDoubleFirst() // 双击：回列表顶部
                                lastFirstTap = 0L
                            } else {
                                lastFirstTap = now
                                onPane(index)
                            }
                        } else {
                            onPane(index)
                        }
                    })
                    .padding(vertical = 8.dp, horizontal = 2.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected) MaterialTheme.colorScheme.primary
                    else foreground.copy(alpha = 0.70f),
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

/** 竖屏 Hero 区三态：封面 / 水纹彩胶 / 歌词。默认彩胶态。 */
private enum class HeroMode { COVER, VINYL, LYRICS }

/**
 * 竖屏顶部栏（简化版）：左音乐列表入口、中间功能按键区（可左右滑动）、
 * 右侧歌词图标（展开全屏歌词页）+ 更多(···)菜单。
 * Hero 区不再手动切换——有歌词自动显示歌词，无歌词自动显示封面/唱片。
 */
@Composable
private fun PhoneTopBar(
    foreground: Color,
    alpha: Float,
    onBack: () -> Unit,
    onExpandLyrics: () -> Unit,
    onSheet: (PhoneSheet) -> Unit,
    // 歌曲操作：无歌时传 null，菜单里不显示这一段
    songActions: PhoneSongActions?
) {
    var moreExpanded by remember { mutableStateOf(false) }
    // 功能按键横向滚动状态 + 滑动动画位移（左右滑动时按键区轻微跟手反馈）
    val funcScroll = rememberScrollState()
    Row(
        Modifier
            .fillMaxWidth()
            .graphicsLayer { this.alpha = alpha }
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 左：音乐列表常驻入口（用户拍板"列表常驻"）。收起播放页仍可用系统返回键。
        IconButton(onClick = { onSheet(PhoneSheet.MUSIC) }, modifier = Modifier.size(44.dp)) {
            Icon(
                Icons.Default.List,
                contentDescription = "打开音乐列表",
                tint = foreground.copy(alpha = 0.9f),
                modifier = Modifier.size(28.dp)
            )
        }
        // 中：功能按键区（音源 / 音效 / 设置 / 去重 / 睡眠定时），可左右滑动，切换带按压动画。
        // 用户要求：原「封面/唱片/歌词」三态切换器去掉，这里改放功能按键并支持左右滑动手势。
        Row(
            Modifier
                .weight(1f)
                .horizontalScroll(funcScroll)
                .background(
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    RoundedCornerShape(50)
                )
                .padding(2.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 纯文字功能键（用户要求「只要字不要图片」）：去掉图标，三个标签都能完整显示不截断。
            val funcItems = listOf(
                "音源" to PhoneSheet.SOURCES,
                "音效" to PhoneSheet.SOUND,
                "设置" to PhoneSheet.SETTINGS
            )
            funcItems.forEach { (label, sheet) ->
                val interaction = remember { MutableInteractionSource() }
                val pressed by interaction.collectIsPressedAsState()
                val scale by animateFloatAsState(
                    targetValue = if (pressed) 0.90f else 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessHigh
                    ),
                    label = "topFuncScale"
                )
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .scale(scale)
                        .clickable(
                            onClick = { onSheet(sheet) },
                            interactionSource = interaction,
                            indication = null
                        )
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium,
                        color = foreground.copy(alpha = 0.82f),
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
        // 右：搜索常驻入口（用户拍板"搜索常驻"）+ 展开歌词页 + 更多(···)菜单
        IconButton(onClick = { onSheet(PhoneSheet.SEARCH) }, modifier = Modifier.size(40.dp)) {
            Icon(
                Icons.Default.Search,
                contentDescription = "搜索",
                tint = foreground.copy(alpha = 0.9f),
                modifier = Modifier.size(22.dp)
            )
        }
        IconButton(onClick = onExpandLyrics, modifier = Modifier.size(40.dp)) {
            Icon(
                Icons.Default.Lyrics,
                contentDescription = "展开歌词页",
                tint = foreground.copy(alpha = 0.9f),
                modifier = Modifier.size(22.dp)
            )
        }
        Box {
            IconButton(onClick = { moreExpanded = true }, modifier = Modifier.size(42.dp)) {
                Icon(
                    Icons.Default.MoreVert,
                    contentDescription = "更多",
                    tint = foreground.copy(alpha = 0.9f),
                    modifier = Modifier.size(24.dp)
                )
            }
            DropdownMenu(
                expanded = moreExpanded,
                onDismissRequest = { moreExpanded = false }
            ) {
                // 音乐列表/搜索已常驻顶栏，菜单不再重复；只留音源/音效/设置。
                val sheetItems = listOf(
                    Triple("音源", Icons.Default.Cloud, PhoneSheet.SOURCES),
                    Triple("音效", Icons.Default.GraphicEq, PhoneSheet.SOUND),
                    Triple("设置", Icons.Default.Settings, PhoneSheet.SETTINGS)
                )
                sheetItems.forEach { (label, icon, sheet) ->
                    DropdownMenuItem(
                        text = { Text(label) },
                        leadingIcon = { Icon(icon, contentDescription = null) },
                        onClick = { moreExpanded = false; onSheet(sheet) }
                    )
                }
                if (songActions != null) {
                    HorizontalDivider()
                    val a = songActions
                    DropdownMenuItem(text = { Text("歌曲信息") },
                        leadingIcon = { Icon(Icons.Default.Info, contentDescription = null) },
                        onClick = { moreExpanded = false; a.onSongInfo() })
                    DropdownMenuItem(text = { Text("播放队列") },
                        leadingIcon = { Icon(Icons.Default.LibraryMusic, contentDescription = null) },
                        onClick = { moreExpanded = false; a.onQueue() })
                    DropdownMenuItem(text = { Text("加入歌单") },
                        leadingIcon = { Icon(Icons.Default.Add, contentDescription = null) },
                        onClick = { moreExpanded = false; a.onPlaylist() })
                    // "歌词选择"已由图标行"找歌词"承载，此处不再重复。
                    DropdownMenuItem(text = { Text("睡眠定时") },
                        leadingIcon = { Icon(Icons.Default.Alarm, contentDescription = null) },
                        onClick = { moreExpanded = false; a.onSleep() })
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("刷新封面") },
                        onClick = { moreExpanded = false; a.onRefreshCover() })
                    DropdownMenuItem(text = { Text(if (a.isFavorite) "取消收藏" else "收藏") },
                        onClick = { moreExpanded = false; a.onToggleFavorite() })
                    DropdownMenuItem(text = { Text("离线缓存本曲") },
                        onClick = { moreExpanded = false; a.onCache() })
                }
            }
        }
    }
}

/** 竖屏歌曲操作回调集合：PhoneSongActionsRow 与「更多」菜单共用，避免逻辑分叉。 */
private data class PhoneSongActions(
    val isFavorite: Boolean,
    val onSongInfo: () -> Unit,
    val onQueue: () -> Unit,
    val onPlaylist: () -> Unit,
    val onLyrics: () -> Unit,
    val onSleep: () -> Unit,
    val onRefreshCover: () -> Unit,
    val onToggleFavorite: () -> Unit,
    val onCache: () -> Unit
)

/** 竖屏五个功能入口对应的弹出抽屉。 */
private enum class PhoneSheet { MUSIC, SEARCH, SOURCES, SOUND, SETTINGS }

/**
 * 竖屏通用抽屉容器：自绘遮罩 + 底部上滑动画，点遮罩 / 返回键关闭。
 * fullScreen=true（音乐列表）：占满全屏，标题栏带左返回按钮 + 右关闭按钮，支持从上往下拖拽返回。
 * 用 AnimatedVisibility 而非 ModalBottomSheet，避免与歌词展开页的手势/状态互相干扰。
 */
@Composable
private fun PhoneSheetHost(
    title: String,
    onClose: () -> Unit,
    fullScreen: Boolean = false,
    content: @Composable () -> Unit
) {
    BackHandler(onBack = onClose)
    // 全屏页下拉返回手势：仅从顶部区域向下拖动超过阈值即关闭
    val closeScope = rememberCoroutineScope()
    val closeOffset = remember { Animatable(0f) }
    val dragClose = if (fullScreen) Modifier.pointerInput(Unit) {
        detectVerticalDragGestures(
            onVerticalDrag = { change, dragAmount ->
                change.consume()
                closeScope.launch { closeOffset.snapTo((closeOffset.value + dragAmount).coerceAtLeast(0f)) }
            },
            onDragEnd = {
                if (closeOffset.value > 180f) {
                    closeScope.launch { closeOffset.animateTo(0f) }
                    onClose()
                } else {
                    closeScope.launch { closeOffset.animateTo(0f, spring()) }
                }
            }
        )
    } else Modifier
    Box(Modifier.fillMaxSize()) {
        // 遮罩：点击关闭，半透明保证底层播放器仍可辨识；全屏时不需要遮罩
        if (!fullScreen) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.48f))
                    .clickable(onClick = onClose, indication = null, interactionSource = remember { MutableInteractionSource() })
            )
        }
        AnimatedVisibility(
            visible = true,
            enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (fullScreen) Modifier.fillMaxSize() else Modifier.fillMaxHeight(0.86f))
                    .graphicsLayer { translationY = closeOffset.value },
                shape = if (fullScreen) RoundedCornerShape(0.dp) else RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 3.dp
            ) {
                Column(Modifier.fillMaxSize().then(if (fullScreen) Modifier.statusBarsPadding() else Modifier)) {
                    // 标题栏压缩为一行：左侧小返回箭头紧贴标题 + 中间把手 + 右侧关闭按钮。
                    // 不再用占空间的「← 返回」TextButton（用户要求），上方内容区随之上提。
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp, horizontal = 12.dp)
                            .then(dragClose),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            Modifier
                                .size(width = 38.dp, height = 4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f))
                        )
                        IconButton(
                            onClick = onClose,
                            modifier = Modifier.align(Alignment.CenterEnd)
                        ) {
                            Icon(
                                if (fullScreen) Icons.Default.Close else Icons.Default.KeyboardArrowDown,
                                contentDescription = "关闭",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Row(
                        Modifier.padding(horizontal = 12.dp, vertical = 0.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onClose, modifier = Modifier.size(28.dp)) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "返回",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Text(
                            title,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    HorizontalDivider(Modifier.padding(vertical = 6.dp, horizontal = 16.dp))
                    Box(Modifier.fillMaxSize().weight(1f)) { content() }
                }
            }
        }
    }
}

/**
 * 封面炫彩光晕：两层从封面取色派生的柔和大色斑，缓慢呼吸 + 漂移。
 * 所有动画只改 graphicsLayer 的 alpha / translation（不重组、不重绘背景），
 * 尺寸随封面约束，矮屏也不会溢出（受外层 BoxWithConstraints 限制）。
 */
@Composable
private fun CoverAura(accent: Color, size: Dp, playing: Boolean) {
    val infinite = rememberInfiniteTransition(label = "coverAura")
    val phase by infinite.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(14000, easing = LinearEasing), RepeatMode.Restart),
        label = "auraPhase"
    )
    val breathe by infinite.animateFloat(
        // 提高基线：真机上原 0.42~1.0 配合低 alpha 时，色斑与同色背景几乎无色差、看不出光晕。
        if (playing) 0.78f else 0.60f,
        if (playing) 1f else 0.88f,
        infiniteRepeatable(tween(3400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "auraBreathe"
    )
    val auraSize = size * 1.62f
    // graphicsLayer lambda 内无 Density，提前把漂移振幅换算成像素
    val driftPx = with(LocalDensity.current) { auraSize.toPx() }
    val phaseRad = phase * 2f * Math.PI.toFloat()
    Box(Modifier.size(auraSize), contentAlignment = Alignment.Center) {
        // 主色斑：随相位缓慢漂移
        Box(
            Modifier
                .size(auraSize)
                .graphicsLayer {
                    alpha = breathe * 0.78f
                    translationX = cos(phaseRad) * driftPx * 0.10f
                    translationY = sin(phaseRad) * driftPx * 0.07f
                }
                .background(
                    Brush.radialGradient(
                        // 中心用提亮混色，与同色背景拉开明度差，光环才看得见
                        listOf(
                            blendColor(accent, Color.White, 0.30f).copy(alpha = 0.90f),
                            accent.copy(alpha = 0.38f),
                            Color.Transparent
                        )
                    )
                )
        )
        // 次色斑：反相漂移，取色的高亮混色，形成层次
        Box(
            Modifier
                .size(auraSize * 0.82f)
                .graphicsLayer {
                    alpha = breathe * 0.60f
                    translationX = cos(phaseRad + Math.PI.toFloat()) * driftPx * 0.13f
                    translationY = sin(phaseRad + Math.PI.toFloat()) * driftPx * 0.09f
                }
                .background(
                    Brush.radialGradient(
                        listOf(
                            blendColor(accent, Color.White, 0.45f).copy(alpha = 0.82f),
                            accent.copy(alpha = 0.30f),
                            Color.Transparent
                        )
                    )
                )
        )
    }
}

/**
 * 竖屏水波纹光影：叠在背景之上的低透明度 Canvas——若干 radialGradient 椭圆色斑 +
 * 同心细弧，BlendMode.Screen，alpha≤0.10；随时间缓慢漂移 + 呼吸（graphicsLayer，不重组背景）。
 * 播放活动度 1、暂停 0.4。设置项可关（由调用方决定是否放置本组件）。
 */
@Composable
private fun WaterRippleOverlay(accent: Color, playing: Boolean) {
    val infinite = rememberInfiniteTransition(label = "waterRipple")
    val drift by infinite.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(16000, easing = LinearEasing), RepeatMode.Restart),
        label = "rippleDrift"
    )
    val breathe by infinite.animateFloat(
        0.7f, 1f,
        infiniteRepeatable(tween(13000, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "rippleBreathe"
    )
    val activity = if (playing) 1f else 0.4f
    val driftRad = drift * 2f * Math.PI.toFloat()
    Canvas(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = breathe * activity
                translationX = cos(driftRad) * size.width * 0.06f
                translationY = sin(driftRad) * size.height * 0.05f
                scaleX = 1f + 0.04f * breathe
                scaleY = scaleX
            }
    ) {
        val w = size.width
        val h = size.height
        // 3 个柔和椭圆色斑（radialGradient 拉伸成椭圆）
        val blobs = listOf(
            Triple(w * 0.24f, h * 0.20f, w * 0.55f),
            Triple(w * 0.78f, h * 0.34f, w * 0.48f),
            Triple(w * 0.52f, h * 0.72f, w * 0.60f)
        )
        blobs.forEach { (cx, cy, radius) ->
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(
                        accent.copy(alpha = 0.10f),
                        accent.copy(alpha = 0.04f),
                        Color.Transparent
                    ),
                    center = androidx.compose.ui.geometry.Offset(cx, cy),
                    radius = radius
                ),
                radius = radius,
                center = androidx.compose.ui.geometry.Offset(cx, cy)
            )
        }
        // 2~3 层同心细弧（克制，alpha 极低）
        val center = androidx.compose.ui.geometry.Offset(w * 0.5f, h * 0.42f)
        for (i in 1..3) {
            drawCircle(
                color = Color.White.copy(alpha = 0.05f),
                radius = minOf(w, h) * (0.18f + i * 0.12f),
                center = center,
                style = Stroke(width = 1.5f)
            )
        }
    }
}

/**
 * 竖屏专属「水纹彩胶」唱片（不改横屏 VinylDisc）：盘面用 sweepGradient 模拟放射水纹，
 * 叠加细纹路环与 1~2 层反光扇区，中心嵌封面（discSize*0.76）。旋转走 graphicsLayer.rotationZ，
 * 4200ms/圈，暂停即停；竖屏态不显示唱臂。
 */
@Composable
private fun WatercolorVinylDisc(
    artwork: String?,
    accent: Color,
    foreground: Color,
    playing: Boolean,
    discSize: Dp,
    modifier: Modifier = Modifier
) {
    val rotation = rememberVinylRotation(playing)
    // 盘面主色阶：深 → 亮 → 近白 → 亮 → 深，形成放射水纹彩胶
    val deep = blendColor(accent, Color.Black, 0.42f)
    val light = blendColor(accent, Color.White, 0.22f)
    val nearWhite = blendColor(accent, Color.White, 0.72f)
    val sweep = Brush.sweepGradient(
        listOf(deep, light, nearWhite, light, deep)
    )
    Box(
        modifier
            .size(discSize)
            .graphicsLayer { rotationZ = rotation }
            .clip(CircleShape)
            .background(sweep)
    ) {
        // 盘面：细纹路环 + 反光扇区，随盘一起旋转
        Canvas(Modifier.matchParentSize()) {
            val r = size.minDimension / 2f
            val c = androidx.compose.ui.geometry.Offset(r, r)
            // 细密纹路（透明度略低）
            for (i in 1..18) {
                val frac = i / 19f * 0.92f + 0.40f
                drawCircle(
                    color = Color.Black.copy(alpha = 0.10f),
                    radius = r * frac,
                    center = c,
                    style = Stroke(width = 1f)
                )
            }
            // 反光扇区：两层 sweepGradient 的细弧（用 drawArc + 角度范围模拟）
            drawArc(
                brush = Brush.sweepGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.20f), Color.Transparent)),
                startAngle = 200f, sweepAngle = 70f, useCenter = false,
                topLeft = androidx.compose.ui.geometry.Offset.Zero,
                size = size,
                style = Stroke(width = r * 0.16f)
            )
            drawArc(
                brush = Brush.sweepGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.12f), Color.Transparent)),
                startAngle = 20f, sweepAngle = 50f, useCenter = false,
                topLeft = androidx.compose.ui.geometry.Offset.Zero,
                size = size,
                style = Stroke(width = r * 0.10f)
            )
            // 中心挖孔暗环
            drawCircle(color = Color.Black.copy(alpha = 0.18f), radius = r * 0.385f, center = c)
        }
        // 中心封面（discSize*0.76 直径，随盘旋转）：有封面用图，无封面用音符占位
        val centerSize = discSize * 0.76f
        Box(Modifier.matchParentSize(), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(centerSize)
                    .clip(CircleShape)
                    .border(2.dp, Color.White.copy(alpha = 0.16f), CircleShape)
            ) {
                if (!artwork.isNullOrBlank()) {
                    AsyncImage(
                        model = artwork,
                        contentDescription = "唱片中心封面",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Box(
                        Modifier.fillMaxSize().background(blendColor(accent, Color.Black, 0.30f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.MusicNote,
                            contentDescription = null,
                            tint = foreground.copy(alpha = 0.7f),
                            modifier = Modifier.size(centerSize * 0.3f)
                        )
                    }
                }
            }
            // 轴孔
            Box(
                Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF1A1A1A))
                    .border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape)
            )
        }
    }
}

/**
 * 彩胶旋转角：播放时按 4200ms/圈匀速累积；暂停时定格在当前角度（不回零、不继续转）。
 * 用可变状态累加角度，避免重组整页；仅在旋转角变化时触发 graphicsLayer 重绘。
 */
@Composable
private fun rememberVinylRotation(playing: Boolean): Float {
    var angle by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing) {
        if (!playing) return@LaunchedEffect
        while (true) {
            delay(16L)
            angle = (angle + 360f / 4200f * 16f) % 360f
        }
    }
    return angle
}

/**
 * 竖屏单页主体：大封面 → 歌名/歌手/专辑/音质副标题 → 歌词列表，整体一次垂直滚动。
 * 歌词渲染直接复用 [CombinedLyrics]（当前行高亮 + 自动跟随由外部 listState 驱动），
 * 不重写业务逻辑。封面按窗口可用宽高自适应，避免矮屏把歌词挤出可视区。
 */
@Composable
private fun PhoneNowPlayingPage(
    song: Song,
    effectiveArtwork: String?,
    lyrics: Lyrics?,
    currentLine: Int,
    foreground: Color,
    formatLabel: String,
    listState: LazyListState,
    accent: ArtworkAccent,
    playing: Boolean,
    songActions: PhoneSongActions
) {
    val coverShape = RoundedCornerShape(20.dp)
    // Hero 自动判断：有歌词显示歌词，没歌词显示封面/唱片（用户要求简化，去掉手动三态切换）。
    val hasLyrics = lyrics != null && lyrics.lines.isNotEmpty()
    val effectiveHeroMode = if (hasLyrics) HeroMode.LYRICS else HeroMode.VINYL
    // 外层 Column：Hero 固定在上方不随滚动；下方 meta/图标/歌词放进可滚动 LazyColumn。
    Column(Modifier.fillMaxSize()) {
        // ===== 固定 Hero 区（有歌词自动显示歌词 / 无歌词显示唱片）=====
        // 下方歌词区已移除，Hero 占满剩余空间（weight 1f），唱片按可用高度放大填满，消除中间空白。
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 16.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            // 唱片尺寸按可用宽高中较小值定，填满 Hero 区又不溢出。
            val discSize = when (effectiveHeroMode) {
                HeroMode.VINYL -> minOf(maxWidth * 0.72f, maxHeight * 0.82f).coerceIn(180.dp, 420.dp)
                else -> minOf(maxWidth * 0.72f, maxHeight * 0.82f).coerceIn(180.dp, 420.dp)
            }
            Box(
                Modifier.fillMaxWidth().fillMaxHeight(),
                contentAlignment = Alignment.Center
            ) {
            Crossfade(targetState = effectiveHeroMode, animationSpec = tween(300), label = "heroMode") { mode ->
                when (mode) {
                    HeroMode.COVER -> {
                        // 封面态：居中大封面 + CoverAura（保留单页观感）
                        val coverSize = discSize
                            Box(Modifier.size(coverSize), contentAlignment = Alignment.Center) {
                                CoverAura(accent = accent.color, size = coverSize, playing = playing)
                                Box(
                                    Modifier
                                        .size(coverSize)
                                        .shadow(18.dp, coverShape,
                                            ambientColor = accent.color.copy(alpha = 0.45f),
                                            spotColor = accent.color.copy(alpha = 0.35f))
                                        .border(1.dp, Color.White.copy(alpha = 0.10f), coverShape)
                                ) {
                                    if (!effectiveArtwork.isNullOrBlank()) {
                                        AsyncImage(
                                            model = effectiveArtwork,
                                            contentDescription = "专辑封面",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.size(coverSize).clip(coverShape)
                                        )
                                    } else {
                                        AnimatedCoverPlaceholder(
                                            accent = accent.color, primary = accent.color,
                                            foreground = foreground, playing = playing,
                                            shape = coverShape, modifier = Modifier.size(coverSize)
                                        )
                                    }
                                }
                            }
                        }
                        HeroMode.VINYL -> {
                            // 彩胶态（默认）：左侧斜置封面 + 右侧水纹彩胶，叠放像参考图
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                // 斜置封面（在彩胶左后方，rotationZ=-8°，悬浮投影）
                                Box(
                                    Modifier
                                        .size(discSize * 0.72f)
                                        .graphicsLayer { rotationZ = -8f }
                                        .shadow(18.dp, coverShape,
                                            ambientColor = accent.color.copy(alpha = 0.45f))
                                        .border(1.dp, Color.White.copy(alpha = 0.12f), coverShape)
                                        .clip(coverShape)
                                        .then(
                                            if (!effectiveArtwork.isNullOrBlank()) Modifier
                                            else Modifier.background(accent.color.copy(alpha = 0.25f))
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (!effectiveArtwork.isNullOrBlank()) {
                                        AsyncImage(
                                            model = effectiveArtwork,
                                            contentDescription = "专辑封面",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Icon(Icons.Default.MusicNote, contentDescription = null,
                                            tint = foreground.copy(alpha = 0.6f),
                                            modifier = Modifier.size(48.dp))
                                    }
                                }
                                // 彩胶叠在封面右侧
                                val vinylOffsetPx = with(LocalDensity.current) { discSize.toPx() * 0.22f }
                                Box(Modifier.graphicsLayer { translationX = vinylOffsetPx }) {
                                    WatercolorVinylDisc(
                                        artwork = effectiveArtwork,
                                        accent = accent.color,
                                        foreground = foreground,
                                        playing = playing,
                                        discSize = discSize
                                    )
                                }
                            }
                        }
                        HeroMode.LYRICS -> {
                            // 歌词态：双行放大歌词（当前行 + 下一行），点击/上滑进全屏歌词页
                            PhoneHeroLyrics(lyrics, currentLine, foreground)
                        }
                    }
                }
            }
            } // 固定高度 Box
        // ===== 下方信息区：歌名 / 歌手标签 / 图标行（歌词已并入 Hero，不再重复）=====
        Column(
            Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // 全局唯一歌名处：中部 Hero 下方（24sp SemiBold）。底部播控区不再显示歌名。
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    song.title,
                    style = MaterialTheme.typography.titleLarge, // 24sp 级
                    fontWeight = FontWeight.SemiBold,
                    color = foreground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(3.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        song.artist.ifBlank { "未知歌手" },
                        style = MaterialTheme.typography.bodyMedium, // 13sp 级
                        color = foreground.copy(alpha = 0.82f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(Modifier.width(6.dp))
                    // 音质标签（FLAC/320K/128K，来自 bitrate/mimeType）
                    val qualityTag = qualityTagOf(song, formatLabel)
                    Surface(
                        shape = RoundedCornerShape(5.dp),
                        color = foreground.copy(alpha = 0.10f),
                        contentColor = foreground.copy(alpha = 0.72f)
                    ) {
                        Text(
                            qualityTag,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    // 来源徽标
                    SourceBadge(song)
                }
            }
        // 交互图标行：收藏 / 缓存 / 找歌词 / 定时 / 歌单，复用同一份 songActions。
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val a = songActions
                // 每个图标项：显示名 + 点击动作；收藏图标按状态在下方替换。
                // 文案去重 + 防截断：图标行用 2 字短标签「缓存」+ Cached 图标（区别于下载/保存），
                // ⋮ 菜单里保留全称「离线缓存本曲」；「找歌词」与切 Hero 态的"歌词"区分。
                val labels = listOf("收藏", "缓存", "找歌词", "定时", "歌单")
                val clicks = listOf(a.onToggleFavorite, a.onCache, a.onLyrics, a.onSleep, a.onPlaylist)
                val icons = listOf(
                    Icons.Default.Favorite, Icons.Default.Cached,
                    Icons.Default.Lyrics, Icons.Default.Alarm, Icons.Default.Add
                )
                labels.forEachIndexed { index, label ->
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                            .clickable(onClick = clicks[index])
                            .padding(4.dp),
                        verticalArrangement = Arrangement.Center
                    ) {
                        val resolvedIcon = if (index == 0 && !a.isFavorite) Icons.Default.FavoriteBorder
                        else icons[index]
                        Icon(resolvedIcon, contentDescription = label,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp))
                        Text(label, style = MaterialTheme.typography.labelSmall,
                            color = foreground.copy(alpha = 0.72f), maxLines = 1, softWrap = false)
                    }
                }
            }
        }
        // 说明（用户要求简化）：歌词已由 Hero 自动承载——有歌词显示歌词、无歌词显示封面/唱片。
        // 下方不再重复渲染歌词区，避免同一屏出现两处歌词；上滑仍可进全屏歌词页。
    } // Column 外层（Hero 占满 + 信息区）
}

/** 音质标签：无损格式→FLAC，否则按码率分档 320K/128K。 */
private fun qualityTagOf(song: Song, formatLabel: String): String {
    val ext = song.mimeType.substringAfterLast('/', "").lowercase()
    if (ext in setOf("flac", "wav", "ape", "m4a", "dsf")) return "FLAC"
    val kbps = song.bitrate / 1000
    return when {
        kbps >= 300 -> "320K"
        kbps in 1..299 -> "128K"
        formatLabel == "MP3" -> "MP3"
        else -> formatLabel
    }
}

/** 歌词态 Hero：双行放大歌词（当前行 + 下一行），当前行高亮、下一行 55% 透明。 */
@Composable
private fun PhoneHeroLyrics(lyrics: Lyrics?, currentLine: Int, foreground: Color) {
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        if (lyrics == null) {
            // 无歌词时 Hero 歌词态回退为音符号占位，不再显示"暂无歌词"文字
            // （下方歌词区有唯一的可点空态卡片，避免两处重复文字）。
            Icon(
                Icons.Default.MusicNote,
                contentDescription = null,
                tint = foreground.copy(alpha = 0.35f),
                modifier = Modifier.size(72.dp)
            )
            return@Column
        }
        val cur = lyrics.lines.getOrNull(currentLine)?.text.orEmpty()
        val next = lyrics.lines.getOrNull(currentLine + 1)?.text.orEmpty()
        Crossfade(targetState = cur, animationSpec = tween(320), label = "heroLyricCur") { text ->
            Text(
                text.ifBlank { "♪" },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = foreground,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 12.dp)
            )
        }
        if (next.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Crossfade(targetState = next, animationSpec = tween(320), label = "heroLyricNext") { text ->
                Text(
                    text,
                    style = MaterialTheme.typography.titleMedium,
                    color = foreground.copy(alpha = 0.55f),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
            }
        }
    }
}

/** 抽屉标题。 */
private fun PhoneSheet.title(): String = when (this) {
    PhoneSheet.MUSIC -> "音乐列表"
    PhoneSheet.SEARCH -> "搜索"
    PhoneSheet.SOURCES -> "网络音源"
    PhoneSheet.SOUND -> "音效"
    PhoneSheet.SETTINGS -> "设置"
}

/**
 * 竖屏设置抽屉顶部的「歌曲操作」快捷入口。
 * 复用横屏「更多」菜单同一套 onClick 逻辑：歌曲信息 / 播放队列 / 加入歌单 /
 * 歌词选择 / 睡眠定时，并带上刷新封面 / 收藏 / 缓存本曲。
 * 横向可滚动，320dp 窄屏也能滑到最右项。
 */
@Composable
private fun PhoneSongActionsRow(
    song: Song,
    isFavorite: Boolean,
    onSongInfo: () -> Unit,
    onQueue: () -> Unit,
    onPlaylist: () -> Unit,
    onLyrics: () -> Unit,
    onSleep: () -> Unit,
    onRefreshCover: () -> Unit,
    onToggleFavorite: () -> Unit,
    onCache: () -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        Text(
            "歌曲操作 · ${song.title}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            data class Action(val label: String, val icon: ImageVector, val onClick: () -> Unit)
            val actions = listOf(
                Action("歌曲信息", Icons.Default.Info, onSongInfo),
                Action("播放队列", Icons.Default.LibraryMusic, onQueue),
                Action("加入歌单", Icons.Default.Add, onPlaylist),
                Action("歌词选择", Icons.Default.MusicNote, onLyrics),
                Action("睡眠定时", Icons.Default.Alarm, onSleep),
                Action("刷新封面", Icons.Default.Refresh, onRefreshCover),
                Action(if (isFavorite) "取消收藏" else "收藏",
                    if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder, onToggleFavorite),
                Action("缓存本曲", Icons.Default.Download, onCache)
            )
            actions.forEachIndexed { index, action ->
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                        .clickable(onClick = action.onClick)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        action.icon,
                        contentDescription = action.label,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        action.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                if (index < actions.lastIndex) Spacer(Modifier.width(8.dp))
            }
        }
    }
}

/**
 * 抽屉内容：五个功能入口的 Composable 保持原样复用，仅承载容器从 Pager 换成抽屉。
 * 搜索抽屉沿用 SearchResultsPanel 内部「不显示任何文字提示」的既有约定。
 */
@Composable
private fun PhoneSheetContent(
    sheet: PhoneSheet,
    vm: MainViewModel,
    playerVm: PlayerViewModel,
    nav: NavController,
    musicFilter: Int,
    onFilterChange: (Int) -> Unit,
    musicListState: LazyListState,
    onClose: () -> Unit,
    onOpenSound: () -> Unit,
    onOpenDedupe: () -> Unit,
    /** 设置抽屉顶部的歌曲操作区（歌曲信息/队列/歌单/歌词/定时等），由竖屏注入以复用 dialog。 */
    songActionRow: @Composable () -> Unit = {}
) {
    when (sheet) {
        PhoneSheet.MUSIC -> {
            val songs by vm.songs.collectAsStateWithLifecycle()
            val state by playerVm.state.collectAsStateWithLifecycle()
            PlayerMusicListPanel(
                songs, state, vm, playerVm,
                filter = musicFilter,
                onFilterChange = onFilterChange,
                listState = musicListState
            )
        }
        PhoneSheet.SEARCH -> {
            val query by vm.query.collectAsStateWithLifecycle()
            Column(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 2.dp)) {
                AppSearchBar(
                    query = query,
                    onQueryChange = { vm.setQuery(it) },
                    onSearch = { if (it.isNotBlank()) vm.rememberSearch(it) },
                    modifier = Modifier.fillMaxWidth()
                )
                Box(Modifier.weight(1f)) {
                    SearchResultsPanel(vm, playerVm, onPicked = onClose)
                }
            }
        }
        PhoneSheet.SOURCES -> Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            NasSourcesSection(vm, nav)
        }
        PhoneSheet.SOUND -> SoundEffectScreen(vm, onBack = onClose, embedded = true)
        PhoneSheet.SETTINGS -> Column(Modifier.fillMaxSize()) {
            // 歌曲操作快捷入口：让竖屏也能触达歌曲信息/队列/歌单/歌词/定时等 dialog，
            // 复用横屏「更多」菜单同一套 onClick 逻辑，不新造业务逻辑。
            songActionRow()
            Box(Modifier.weight(1f).fillMaxWidth()) {
                SettingsScreen(
                    vm, playerVm, nav,
                    onOpenSound = onOpenSound,
                    onOpenDedupe = onOpenDedupe
                )
            }
        }
    }
}

/** 播放页内展开的搜索浮层，不额外占屏幕、不新增导航页。 */
@Composable
private fun PlayerSearchOverlay(
    vm: MainViewModel,
    playerVm: PlayerViewModel,
    onClose: () -> Unit
) {
    val query by vm.query.collectAsStateWithLifecycle()
    BackHandler(onBack = onClose)
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f)
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "关闭搜索")
                }
                AppSearchBar(
                    query = query,
                    onQueryChange = { vm.setQuery(it) },
                    onSearch = { if (it.isNotBlank()) vm.rememberSearch(it) },
                    modifier = Modifier.weight(1f).padding(start = 4.dp)
                )
            }
            Box(Modifier.weight(1f)) {
                SearchResultsPanel(vm, playerVm, onPicked = onClose)
            }
        }
    }
}

@Composable
fun PlayerScreen(
    vm: MainViewModel,
    playerVm: PlayerViewModel,
    nav: NavController,
    onBack: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSources: () -> Unit = {},
    onOpenSound: () -> Unit = {},
    onOpenDedupe: () -> Unit = {}
) {
    // 车机 / 宽屏横屏走左右双栏；手机竖屏保留原版沉浸式单列布局。
    if (LocalCarMetrics.current.enabled) {
        CarPlayerScreen(vm, playerVm, onBack, onOpenLibrary, onOpenSettings, onOpenSources, onOpenSound, onOpenDedupe)
    } else {
        PhonePlayerScreen(vm, playerVm, nav, onBack, onOpenLibrary, onOpenSettings, onOpenSources, onOpenSound, onOpenDedupe)
    }
}

/**
 * 手机竖屏：主流 APP 五面板形态——顶栏五个文字按钮固定 + 中间内容区左右滑动切换
 * （音乐播放页 / 搜索 / 音源 / 音效 / 设置），循环滑动。播放页按 RetroMusicPlayer 参考图
 * 做干净布局：大封面 + 进度 + 歌名 + 歌手 + 五个播控键 + 底部小图标行。
 * 横屏 CarPlayerScreen 走另一分支，本函数零影响。
 */
@Composable
@Suppress("UNUSED_PARAMETER")
private fun PhonePlayerScreen(
    vm: MainViewModel,
    playerVm: PlayerViewModel,
    nav: NavController,
    onBack: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSources: () -> Unit = {},
    onOpenSound: () -> Unit = {},
    onOpenDedupe: () -> Unit = {}
) {
    val state by playerVm.state.collectAsStateWithLifecycle()
    val lyrics by playerVm.lyrics.collectAsStateWithLifecycle()
    val tags by playerVm.audioTags.collectAsStateWithLifecycle()
    val candidates by playerVm.lyricCandidates.collectAsStateWithLifecycle()
    val lyricsBusy by playerVm.lyricsBusy.collectAsStateWithLifecycle()
    val song = state.currentSong
    val settings by vm.settingsState.collectAsStateWithLifecycle()
    val coverOverrides by playerVm.coverOverrides.collectAsStateWithLifecycle()
    val effectiveArtwork = song?.let { coverOverrides[it.id] ?: it.artworkUri }

    // 取色/背景（竖屏专属炫彩），切歌 760ms 渐变不硬切。
    val accent = rememberArtworkAccent(effectiveArtwork, settings.playerColorSource == "ARTWORK")
    val backdrop = phoneBackdrop(accent)
    val foreground = phoneForeground(accent)

    // dialog 状态（保留全部历史修复入口）
    var showDetails by remember { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }
    var showPlaylist by remember { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }
    var showLyrics by remember { mutableStateOf(false) }
    // 独立播放页开关：从音乐列表点歌进入，收起/返回回到列表（保留 Pager 位置）。
    var playerOpen by remember { mutableStateOf(false) }

    // 歌词展开页（上滑展开全屏歌词），保留历史手势与动画。
    val sheetScope = rememberCoroutineScope()
    val sheetAnim = remember { Animatable(0f) }
    var sheetProgress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        snapshotFlow { sheetAnim.value }.collect { sheetProgress = it }
    }
    val sheetRangePx = with(LocalDensity.current) {
        LocalConfiguration.current.screenHeightDp.dp.toPx() * 0.62f
    }
    val expandSheet = {
        sheetScope.launch { sheetAnim.animateTo(1f, tween(300, easing = FastOutSlowInEasing)) }
        Unit
    }
    val collapseSheet = {
        sheetScope.launch { sheetAnim.animateTo(0f, tween(260, easing = FastOutSlowInEasing)) }
        Unit
    }
    val lyricPosition by playerVm.lyricsPositionMs.collectAsStateWithLifecycle()
    val currentLine = lyrics?.indexAt(lyricPosition) ?: -1
    val lyricsListState = rememberLazyListState()
    rememberLyricsAutoFollow(lyricsListState, currentLine, sheetProgress > 0.99f && lyrics?.synced == true)

    // 五面板 Pager 状态提升到 song 判断之外，切歌/重组不重建、不跳页。
    val loopPages = 5 * 1000
    val pagerState = rememberPagerState(initialPage = loopPages / 2, pageCount = { loopPages })
    val currentPane = pagerState.currentPage % 5
    val paneScope = rememberCoroutineScope()
    val goPane: (Int) -> Unit = { index ->
        val current = pagerState.currentPage
        var delta = index - (current % 5)
        if (delta > 2) delta -= 5
        if (delta < -2) delta += 5
        paneScope.launch { pagerState.animateScrollToPage(current + delta) }
    }

    // R2：单一互斥返回键（必须放在 currentPane/goPane 定义之后）。
    // 优先级：独立播放页→收起；歌词展开→收起；非音乐列表面板→回音乐列表；已在音乐列表→交给上层退出。
    // 绝不让两个 enabled handler 并存。
    BackHandler(enabled = true) {
        when {
            playerOpen -> playerOpen = false
            sheetProgress > 0.5f -> collapseSheet()
            currentPane != 0 -> goPane(0)
            else -> onBack()
        }
    }

    // 音乐列表筛选/滚动位置提升，切面板不丢失。
    var musicFilter by remember { mutableStateOf(0) }
    val musicListState = rememberLazyListState()

    // 歌曲操作回调集合（R1：更多菜单/设置页歌曲操作行共用）。
    val songActions = PhoneSongActions(
        isFavorite = song?.isFavorite == true,
        onSongInfo = { showDetails = true },
        onQueue = { showQueue = true },
        onPlaylist = { showPlaylist = true },
        onLyrics = { song?.let { playerVm.searchLyrics(it) }; showLyrics = true },
        onSleep = { showSleep = true },
        onRefreshCover = { song?.let { playerVm.refreshCover(it) } },
        onToggleFavorite = { song?.let { playerVm.toggleFavorite(it) } },
        onCache = { playerVm.cacheCurrentSong() }
    )

    Box(
        Modifier
            .fillMaxSize()
            .background(backdrop)
    ) {
        if (settings.waterRipple) {
            WaterRippleOverlay(accent = accent.color, playing = state.isPlaying)
        }
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                // P2-01：横屏通知冷启动直进 player 路由时，五面板顶栏需避开侧边系统导航栏；
                // 竖屏水平 inset=0，零副作用（与 AppNav/DiscoverScreen 口径一致）。
                .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal))
        ) {
            // 顶栏：五个文字按钮固定，当前页高亮，点击切页。
            PhonePagerTopBar(
                currentPane = currentPane,
                onPane = { goPane(it) },
                foreground = foreground,
                alpha = 1f - sheetProgress,
                onDoubleFirst = {
                    paneScope.launch { musicListState.animateScrollToItem(0) }
                }
            )

            // 五个面板占满内容区，左右滑动切换，循环。
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                userScrollEnabled = true
            ) { virtualPage ->
                when (((virtualPage % 5) + 5) % 5) {
                    0 -> {
                        // 面板0「音乐列表」：歌曲列表（来源筛选 + A-Z 索引），点歌进独立播放页。
                        val paneSongs by vm.songs.collectAsStateWithLifecycle()
                        val paneState by playerVm.state.collectAsStateWithLifecycle()
                        PlayerMusicListPanel(
                            paneSongs, paneState, vm, playerVm,
                            filter = musicFilter,
                            onFilterChange = { musicFilter = it },
                            listState = musicListState,
                            onSongPicked = { playerOpen = true }
                        )
                    }
                    1 -> {
                        // 面板1 搜索：搜索框 + SearchResultsPanel（原样）
                        val query by vm.query.collectAsStateWithLifecycle()
                        Column(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 2.dp)) {
                            AppSearchBar(
                                query = query,
                                onQueryChange = { vm.setQuery(it) },
                                onSearch = { if (it.isNotBlank()) vm.rememberSearch(it) },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Box(Modifier.weight(1f)) {
                                SearchResultsPanel(vm, playerVm)
                            }
                        }
                    }
                    2 -> Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        // 面板2 音源
                        NasSourcesSection(vm, nav)
                    }
                    3 -> SoundEffectScreen(vm, onBack = { goPane(0) }, embedded = true)
                    4 -> Column(Modifier.fillMaxSize()) {
                        // 面板4 设置：顶部歌曲操作行（R1 保留）+ 设置页
                        if (song != null) {
                            PhoneSongActionsRow(
                                song = song,
                                isFavorite = song.isFavorite,
                                onSongInfo = songActions.onSongInfo,
                                onQueue = songActions.onQueue,
                                onPlaylist = songActions.onPlaylist,
                                onLyrics = songActions.onLyrics,
                                onSleep = songActions.onSleep,
                                onRefreshCover = songActions.onRefreshCover,
                                onToggleFavorite = songActions.onToggleFavorite,
                                onCache = songActions.onCache
                            )
                        }
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            SettingsScreen(
                                vm, playerVm, nav,
                                onOpenSound = { goPane(3) },
                                onOpenDedupe = onOpenDedupe
                            )
                        }
                    }
                }
            }

            // 迷你播放条：切面板音乐不中断，点它进独立播放页（所有面板常驻，有歌时）。
            if (song != null) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .clickable(onClick = { playerOpen = true })
                ) {
                    MiniPlayer(
                        state = state,
                        onOpen = { playerOpen = true },
                        onPlayPause = { playerVm.playPause() },
                        onNext = { playerVm.next() }
                    )
                }
            }

            // 上滑展开的全屏歌词页：覆盖内容区，迷你条/顶栏淡出。
            if (sheetProgress > 0f) {
                val dismissGesture = Modifier.pointerInput(Unit) {
                    detectSheetVerticalDrag(
                        upward = false,
                        canStart = {
                            lyricsListState.firstVisibleItemIndex == 0 &&
                                lyricsListState.firstVisibleItemScrollOffset == 0
                        },
                        onDrag = { dy ->
                            sheetScope.launch {
                                sheetAnim.snapTo((sheetAnim.value - dy / sheetRangePx).coerceIn(0f, 1f))
                            }
                        },
                        onRelease = {
                            sheetScope.launch {
                                sheetAnim.animateTo(
                                    if (sheetAnim.value > 0.62f) 1f else 0f,
                                    tween(240, easing = FastOutSlowInEasing)
                                )
                            }
                        }
                    )
                }
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            translationY = (1f - sheetProgress) * size.height
                            alpha = (sheetProgress * 2f).coerceAtMost(1f)
                        }
                        .background(backdrop)
                        .then(dismissGesture)
                ) {
                    NowPlayingLyricsPage(
                        lyrics = lyrics,
                        currentLine = currentLine,
                        listState = lyricsListState,
                        foreground = foreground,
                        onCollapse = collapseSheet
                    )
                }
            }
        }
        // ===== 独立播放页：覆盖全屏（水纹彩胶图样式），收起/返回回到列表 =====
        if (playerOpen && song != null) {
            AnimatedVisibility(
                visible = true,
                enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                exit = slideOutVertically(targetOffsetY = { it }) + fadeOut()
            ) {
                WatercolorPlayerScreen(
                    song = song,
                    state = state,
                    lyrics = lyrics,
                    currentLine = currentLine,
                    effectiveArtwork = effectiveArtwork,
                    accent = accent,
                    foreground = foreground,
                    backdrop = backdrop,
                    songActions = songActions,
                    playerVm = playerVm,
                    onClose = { playerOpen = false },
                    onExpandLyrics = expandSheet,
                    onReplaySearch = { vm.replayCurrentBySearch() }
                )
            }
        }
    }

    // ===== 历史 dialog（原样保留）=====
    if (song != null) {
        if (showDetails) {
            val sampleRate = tags?.sampleRate ?: song.sampleRate
            val bitrate = tags?.bitrate ?: song.bitrate
            val channels = tags?.channels ?: song.channels
            AlertDialog(
                onDismissRequest = { showDetails = false },
                title = { Text("歌曲信息") },
                text = {
                    Column {
                        LabeledValue("来源", song.sourceLabel)
                        LabeledValue("格式", song.mimeType.ifBlank { "—" })
                        LabeledValue("采样率", if (sampleRate > 0) "$sampleRate Hz" else "—")
                        LabeledValue("比特率", if (bitrate > 0) "${bitrate / 1000} kbps" else "—")
                        LabeledValue("声道数", if (channels > 0) "$channels" else "—")
                        LabeledValue("文件大小", formatSize(song.sizeBytes))
                        LabeledValue("时长", formatDuration(song.durationMs))
                        LabeledValue("路径", song.folder.ifBlank { "—" })
                    }
                },
                confirmButton = { TextButton(onClick = { showDetails = false }) { Text("关闭") } }
            )
        }
        if (showQueue) {
            AlertDialog(
                onDismissRequest = { showQueue = false },
                title = { Text("播放队列") },
                text = {
                    LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        itemsIndexed(state.queue, key = { index, item -> "${item.id}-$index" }) { index, item ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        playerVm.playSongs(state.queue, index)
                                        showQueue = false
                                    }
                                    .padding(vertical = 8.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Artwork(item, 40.dp)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(item.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                                    Text(item.artist.ifBlank { "未知歌手" },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                }
                                if (item.id == song.id) {
                                    Icon(Icons.Default.MusicNote, contentDescription = "正在播放",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showQueue = false }) { Text("关闭") } }
            )
        }
        if (showPlaylist) {
            AddToPlaylistDialog(vm, listOf(song.id), onDismiss = { showPlaylist = false })
        }
        if (showLyrics) {
            LyricsPickerDialog(
                song = song,
                candidates = candidates,
                busy = lyricsBusy,
                onRefresh = { playerVm.searchLyrics(song) },
                onAuto = { playerVm.autoDownloadLyrics(song) },
                onSelect = { playerVm.selectLyrics(song, it); showLyrics = false },
                onClear = { playerVm.clearLyrics(song); showLyrics = false },
                onDismiss = { showLyrics = false; playerVm.dismissLyricsCandidates() }
            )
        }
    }
    if (showSleep) {
        AlertDialog(
            onDismissRequest = { showSleep = false },
            title = { Text("睡眠定时器") },
            text = { Text("到时后自动暂停播放") },
            confirmButton = {
                Row {
                    listOf(15, 30, 60).forEach { minutes ->
                        TextButton(onClick = { playerVm.startSleepTimer(minutes); showSleep = false }) {
                            Text("${minutes}分")
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { playerVm.cancelSleepTimer(); showSleep = false }) { Text("取消") }
            }
        )
    }
}
@Composable
private fun LyricsPickerDialog(
    song: Song,
    candidates: List<LyricCandidate>,
    busy: Boolean,
    onRefresh: () -> Unit,
    onAuto: () -> Unit,
    onSelect: (LyricCandidate) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("下载歌词与封面 · ${song.title}") },
        text = {
            Column {
                if (busy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                }
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    TextButton(onClick = onAuto) { Text("自动匹配最佳") }
                    TextButton(onClick = onRefresh) { Text("重新搜索") }
                    TextButton(onClick = onClear) { Text("清除本地歌词") }
                }
                InfoText(
                    "按歌名、歌手与时长匹配；选中后歌词与封面一并保存到本机，下次播放离线可用。",
                    Modifier.padding(bottom = 6.dp)
                )
                if (candidates.isEmpty() && !busy) {
                    InfoText("没有找到候选，可到设置里切换歌词源或检查网络。")
                } else {
                    // 车机横屏可用高度有限，弹窗列表同步收窄避免超出屏幕
                    val listMax = if (LocalCarMetrics.current.enabled) 180.dp else 300.dp
                    LazyColumn(Modifier.heightIn(max = listMax)) {
                        items(candidates, key = { it.key }) { candidate ->
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                                    .background(
                                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                        RoundedCornerShape(12.dp)
                                    )
                                    .clickable { onSelect(candidate) }
                                    .padding(10.dp)
                            ) {
                                Text(candidate.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                                InfoText("${candidate.summary} · ${candidate.source.label}")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}


/**
 * 车机 / 大屏横屏播放页。
 *
 * 竖屏单列在 720p 级横屏中控（可用高度常仅 320~380dp）会溢出，因此改为左右双栏：
 * 左侧封面按可用高度取正方形并限制最大边长，右侧从上到下依次是歌曲信息、歌词、
 * 进度与播控；全部触控目标 / 字号 / 按键直径来自 CarMetrics 资源限定符。
 * 视觉语言（渐变取色、动态封面占位、歌词渐变、同色圆形按键 + 进度环）与手机版一致。
 */
@Composable
private fun CarPlayerScreen(
    vm: MainViewModel,
    playerVm: PlayerViewModel,
    onBack: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSources: () -> Unit = {},
    onOpenSound: () -> Unit = {},
    onOpenDedupe: () -> Unit = {}
) {
    val m = LocalCarMetrics.current
    val state by playerVm.state.collectAsStateWithLifecycle()
    val lyrics by playerVm.lyrics.collectAsStateWithLifecycle()
    val settings by vm.settingsState.collectAsStateWithLifecycle()
    val coverOverrides by playerVm.coverOverrides.collectAsStateWithLifecycle()
    val candidates by playerVm.lyricCandidates.collectAsStateWithLifecycle()
    val lyricsBusy by playerVm.lyricsBusy.collectAsStateWithLifecycle()
    val tags by playerVm.audioTags.collectAsStateWithLifecycle()
    val song = state.currentSong
    val artwork = song?.let { coverOverrides[it.id] ?: it.artworkUri }
    val accent = rememberArtworkAccent(artwork, settings.artworkTint)
    val backdrop = playerBackdrop(accent)
    val fg = MaterialTheme.colorScheme.onSurface

    var searchMode by remember { mutableStateOf(false) }
    var tab by remember { mutableStateOf(PlayerTab.COVER) }
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableStateOf(0f) }
    var showMore by remember { mutableStateOf(false) }
    var showDetails by remember { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }
    var showPlaylist by remember { mutableStateOf(false) }
    var showLyrics by remember { mutableStateOf(false) }
    val lyricsListState = rememberLazyListState()
    val lyricPosition by playerVm.lyricsPositionMs.collectAsStateWithLifecycle()
    val currentLine = lyrics?.indexAt(lyricPosition) ?: -1
    // 歌词常驻显示，始终自动跟随
    rememberLyricsAutoFollow(lyricsListState, currentLine, true)

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().background(backdrop).statusBarsPadding()) {
            // 顶栏：所有按钮不小于车机触控目标
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 横屏顶栏统一为文字按钮，按使用频率从左到右：
                // 音乐列表（最常用）→ 搜索 → 网络音源 → 音效（用户指定放搜索之后）→ 更多（溢出菜单固定最右）
                TopTextButton("音乐列表", { onOpenLibrary() }, minHeight = m.touchTarget, color = fg)
                Spacer(Modifier.weight(1f))
                TopTextButton("搜索", { searchMode = true }, minHeight = m.touchTarget, color = fg)
                TopTextButton("网络音源", onOpenSources, minHeight = m.touchTarget, color = fg)
                TopTextButton("音效", onOpenSound, minHeight = m.touchTarget, color = fg)
                Box {
                    TopTextButton("更多", { showMore = true }, minHeight = m.touchTarget, color = fg)
                    DropdownMenu(expanded = showMore, onDismissRequest = { showMore = false }) {
                        DropdownMenuItem(
                            text = { Text("音效设置") },
                            leadingIcon = { Icon(Icons.Default.GraphicEq, contentDescription = null) },
                            onClick = { showMore = false; onOpenSound() }
                        )
                        DropdownMenuItem(
                            text = { Text("音乐去重") },
                            leadingIcon = { Icon(Icons.Default.CleaningServices, contentDescription = null) },
                            onClick = { showMore = false; onOpenDedupe() }
                        )
                        DropdownMenuItem(
                            text = { Text("网络音乐源") },
                            leadingIcon = { Icon(Icons.Default.Cloud, contentDescription = null) },
                            onClick = { showMore = false; onOpenSources() }
                        )
                        DropdownMenuItem(
                            text = { Text("设置") },
                            leadingIcon = { Icon(Icons.Default.Settings, contentDescription = null) },
                            onClick = { showMore = false; onOpenSettings() }
                        )
                        DropdownMenuItem(
                            text = { Text("音乐列表") },
                            leadingIcon = { Icon(Icons.Default.LibraryMusic, contentDescription = null) },
                            onClick = { showMore = false; onOpenLibrary() }
                        )
                        DropdownMenuItem(
                            text = { Text("歌曲信息") },
                            leadingIcon = { Icon(Icons.Default.Info, contentDescription = null) },
                            onClick = { showDetails = true; showMore = false }
                        )
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("重新匹配封面") },
                            onClick = { song?.let { playerVm.refreshCover(it) }; showMore = false }
                        )
                        DropdownMenuItem(
                            text = { Text(if (song?.isFavorite == true) "取消收藏" else "收藏") },
                            onClick = { song?.let { playerVm.toggleFavorite(it) }; showMore = false }
                        )
                        DropdownMenuItem(
                            text = { Text("下载歌词") },
                            onClick = {
                                song?.let { playerVm.searchLyrics(it) }
                                tab = PlayerTab.LYRICS
                                showLyrics = true
                                showMore = false
                            }
                        )
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("播放队列") },
                            onClick = { showQueue = true; showMore = false }
                        )
                        DropdownMenuItem(
                            text = { Text("加入列表") },
                            onClick = { showPlaylist = true; showMore = false }
                        )
                        DropdownMenuItem(
                            text = { Text("缓存本曲") },
                            onClick = { playerVm.cacheCurrentSong(); showMore = false }
                        )
                        DropdownMenuItem(
                            text = { Text("睡眠定时") },
                            onClick = { showSleep = true; showMore = false }
                        )
                    }
                }
            }

            // 播放失败不再显示红色错误框：用户要求静默，不弹任何提示。

            if (song == null) {
                Box(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    CarEmptyBody(fg, m, onOpenLibrary)
                }
            } else {
                val duration = (state.durationMs.takeIf { it > 0 } ?: song.durationMs)
                    .coerceAtLeast(1L).toFloat()
                val sliderValue = (if (dragging) dragValue else state.positionMs.toFloat())
                    .coerceIn(0f, duration)
                val progress = (sliderValue / duration).coerceIn(0f, 1f)
                val modeLabel = when {
                    state.shuffle -> "随机播放"
                    state.repeatMode == Player.REPEAT_MODE_ONE -> "单曲循环"
                    state.repeatMode == Player.REPEAT_MODE_ALL -> "列表循环"
                    else -> "顺序播放"
                }
                val formatLabel = song.mimeType
                    .substringAfterLast('/')
                    .ifBlank { "音频" }
                    .uppercase()

                Box(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        Modifier
                            .fillMaxSize()
                            .widthIn(max = m.contentMaxWidth)
                            .padding(horizontal = 24.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // 左栏：封面 + 取色光晕，尺寸跟随可用高度自适应
                        BoxWithConstraints(
                            Modifier.weight(0.42f).fillMaxHeight(),
                            contentAlignment = Alignment.Center
                        ) {
                            val side = (minOf(maxWidth, maxHeight) * 0.90f).coerceAtMost(340.dp)
                            Box(
                                Modifier.size(side * 1.16f).background(
                                    Brush.radialGradient(
                                        listOf(
                                            accent.color.copy(
                                                alpha = if (accent.fromArtwork) 0.34f else 0.22f
                                            ),
                                            Color.Transparent
                                        )
                                    ),
                                    shape = CircleShape
                                )
                            )
                            val artShape = RoundedCornerShape(30.dp)
                            Box(Modifier.size(side), contentAlignment = Alignment.Center) {
                                AnimatedCoverPlaceholder(
                                    accent = accent.color,
                                    primary = MaterialTheme.colorScheme.primary,
                                    foreground = fg,
                                    playing = state.isPlaying,
                                    shape = artShape,
                                    modifier = Modifier.size(side)
                                )
                                Crossfade(targetState = artwork, label = "carCoverFade") { uri ->
                                    if (uri != null) {
                                        AsyncImage(
                                            model = uri,
                                            contentDescription = "专辑封面",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .size(side)
                                                .clip(artShape)
                                                .border(1.dp, fg.copy(alpha = 0.10f), artShape)
                                        )
                                    }
                                }
                            }
                        }

                        // 右栏：信息 / 歌词 / 进度 / 播控
                        Column(Modifier.weight(0.58f).fillMaxHeight()) {
                            Column(
                                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    song.title,
                                    fontSize = m.titleSize,
                                    fontWeight = FontWeight.Bold,
                                    color = fg,
                                    maxLines = 1,
                                    textAlign = TextAlign.Center
                                )
                                Row(
                                    Modifier.padding(top = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Text(
                                        song.artist.ifBlank { "未知歌手" },
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = fg.copy(alpha = 0.90f),
                                        maxLines = 1
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    SourceBadge(song)
                                    Spacer(Modifier.width(8.dp))
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = fg.copy(alpha = 0.10f),
                                        contentColor = fg.copy(alpha = 0.80f)
                                    ) {
                                        Text(
                                            formatLabel,
                                            style = MaterialTheme.typography.labelMedium,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }

                            // 歌词与封面已同屏分区展示，歌词区常驻完整逐行高亮
                            Box(
                                Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .lyricsFade(),
                                contentAlignment = Alignment.TopCenter
                            ) {
                                CarLyricsContent(
                                    lyrics = lyrics,
                                    currentLine = currentLine,
                                    tab = PlayerTab.LYRICS,
                                    fg = fg,
                                    m = m,
                                    listState = lyricsListState
                                )
                            }

                            Slider(
                                value = sliderValue,
                                onValueChange = { dragging = true; dragValue = it },
                                onValueChangeFinished = {
                                    playerVm.seekTo(dragValue.toLong())
                                    dragging = false
                                },
                                valueRange = 0f..duration,
                                colors = SliderDefaults.colors(
                                    thumbColor = fg,
                                    activeTrackColor = fg.copy(alpha = 0.90f),
                                    inactiveTrackColor = fg.copy(alpha = 0.24f)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp)
                                    .height(28.dp)
                            )
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 28.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    formatDuration(state.positionMs),
                                    fontSize = 16.sp,
                                    color = fg.copy(alpha = 0.85f)
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (state.buffering) {
                                        CircularProgressIndicator(Modifier.size(16.dp))
                                        Spacer(Modifier.width(8.dp))
                                    }
                                    Text(
                                        modeLabel,
                                        fontSize = 16.sp,
                                        color = fg.copy(alpha = 0.78f)
                                    )
                                }
                                Text(
                                    formatDuration(
                                        state.durationMs.takeIf { it > 0 } ?: song.durationMs
                                    ),
                                    fontSize = 16.sp,
                                    color = fg.copy(alpha = 0.85f)
                                )
                            }

                            // 五个同色圆形按键，直径按车机触控目标放大；紧贴时间行
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ModeButton(
                                    label = when {
                                        state.shuffle -> "随机播放"
                                        state.repeatMode == Player.REPEAT_MODE_ONE -> "单曲循环"
                                        state.repeatMode == Player.REPEAT_MODE_ALL -> "列表循环"
                                        else -> "顺序播放"
                                    },
                                    icon = when {
                                        state.shuffle -> Icons.Default.Shuffle
                                        state.repeatMode == Player.REPEAT_MODE_ONE -> Icons.Default.RepeatOne
                                        else -> Icons.Default.Repeat
                                    },
                                    active = state.shuffle || state.repeatMode != Player.REPEAT_MODE_OFF,
                                    size = m.buttonSmall,
                                    iconRatio = 0.42f,
                                    foreground = fg,
                                    onClick = { playerVm.cyclePlayMode() }
                                )
                                CircleButton(
                                    onClick = { playerVm.previous() },
                                    size = m.buttonMedium
                                ) {
                                    Icon(
                                        Icons.Default.SkipPrevious,
                                        contentDescription = "上一首",
                                        tint = fg,
                                        modifier = Modifier.size(m.buttonMedium * 0.50f)
                                    )
                                }
                                CircleButton(
                                    onClick = { playerVm.playPause() },
                                    size = m.buttonMain,
                                    filled = true,
                                    playing = state.isPlaying,
                                    progress = progress
                                ) {
                                    val morph by animateFloatAsState(
                                        if (state.isPlaying) 1f else 0f,
                                        spring(dampingRatio = 0.7f, stiffness = 520f)
                                    )
                                    val glyphColor = fg
                                    Box(
                                        Modifier.semantics {
                                            contentDescription = if (state.isPlaying) "暂停" else "播放"
                                        },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Canvas(
                                            Modifier
                                                .size(m.buttonMain * 0.50f)
                                                .graphicsLayer {
                                                    alpha = 1f - morph
                                                    scaleX = 0.86f + 0.14f * (1f - morph)
                                                    scaleY = scaleX
                                                    translationY = -3f * morph
                                                }
                                        ) {
                                            val w = size.width
                                            val h = size.height
                                            val left = w * 0.34f
                                            val right = w * 0.82f
                                            val top = h * 0.20f
                                            val bottom = h * 0.80f
                                            drawPath(
                                                Path().apply {
                                                    moveTo(left, top)
                                                    lineTo(right, (top + bottom) / 2f)
                                                    lineTo(left, bottom)
                                                    close()
                                                },
                                                color = glyphColor
                                            )
                                        }
                                        Canvas(
                                            Modifier
                                                .size(m.buttonMain * 0.45f)
                                                .graphicsLayer {
                                                    alpha = morph
                                                    scaleX = 0.86f + 0.14f * morph
                                                    scaleY = scaleX
                                                    translationY = 3f * (1f - morph)
                                                }
                                        ) {
                                            val w = size.width
                                            val h = size.height
                                            val bar = w * 0.22f
                                            val gap = w * 0.16f
                                            val left = (w - bar * 2f - gap) / 2f
                                            val top = h * 0.20f
                                            val barHeight = h * 0.60f
                                            val radius = CornerRadius(bar * 0.30f)
                                            drawRoundRect(
                                                color = glyphColor,
                                                topLeft = Offset(left, top),
                                                size = Size(bar, barHeight),
                                                cornerRadius = radius
                                            )
                                            drawRoundRect(
                                                color = glyphColor,
                                                topLeft = Offset(left + bar + gap, top),
                                                size = Size(bar, barHeight),
                                                cornerRadius = radius
                                            )
                                        }
                                    }
                                }
                                CircleButton(
                                    onClick = { playerVm.next() },
                                    size = m.buttonMedium
                                ) {
                                    Icon(
                                        Icons.Default.SkipNext,
                                        contentDescription = "下一首",
                                        tint = fg,
                                        modifier = Modifier.size(m.buttonMedium * 0.50f)
                                    )
                                }
                                VolumeButton(
                                    volume = state.volume,
                                    maxVolume = state.maxVolume,
                                    playerVm = playerVm,
                                    size = m.buttonSmall,
                                    iconRatio = 0.42f,
                                    foreground = fg
                                )
                            }
                        }
                    }
                }
            }
        }
        if (searchMode) {
            PlayerSearchOverlay(
                vm, playerVm,
                onClose = { searchMode = false; vm.setQuery("") }
            )
        }
    }

    song?.let { current ->
        if (showDetails) {
            AlertDialog(
                onDismissRequest = { showDetails = false },
                title = { Text("歌曲信息") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        LabeledValue("来源", current.sourceLabel)
                        LabeledValue("格式", current.mimeType.ifBlank { "—" })
                        LabeledValue(
                            "采样率",
                            if ((tags?.sampleRate ?: current.sampleRate) > 0)
                                "${tags?.sampleRate ?: current.sampleRate} Hz" else "—"
                        )
                        LabeledValue(
                            "比特率",
                            if ((tags?.bitrate ?: current.bitrate) > 0)
                                "${(tags?.bitrate ?: current.bitrate) / 1000} kbps" else "—"
                        )
                        LabeledValue("文件大小", formatSize(current.sizeBytes))
                        LabeledValue("时长", formatDuration(current.durationMs))
                        LabeledValue("路径", current.folder.ifBlank { "—" })
                    }
                },
                confirmButton = { TextButton(onClick = { showDetails = false }) { Text("关闭") } }
            )
        }
        if (showSleep) {
            AlertDialog(
                onDismissRequest = { showSleep = false },
                title = { Text("睡眠定时器") },
                text = { Text("到时后自动暂停播放") },
                confirmButton = {
                    Row {
                        listOf(15, 30, 60).forEach { minutes ->
                            TextButton(
                                onClick = {
                                    playerVm.startSleepTimer(minutes)
                                    showSleep = false
                                }
                            ) { Text("${minutes}分") }
                        }
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { playerVm.cancelSleepTimer(); showSleep = false }
                    ) { Text("取消") }
                }
            )
        }
        if (showQueue) {
            AlertDialog(
                onDismissRequest = { showQueue = false },
                title = { Text("播放队列") },
                text = {
                    // 车机横屏可用高度常只有 320~380dp，队列区收窄避免弹窗溢出屏幕
                    LazyColumn(Modifier.heightIn(max = if (m.enabled) 150.dp else 220.dp)) {
                        itemsIndexed(state.queue, key = { index, item -> "${item.id}-$index" }) { index, item ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        // 同上：重复曲目用 index 定位，避免重复 key 崩溃
                                        playerVm.playSongs(state.queue, index)
                                        showQueue = false
                                    }
                                    .padding(vertical = 8.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Artwork(item, m.rowArtwork.coerceAtMost(48.dp))
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        item.title,
                                        style = MaterialTheme.typography.bodyLarge,
                                        maxLines = 1
                                    )
                                    Text(
                                        item.artist.ifBlank { "未知歌手" },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1
                                    )
                                }
                                if (item.id == current.id) {
                                    Icon(
                                        Icons.Default.MusicNote,
                                        contentDescription = "正在播放",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showQueue = false }) { Text("关闭") } }
            )
        }
        if (showPlaylist) {
            AddToPlaylistDialog(vm, listOf(current.id), onDismiss = { showPlaylist = false })
        }
        if (showLyrics) {
            LyricsPickerDialog(
                song = current,
                candidates = candidates,
                busy = lyricsBusy,
                onRefresh = { playerVm.searchLyrics(current) },
                onAuto = { playerVm.autoDownloadLyrics(current) },
                onSelect = { playerVm.selectLyrics(current, it); showLyrics = false },
                onClear = { playerVm.clearLyrics(current); showLyrics = false },
                onDismiss = { showLyrics = false; playerVm.dismissLyricsCandidates() }
            )
        }
    }
}

/** 车机横屏空态：大音符 + 引导按钮，按钮触控目标不小于 64dp。 */
@Composable
private fun CarEmptyBody(fg: Color, m: CarMetrics, onOpenLibrary: () -> Unit) {
    Row(
        Modifier.widthIn(max = m.contentMaxWidth).padding(24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(28.dp)
    ) {
        Icon(
            Icons.Default.MusicNote,
            contentDescription = null,
            tint = fg.copy(alpha = 0.18f),
            modifier = Modifier.size(140.dp)
        )
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "还没有播放的歌曲",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = fg
            )
            Text(
                "从音乐列表选一首开始，或点右上角搜索",
                style = MaterialTheme.typography.bodyLarge,
                color = fg.copy(alpha = 0.75f),
                modifier = Modifier.padding(top = 8.dp)
            )
            Button(
                onClick = onOpenLibrary,
                modifier = Modifier.padding(top = 20.dp).heightIn(min = m.touchTarget)
            ) {
                Icon(
                    Icons.Default.LibraryMusic,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(Modifier.width(10.dp))
                Text("打开音乐列表")
            }
        }
    }
}

/** 车机歌词区：封面页显示两行，歌词页显示完整逐行渐变高亮并自动滚动。 */
@Composable
private fun CarLyricsContent(
    lyrics: Lyrics?,
    currentLine: Int,
    tab: PlayerTab,
    fg: Color,
    m: CarMetrics,
    listState: LazyListState
) {
    if (lyrics == null) {
        Text(
            "暂无歌词 · 可在右上角菜单下载歌词",
            style = MaterialTheme.typography.bodyLarge,
            color = fg.copy(alpha = 0.70f),
            modifier = Modifier.padding(top = 16.dp)
        )
        return
    }
    if (tab == PlayerTab.COVER) {
        val first = lyrics.lines.getOrNull(currentLine)?.text
            ?: lyrics.lines.firstOrNull()?.text
            ?: "暂无歌词"
        val second = lyrics.lines.getOrNull(currentLine + 1)?.text.orEmpty()
        Column(
            Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Crossfade(targetState = first, animationSpec = tween(460)) { text ->
                Text(
                    text,
                    fontSize = m.lyricSize,
                    color = fg.copy(alpha = 0.98f),
                    maxLines = 1,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Crossfade(targetState = second, animationSpec = tween(460)) { text ->
                if (text.isNotBlank()) {
                    Text(
                        text,
                        fontSize = m.lyricSize * 0.78f,
                        color = fg.copy(alpha = 0.70f),
                        maxLines = 1,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
                    )
                }
            }
        }
        return
    }
    if (!lyrics.synced) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            lyrics.lines.forEach { line ->
                Text(
                    line.text,
                    fontSize = m.lyricSize,
                    color = fg.copy(alpha = 0.86f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
                )
            }
        }
        return
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        itemsIndexed(lyrics.lines) { index, line ->
            val active = index == currentLine
            val lineColor by animateColorAsState(
                targetValue = if (active) fg else fg.copy(alpha = 0.42f),
                animationSpec = tween(360, easing = FastOutSlowInEasing),
                label = "carLyricColor"
            )
            val highlight by animateFloatAsState(
                if (active) 1f else 0f,
                tween(360, easing = FastOutSlowInEasing),
                label = "carLyricHighlight"
            )
            Text(
                line.text,
                fontSize = m.lyricSize,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                color = lineColor,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp)
                    .graphicsLayer {
                        alpha = 0.86f + 0.14f * highlight
                        val s = 1f + 0.05f * highlight
                        scaleX = s
                        scaleY = s
                        translationY = (1f - highlight) * 14f
                    }
            )
        }
    }
}

/**
 * 竖屏「封面 + 歌词整合视图」的下半部分：滚动歌词，当前行高亮放大。
 * 与纯歌词页共用同一套动画参数，保证观感一致。
 */
@Composable
private fun CombinedLyrics(
    lyrics: Lyrics?,
    currentLine: Int,
    listState: LazyListState,
    foreground: androidx.compose.ui.graphics.Color
) {
    val current = lyrics
    when {
        current == null -> Box(
            Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
            Text(
                "暂无歌词",
                style = MaterialTheme.typography.bodyMedium,
                color = foreground.copy(alpha = 0.68f),
                modifier = Modifier.padding(top = 12.dp)
            )
        }
        !current.synced -> Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            current.lines.forEach { line ->
                Text(
                    line.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = foreground.copy(alpha = 0.82f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)
                )
            }
        }
        else -> LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            itemsIndexed(current.lines) { index, line ->
                val active = index == currentLine
                // 非当前行按与当前行的距离递减淡化：紧邻约 62%，再远压到 45% 保底。
                val distance = kotlin.math.abs(index - currentLine)
                val idleAlpha = (0.62f - distance * 0.06f).coerceIn(0.45f, 0.62f)
                val lineColor by animateColorAsState(
                    targetValue = if (active) foreground else foreground.copy(alpha = idleAlpha),
                    animationSpec = tween(300, easing = FastOutSlowInEasing),
                    label = "lyricColor"
                )
                // 当前行 spring 弹性放大到 ~1.15 倍（字号恒定，只改 graphicsLayer scale），
                // 配轻微上浮；切行过渡 300ms 级，符合「歌词字不跳动」的历史要求。
                val highlight by animateFloatAsState(
                    targetValue = if (active) 1f else 0f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMedium
                    ),
                    label = "lyricHighlight"
                )
                Text(
                    line.text,
                    style = if (active) MaterialTheme.typography.bodyLarge.copy(
                        shadow = Shadow(color = foreground.copy(alpha = 0.35f), blurRadius = 8f)
                    ) else MaterialTheme.typography.bodyLarge,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    color = lineColor,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 7.dp)
                        .graphicsLayer {
                            val s = 1f + 0.15f * highlight
                            scaleX = s
                            scaleY = s
                            translationY = (1f - highlight) * 10f
                        }
                )
            }
        }
    }
}

/**
 * 上滑 / 下滑展开页的跟手手势。
 *
 * 只在「目标方向」且超过 touch slop 后才消费事件；反方向不消费、直接放行给子级，
 * 因此歌词列表自身的滚动、进度条水平拖动、播控按钮点击都不受影响。
 */
private suspend fun PointerInputScope.detectSheetVerticalDrag(
    upward: Boolean,
    canStart: () -> Boolean,
    onDrag: (Float) -> Unit,
    onRelease: () -> Unit
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        var taking = false
        var accum = 0f
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Main)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) break
            val dy = change.position.y - change.previousPosition.y
            if (!taking) {
                if (!canStart()) break
                val forward = if (upward) dy < 0f else dy > 0f
                if (forward) {
                    accum += dy
                    if (abs(accum) > 10f) {
                        taking = true
                        change.consume()
                    }
                } else if (dy != 0f) {
                    break
                }
            } else {
                change.consume()
                onDrag(dy)
            }
        }
        if (taking) onRelease()
    }
}

/** 展开后的歌词页面：顶部下滑把手 + 逐行高亮歌词；底部播控条由外层保留，不在此重复。 */
@Composable
private fun NowPlayingLyricsPage(
    lyrics: Lyrics?,
    currentLine: Int,
    listState: LazyListState,
    foreground: Color,
    onCollapse: () -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier
                    .width(38.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(foreground.copy(alpha = 0.30f))
                    .clickable(onClick = onCollapse)
            )
            IconButton(
                onClick = onCollapse,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .size(36.dp)
            ) {
                Icon(
                    Icons.Default.KeyboardArrowDown,
                    contentDescription = "返回列表",
                    tint = foreground.copy(alpha = 0.72f)
                )
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .lyricsFade()
        ) {
            CombinedLyrics(lyrics, currentLine, listState, foreground)
        }
    }
}
