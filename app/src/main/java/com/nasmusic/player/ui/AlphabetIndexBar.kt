package com.nasmusic.player.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt

private val INDEX_LETTERS: List<Char> = ('A'..'Z').toList() + '#'

/**
 * 歌曲列表右侧 A–Z 快速索引条。
 *
 * 布局改为「按容器高度均分 27 行 + 绝对定位」：每个字母占固定行高 rowH，
 * 字号限制在 rowH 之内，因此无论右栏多矮，27 个字母都能完整显示，
 * 不会出现 SpaceEvenly + 固定行高时下半段被裁掉的问题。
 * 拖动命中按同一 rowH 换算，显示位置与手指位置严格一致。
 *
 * 交互：默认不显示静态字母；按下索引条时字母淡入，单击立即响应并弹跳放大，
 * 按住上下拖动连续跳字母，松手后字母淡出。气泡仅在按下/拖动期间显示当前字母。
 */
@Composable
fun AlphabetIndexBar(
    availableLetters: List<Char>,
    onPick: (Char) -> Unit,
    modifier: Modifier = Modifier,
    /** 竖屏位于 HorizontalPager 内时传 true：横向滑动不消费、让父 Pager 切换面板。 */
    allowHorizontalPager: Boolean = false
) {
    if (availableLetters.isEmpty()) return
    val metrics = LocalCarMetrics.current
    var active by remember { mutableStateOf<Char?>(null) }
    var interacting by remember { mutableStateOf(false) }
    val barWidth = (34f * metrics.textScale).dp.coerceAtLeast(30.dp)

    BoxWithConstraints(
        modifier.width(barWidth).fillMaxHeight().padding(end = 6.dp),
        contentAlignment = Alignment.CenterEnd
    ) {
        val rowH: Dp = maxHeight / INDEX_LETTERS.size
        // 字号跟着行距走，绝不超出行高；车机 textScale 只作为上限参考。
        val letterSp = (minOf(11f * metrics.textScale, rowH.value * 0.82f))
            .coerceAtLeast(7f).coerceAtMost(14f)
        val letterHeightDp = letterSp.dp

        // 拖动气泡：按下/拖动时淡入显示当前字母，松手淡出
        val bubbleAlpha by animateFloatAsState(
            targetValue = if (active != null) 1f else 0f,
            animationSpec = spring(stiffness = 420f),
            label = "bubbleAlpha"
        )
        if (bubbleAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(end = 6.dp)
                    .size((54f * metrics.textScale).dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.94f * bubbleAlpha))
                    .graphicsLayer { alpha = bubbleAlpha },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    active?.toString().orEmpty(),
                    color = MaterialTheme.colorScheme.onPrimary,
                    fontSize = (30f * metrics.textScale).sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // 字母列：静止时完全隐藏，按下/拖动时淡入；命中区域独立于透明度，始终可操作。
        val lettersAlpha by animateFloatAsState(
            targetValue = if (interacting) 1f else 0f,
            animationSpec = spring(stiffness = 420f),
            label = "lettersAlpha"
        )

        Box(
            modifier = Modifier
                .fillMaxHeight()
                .pointerInput(availableLetters, rowH, allowHorizontalPager) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        // 竖屏 Pager 内：先判别方向，横向滑动让给父级 HorizontalPager。
                        if (allowHorizontalPager) {
                            val firstMove = awaitPointerEvent()
                            val c = firstMove.changes.firstOrNull { it.id == down.id }
                            if (c != null) {
                                val dx = kotlin.math.abs(c.position.x - down.position.x)
                                val dy = kotlin.math.abs(c.position.y - down.position.y)
                                if (dx > dy && dx > 8f) {
                                    // 横向手势：不 consume，直接结束本次手势。
                                    return@awaitEachGesture
                                }
                            }
                        }
                        interacting = true
                        val rowPx = rowH.toPx()
                        fun pick(y: Float) {
                            val raw = (y / rowPx).roundToInt().coerceIn(0, INDEX_LETTERS.lastIndex)
                            val c = INDEX_LETTERS[raw]
                            val target = if (c in availableLetters) c
                            else availableLetters.minByOrNull { abs(INDEX_LETTERS.indexOf(it) - raw) }
                            if (target != null && target != active) {
                                active = target
                                onPick(target)
                            }
                        }
                        // 按下立即响应（单击也能跳转）
                        pick(down.position.y)
                        down.consume()
                        // 按住拖动：连续跳字母；松手/取消则复位
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            pick(change.position.y)
                            change.consume()
                        }
                        active = null
                        interacting = false
                    }
                }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .graphicsLayer { alpha = lettersAlpha }
            ) {
                INDEX_LETTERS.forEachIndexed { index, ch ->
                    val selected = ch == active
                    val scale by animateFloatAsState(
                        targetValue = if (selected) 1.65f else 1f,
                        animationSpec = spring(stiffness = 520f, dampingRatio = 0.45f),
                        label = "letterScale"
                    )
                    val color by animateColorAsState(
                        targetValue = when {
                            selected -> MaterialTheme.colorScheme.primary
                            ch in availableLetters -> MaterialTheme.colorScheme.onSurfaceVariant
                            else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f)
                        },
                        label = "letterColor"
                    )
                    // 绝对定位到第 index 行的中心；行距由容器高度决定，27 个字母必然全显示。
                    Box(
                        modifier = Modifier
                            .offset(y = rowH * index + (rowH - letterHeightDp) / 2)
                            .height(letterHeightDp)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            ch.toString(),
                            fontSize = letterSp.sp,
                            lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = color,
                            modifier = Modifier.graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                            }
                        )
                    }
                }
            }
        }
    }
}

