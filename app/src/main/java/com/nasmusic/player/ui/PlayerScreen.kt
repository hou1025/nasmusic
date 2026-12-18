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
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.material.icons.filled.CleaningServices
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
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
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
    listState: LazyListState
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
                    onClick = { playerVm.playSongs(sorted, sorted.indexOf(song)) },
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
            modifier = Modifier.align(Alignment.CenterEnd)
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
                    onQueryChange = {
                        vm.setQuery(it)
                        if (it.isNotBlank()) vm.rememberSearch(it)
                    },
                    modifier = Modifier.weight(1f).padding(start = 4.dp)
                )
            }
            if (query.isBlank()) {
                Box(Modifier.weight(1f)) { EmptyState("输入歌名、歌手或专辑搜索") }
            } else {
                Box(Modifier.weight(1f)) {
                    SearchResultsPanel(vm, playerVm, onPicked = onClose)
                }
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

/** 手机竖屏原版实现，逻辑与 1.7.0 完全一致。 */
@Composable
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
    // 在线封面下载完成后立即替换，无需等媒体库重新扫描
    val effectiveArtwork = song?.let { coverOverrides[it.id] ?: it.artworkUri }

    // 所有分支共用同一套背景与取色状态，保证组合结构稳定
    val accent = rememberArtworkAccent(effectiveArtwork, settings.artworkTint)
    val backdrop = playerBackdrop(accent)
    var searchMode by remember { mutableStateOf(false) }
    val closeSearch = {
        searchMode = false
        vm.setQuery("")
    }

    // 「播放 + 歌词」展开页：0 = 当前列表界面，1 = 歌词界面。
    // 底部播控条固定在原位不动，展开层只覆盖上方内容区，从播控条上方向上推起。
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
    // 展开时返回键先收起歌词页，不直接退出播放页
    BackHandler(enabled = sheetProgress > 0.5f) { collapseSheet() }

    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableStateOf(0f) }
    var showDetails by remember { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }
    var showPlaylist by remember { mutableStateOf(false) }
    var showLyrics by remember { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }

    // 顶栏已按用户要求取消收起箭头，改由系统返回键收起播放页
    BackHandler(onBack = onBack)

    val lyricsListState = rememberLazyListState()
    val lyricPosition by playerVm.lyricsPositionMs.collectAsStateWithLifecycle()
    val currentLine = lyrics?.indexAt(lyricPosition) ?: -1
    // 歌词页展开且是同步歌词时才自动跟随：非同步歌词用 verticalScroll，
    // 未挂载 LazyColumn 时驱动 listState 会抛异常。
    rememberLyricsAutoFollow(
        lyricsListState,
        currentLine,
        sheetProgress > 0.99f && lyrics?.synced == true
    )

    // 五面板 Pager 状态提升到 song 判断之外：无歌/有歌共用同一实例。
    // 此前两套 Pager 各自 remember，点搜索结果播放后 song 从 null 变有值，
    // 无歌分支被丢弃、有歌分支新建 Pager 回到初始「音乐」页，表现为「点歌就跳转」。
    // 共用后 song 变化只重组内容，Pager 停在用户当前所在的搜索页。
    val paneScope = rememberCoroutineScope()
    var musicFilter by remember { mutableStateOf(0) }
    val musicListState = rememberLazyListState()
    val loopPages = 5 * 1000
    val pagerState = rememberPagerState(initialPage = loopPages / 2, pageCount = { loopPages })
    val currentPane = pagerState.currentPage % 5
    val goPane: (Int) -> Unit = { index ->
        val current = pagerState.currentPage
        var delta = index - (current % 5)
        if (delta > 2) delta -= 5
        if (delta < -2) delta += 5
        paneScope.launch { pagerState.animateScrollToPage(current + delta) }
    }

    if (song == null) {
        // 无当前播放歌曲时也保留与有歌时完全一致的五面板滑动界面：
        // 顶栏五按钮常驻高亮、左右滑动切面板、音乐面板直接显示曲库列表。
        // 仅底部播控区替换为一条轻量提示；点列表里的歌即开始播放并切回完整播控。
        val fg = MaterialTheme.colorScheme.onSurface
        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier
                    .fillMaxSize()
                    .background(backdrop)
                    .statusBarsPadding()
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val labels = listOf("音乐", "搜索", "音源", "音效", "设置")
                    labels.forEachIndexed { index, label ->
                        TopTextButton(
                            label,
                            {
                                goPane(index)
                                if (index == 0) {
                                    paneScope.launch { musicListState.animateScrollToItem(0) }
                                }
                            },
                            modifier = Modifier.weight(1f),
                            compact = true,
                            highlighted = currentPane == index
                        )
                        if (index < labels.lastIndex) Spacer(Modifier.width(4.dp))
                    }
                }
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize().contentEdgeFade(),
                        verticalAlignment = Alignment.Top
                    ) { virtualPage ->
                        val page = ((virtualPage % 5) + 5) % 5
                        when (page) {
                            0 -> {
                                val paneSongs by vm.songs.collectAsStateWithLifecycle()
                                val paneState by playerVm.state.collectAsStateWithLifecycle()
                                PlayerMusicListPanel(
                                    paneSongs, paneState, vm, playerVm,
                                    filter = musicFilter,
                                    onFilterChange = { musicFilter = it },
                                    listState = musicListState
                                )
                            }
                            1 -> {
                                val paneQuery by vm.query.collectAsStateWithLifecycle()
                                Column(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 2.dp)) {
                                    AppSearchBar(
                                        query = paneQuery,
                                        onQueryChange = {
                                            vm.setQuery(it)
                                            if (it.isNotBlank()) vm.rememberSearch(it)
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Box(Modifier.weight(1f)) {
                                        if (paneQuery.isBlank()) {
                                            EmptyState("输入歌名、歌手或专辑搜索")
                                        } else {
                                            SearchResultsPanel(vm, playerVm)
                                        }
                                    }
                                }
                            }
                            2 -> Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                                NasSourcesSection(vm, nav)
                            }
                            3 -> SoundEffectScreen(vm, onBack = { goPane(0) }, embedded = true)
                            4 -> SettingsScreen(
                                vm, playerVm, nav,
                                onOpenSound = { goPane(3) },
                                onOpenDedupe = onOpenDedupe
                            )
                        }
                    }
                }
                // 未播放时的轻量提示条，替代完整播控区；不影响列表与滑动
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "还没有播放的歌曲 · 在音乐列表点一首即可开始",
                        style = MaterialTheme.typography.bodySmall,
                        color = fg.copy(alpha = 0.72f)
                    )
                }
            }
        }
        return
    }

    val maxDuration = (state.durationMs.takeIf { it > 0 } ?: song.durationMs)
        .coerceAtLeast(1L).toFloat()
    val sliderValue = (if (dragging) dragValue else state.positionMs.toFloat())
        .coerceIn(0f, maxDuration)
    val foreground = MaterialTheme.colorScheme.onSurface
    // 主按钮外圈的进度环直接反映本曲播放进度
    val playProgress = (sliderValue / maxDuration).coerceIn(0f, 1f)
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

    // 竖屏：顶栏五个按钮固定不动；左右滑动中间内容区切换五个功能面板，当前按钮高亮。
    // 面板顺序与顶栏按钮一一对应：音乐 / 搜索 / 音源 / 音效 / 设置。
    // 循环滑动：用 5×1000 个虚拟页承载，实际面板 = page % 5，初始停在整数倍（音乐页）。
    // 这样从「设置」再左滑会回到「音乐」，从「音乐」右滑会到「设置」，首尾相接。
    // Pager 状态在无歌分支之前已统一创建，点歌播放后不会重建、不会跳回音乐页。

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .background(backdrop)
                .statusBarsPadding()
        ) {
                // 顶部：只保留五个固定文字按钮（音乐 / 搜索 / 音源 / 音效 / 设置）。
                // 按用户要求取消左侧收起箭头与右侧「更多」按钮；收起播放页用系统返回键。
                // 按钮位置固定不随内容滑动而滚动；点击切换对应面板，当前面板按钮高亮。
                Row(
                    Modifier
                        .fillMaxWidth()
                        .graphicsLayer { alpha = 1f - sheetProgress }
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val paneLabels = listOf("音乐", "搜索", "音源", "音效", "设置")
                    paneLabels.forEachIndexed { index, label ->
                        TopTextButton(
                            label,
                            {
                                // 歌词页展开时顶栏已淡出，点这里等同收起
                                if (sheetProgress > 0.01f) {
                                    collapseSheet()
                                } else {
                                    goPane(index)
                                    // 点「音乐」按钮：列表平滑回到最上面，方便从任意位置快速回到开头
                                    if (index == 0) {
                                        paneScope.launch { musicListState.animateScrollToItem(0) }
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                            compact = true,
                            highlighted = currentPane == index
                        )
                        if (index < paneLabels.lastIndex) Spacer(Modifier.width(4.dp))
                    }
                }

            // 循环模式只由右下角按钮控制，重复的胶囊已移除

            // 播放失败不再显示红色错误框：用户要求静默，不弹任何提示。

            // 中间内容区：五个面板与顶栏按钮一一对应，左右滑动切换，菜单（顶栏）保持不动。
            // 面板 0 = 音乐列表；1 搜索 / 2 音源 / 3 音效 / 4 设置。虚拟页取模实现首尾循环。
            // 内容自身做透明度渐隐，不覆盖纯色块，保证页面渐变在上下两端连续。
            Box(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize().contentEdgeFade(),
                    verticalAlignment = Alignment.Top
                ) { virtualPage ->
                val page = ((virtualPage % 5) + 5) % 5
                when (page) {
                    0 -> {
                        // 面板 0：音乐列表 —— 显示与音乐库同源的歌曲列表，点选即播放
                        val paneSongs by vm.songs.collectAsStateWithLifecycle()
                        val paneState by playerVm.state.collectAsStateWithLifecycle()
                        PlayerMusicListPanel(
                            paneSongs, paneState, vm, playerVm,
                            filter = musicFilter,
                            onFilterChange = { musicFilter = it },
                            listState = musicListState
                        )
                    }

                    // 面板 1：搜索 —— 内嵌搜索框与结果，选歌后回到播放器面板
                    1 -> {
                        val paneQuery by vm.query.collectAsStateWithLifecycle()
                        Column(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 2.dp)) {
                            AppSearchBar(
                                query = paneQuery,
                                onQueryChange = {
                                    vm.setQuery(it)
                                    if (it.isNotBlank()) vm.rememberSearch(it)
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (paneQuery.isBlank()) {
                                Box(Modifier.weight(1f)) { EmptyState("输入歌名、歌手或专辑搜索") }
                            } else {
                                Box(Modifier.weight(1f)) {
                                    SearchResultsPanel(vm, playerVm)
                                }
                            }
                        }
                    }

                    // 面板 2：音源 —— 内嵌网络音源管理
                    2 -> Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        NasSourcesSection(vm, nav)
                    }

                    // 面板 3：音效 —— 内嵌音效中心
                    3 -> SoundEffectScreen(vm, onBack = { goPane(0) }, embedded = true)

                    // 面板 4：设置 —— 内嵌设置页，点音效时切到音效面板
                    4 -> SettingsScreen(
                        vm, playerVm, nav,
                        onOpenSound = { goPane(3) },
                        onOpenDedupe = onOpenDedupe
                    )
                    }
                }
                // 上滑展开的「播放 + 歌词」页：只覆盖列表内容区，播控条留在原位。
                // 位移动画走 graphicsLayer，不触发整页重组。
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

            // 底部播放区：半透明玻璃背景，歌词/封面可透出，播控内容保持原样
            // 整块区域支持上滑展开歌词页；进度条水平拖动与播控按钮点击不受影响。
            Column(
                Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        detectSheetVerticalDrag(
                            upward = true,
                            canStart = { true },
                            onDrag = { dy ->
                                sheetScope.launch {
                                    sheetAnim.snapTo((sheetAnim.value - dy / sheetRangePx).coerceIn(0f, 1f))
                                }
                            },
                            onRelease = {
                                sheetScope.launch {
                                    sheetAnim.animateTo(
                                        if (sheetAnim.value > 0.28f) 1f else 0f,
                                        tween(240, easing = FastOutSlowInEasing)
                                    )
                                }
                            }
                        )
                    }
            ) {
                // 歌名缩小、整体下移；第二行改为显示正在播放的歌词，避免信息行挤占空间
                Column(
                    Modifier
                        .fillMaxWidth()
                        .pointerInput(Unit) { detectTapGestures(onTap = { expandSheet() }) }
                        .padding(start = 24.dp, end = 24.dp, top = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        song.title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Medium,
                        color = foreground.copy(alpha = 0.92f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                    val nowPlayingLyric = lyrics?.lines?.getOrNull(currentLine)?.text?.trim().orEmpty()
                    // 切句时淡入淡出，当前这行歌词颜色加深，避免一行字忽然跳变
                    Crossfade(
                        targetState = nowPlayingLyric,
                        animationSpec = tween(320),
                        label = "nowPlayingLyric"
                    ) { lyricText ->
                        if (lyricText.isNotEmpty()) {
                            Text(
                                lyricText,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = foreground.copy(alpha = 0.95f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        } else {
                            // 没有歌词时仍显示歌手与来源，信息不丢失
                            Row(
                                Modifier.padding(top = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    song.artist.ifBlank { "未知歌手" },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = foreground.copy(alpha = 0.80f),
                                    maxLines = 1
                                )
                                Spacer(Modifier.width(8.dp))
                                SourceBadge(song)
                                Spacer(Modifier.width(6.dp))
                                Surface(
                                    shape = RoundedCornerShape(5.dp),
                                    color = foreground.copy(alpha = 0.10f),
                                    contentColor = foreground.copy(alpha = 0.72f)
                                ) {
                                    Text(
                                        formatLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                    )
                                }
                            }
                        }
                    }
                }

            // 封面与歌词已整合到上方内容区，进度条与控制区紧贴其下

            Slider(
                value = sliderValue,
                onValueChange = { dragging = true; dragValue = it },
                onValueChangeFinished = {
                    playerVm.seekTo(dragValue.toLong())
                    dragging = false
                },
                valueRange = 0f..maxDuration,
                colors = SliderDefaults.colors(
                    thumbColor = foreground,
                    activeTrackColor = foreground.copy(alpha = 0.88f),
                    inactiveTrackColor = foreground.copy(alpha = 0.22f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp)
                    .height(18.dp)
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 26.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    formatDuration(state.positionMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = foreground.copy(alpha = 0.76f)
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (state.buffering) {
                        CircularProgressIndicator(Modifier.size(12.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        modeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = foreground.copy(alpha = 0.68f)
                    )
                }
                Text(
                    formatDuration(state.durationMs.takeIf { it > 0 } ?: song.durationMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = foreground.copy(alpha = 0.76f)
                )
            }

            // 控制行：5 个按键 —— 播放模式轮换 / 上一首 / 播放 / 下一首 / 音量。
            // 模式键按「顺序 → 单曲循环 → 列表循环 → 顺序」轮换，图标随当前模式变化。
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 0.dp),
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
                    size = 38.dp,
                    iconRatio = 0.52f,
                    foreground = foreground,
                    onClick = { playerVm.cyclePlayMode() }
                )
                CircleButton(onClick = { playerVm.previous() }, size = 48.dp) {
                    Icon(
                        Icons.Default.SkipPrevious,
                        contentDescription = "上一首",
                        tint = foreground,
                        modifier = Modifier.size(26.dp)
                    )
                }
                CircleButton(
                    onClick = { playerVm.playPause() },
                    size = 68.dp,
                    filled = true,
                    playing = state.isPlaying,
                    progress = playProgress
                ) {
                    // 自绘播放 / 暂停：几何重心精确落在圆心，交叉淡入 + 轻微位移缩放
                    val morph by animateFloatAsState(
                        if (state.isPlaying) 1f else 0f,
                        spring(dampingRatio = 0.7f, stiffness = 520f)
                    )
                    val glyphColor = foreground
                    Box(
                        Modifier.semantics {
                            contentDescription = if (state.isPlaying) "暂停" else "播放"
                        },
                        contentAlignment = Alignment.Center
                    ) {
                        // 三角形三顶点重心 = 画布中心，修正 Material 图标自带偏右
                        Canvas(
                            Modifier
                                .size(38.dp)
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
                        // 暂停双条以画布中心对称，圆角更柔和
                        Canvas(
                            Modifier
                                .size(34.dp)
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
                CircleButton(onClick = { playerVm.next() }, size = 48.dp) {
                    Icon(
                        Icons.Default.SkipNext,
                        contentDescription = "下一首",
                        tint = foreground,
                        modifier = Modifier.size(26.dp)
                    )
                }
                VolumeButton(
                    volume = state.volume,
                    maxVolume = state.maxVolume,
                    playerVm = playerVm,
                    size = 38.dp,
                    iconRatio = 0.52f,
                    foreground = foreground
                )
            }
            } // 底部半透明播放区
        } // Column：播放页主体
        if (searchMode) {
            PlayerSearchOverlay(vm, playerVm, onClose = closeSearch)
        }
    } // Box：播放页 + 搜索浮层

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
                                    // 队列可能含重复曲目，必须用下标定位，indexOf 会永远命中第一首
                                    playerVm.playSongs(state.queue, index)
                                    showQueue = false
                                }
                                .padding(vertical = 8.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Artwork(item, 40.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    item.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1
                                )
                                Text(
                                    item.artist.ifBlank { "未知歌手" },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                            if (item.id == song.id) {
                                Icon(
                                    Icons.Default.MusicNote,
                                    contentDescription = "正在播放",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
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
                // 当前行加深到前景色本身（近黑），其余行明显淡化，一眼看出唱到哪句
                val lineColor by animateColorAsState(
                    targetValue = if (active) foreground else foreground.copy(alpha = 0.42f),
                    animationSpec = tween(360, easing = FastOutSlowInEasing),
                    label = "lyricColor"
                )
                // 切行时轻微上浮 + 放大 + 提亮，形成柔和的入场动画，字号本身不变
                val highlight by animateFloatAsState(
                    if (active) 1f else 0f,
                    tween(360, easing = FastOutSlowInEasing),
                    label = "lyricHighlight"
                )
                Text(
                    line.text,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    color = lineColor,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 7.dp)
                        .graphicsLayer {
                            alpha = 0.86f + 0.14f * highlight
                            val s = 1f + 0.045f * highlight
                            scaleX = s
                            scaleY = s
                            translationY = (1f - highlight) * 14f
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
