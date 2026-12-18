package com.nasmusic.player.data

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore
import com.nasmusic.player.core.Song
import com.nasmusic.player.core.nasUri
import com.nasmusic.player.core.parseNasUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class LyricLine(val timeMs: Long, val text: String)

data class Lyrics(
    val lines: List<LyricLine>,
    val offsetMs: Long = 0L,
    val synced: Boolean = true,
    /** 无时间轴的纯文本歌词按行均分时间轴得到，逐行高亮为近似匹配。 */
    val approximate: Boolean = false
) {
    /**
     * 当前播放位置对应的歌词行下标，供滚动高亮使用。
     * offsetMs = LRC 文件自带偏移 + 用户手动调节偏移，正值表示歌词需提前显示。
     */
    fun indexAt(positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        val p = positionMs - offsetMs
        var result = -1
        for (i in lines.indices) {
            if (lines[i].timeMs <= p) result = i else break
        }
        return result
    }
}

object LrcParser {
    private val TIME = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")

    fun parse(text: String): Lyrics? {
        val lines = mutableListOf<LyricLine>()
        var offsetMs = 0L
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.startsWith("[offset:", true)) {
                // startsWith 忽略大小写，但 removePrefix 大小写敏感：用 substringAfter
                // 按 ':' 取值，兼容 [OFFSET:+500] / [Offset:500] 等大小写写法。
                offsetMs = line.substringAfter(':').removeSuffix("]").trim().toLongOrNull() ?: 0L
                continue
            }
            val matches = TIME.findAll(line).toList()
            if (matches.isEmpty()) continue
            val content = TIME.replace(line, "").trim()
            for (m in matches) {
                val minutes = m.groupValues[1].toLongOrNull() ?: 0L
                val seconds = m.groupValues[2].toLongOrNull() ?: 0L
                val fraction = m.groupValues[3]
                val millis = when {
                    fraction.isEmpty() -> 0L
                    fraction.length == 1 -> fraction.toLong() * 100L
                    fraction.length == 2 -> fraction.toLong() * 10L
                    else -> fraction.take(3).toLongOrNull() ?: 0L
                }
                lines += LyricLine(minutes * 60_000L + seconds * 1000L + millis, content)
            }
        }
        if (lines.isEmpty()) return null
        return Lyrics(lines.sortedBy { it.timeMs }, offsetMs, true)
    }

    /**
     * 音源服务返回的歌词常是纯文本（没有 [mm:ss] 时间轴），整段塞进一行时既不会
     * 逐行高亮、也不会有切行动画，看起来就是「歌词和播放不同步」。
     * 这里按行拆分并在歌曲时长内均分时间轴，让当前行、加深、切换动画都能正常工作；
     * 时长未知时按每行约 4.5 秒估算。近似时间轴用 approximate 标记，不影响 LRC 正解。
     */
    fun fromPlain(text: String, durationMs: Long = 0L): Lyrics {
        val rows = text.lines().map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("[") }
        val fallback = Lyrics(listOf(LyricLine(0L, text.trim())), 0L, false)
        if (rows.size < 2) return fallback
        val total = if (durationMs > 10_000L) durationMs else rows.size * 4_500L
        val step = (total - 1_000L).coerceAtLeast(rows.size * 1_000L) / rows.size
        return Lyrics(rows.mapIndexed { i, line -> LyricLine(i * step, line) }, 0L, true, true)
    }
}

/** 优先读取同名 LRC 文件，缺失时回退到标签中的内嵌歌词。 */
class LyricsLoader(
    private val context: Context,
    private val nasRepository: NasRepository
) {
    suspend fun load(song: Song, embeddedLyrics: String?, offsetMs: Long): Lyrics? =
        withContext(Dispatchers.IO) {
            val candidates = mutableListOf<String>()
            song.lyricsUri?.let { candidates += it }
            val base = song.title.substringBeforeLast('.')

            if (!song.isNas) {
                findLocalLrc(base)?.let { candidates += it }
            } else {
                parseNasUri(song.uri)?.let { (sourceId, path) ->
                    candidates += nasUri(sourceId, path.substringBeforeLast('.') + ".lrc")
                }
            }

            var plainText: String? = null
            for (candidate in candidates.distinct()) {
                val text = runCatching { nasRepository.readText(candidate) }.getOrNull() ?: continue
                // LRC 文件自带的 [offset:] 必须保留，再叠加用户手动调节值；
                // 旧实现用 copy(offsetMs = 用户值) 直接覆盖，把文件偏移抹成 0，
                // 导致带 offset 的歌词（网易云下载常见）整体错位、与时间对不上。
                LrcParser.parse(text)?.let { parsed ->
                    return@withContext parsed.copy(offsetMs = parsed.offsetMs + offsetMs)
                }
                if (plainText == null && text.isNotBlank()) plainText = text.trim()
            }

            if (!embeddedLyrics.isNullOrBlank()) {
                return@withContext LrcParser.parse(embeddedLyrics)?.let { parsed ->
                    parsed.copy(offsetMs = parsed.offsetMs + offsetMs)
                } ?: LrcParser.fromPlain(embeddedLyrics, song.durationMs).copy(offsetMs = offsetMs)
            }
            // 在线音源（含本机服务 /api/lyric）返回的纯文本歌词：按行拆出近似时间轴，
            // 让逐行高亮、自动滚动与切行动画都能生效，而不是整段灰字不动。
            plainText?.let { LrcParser.fromPlain(it, song.durationMs).copy(offsetMs = offsetMs) }
        }

    private fun findLocalLrc(baseName: String): String? {
        val uri = MediaStore.Files.getContentUri("external")
        val cursor = runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.Files.FileColumns._ID),
                "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ?",
                arrayOf("$baseName%.lrc"),
                null
            )
        }.getOrNull() ?: return null
        cursor.use {
            if (it.moveToFirst()) {
                val id = it.getLong(0)
                return ContentUris.withAppendedId(uri, id).toString()
            }
        }
        return null
    }
}
