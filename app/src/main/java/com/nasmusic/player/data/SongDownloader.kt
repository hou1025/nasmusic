package com.nasmusic.player.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.nasmusic.player.core.Song
import com.nasmusic.player.core.mimeForName
import com.nasmusic.player.core.parseNasUri
import com.nasmusic.player.core.suspendCatching
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.Locale

/**
 * 把网络音源（SMB / WebDAV / 飞牛 / Subsonic 在线源）的歌曲下载到本机公共音乐目录。
 *
 * 与 NasCacheManager 的区别：缓存写在 cacheDir、会被 LRU 清理且不进系统媒体库，
 * 仅用于断网续播；下载写入 MediaStore + 公共 Music/NasMusic，持久保存、系统可见、
 * 扫描后作为本地歌曲出现在曲库，可脱离音源独立播放。
 *
 * 取流复用 NasBrowser 的按偏移读取：渐进块 + 短读补齐，飞牛 FN Connect 中继/弱网下
 * 首块 96KB 立即落盘，稳定后放大到 512KB 压低 Range 请求数。
 */
class SongDownloader(
    private val context: Context,
    private val nasRepository: NasRepository
) {
    /**
     * @return 下载完成后媒体库中的本地 content:// Uri
     */
    suspend fun download(
        song: Song,
        onProgress: (done: Long, total: Long) -> Unit = { _, _ -> }
    ): Result<Uri> = suspendCatching {
        withContext(Dispatchers.IO) {
            require(song.isNas) { "只有网络音源歌曲可以下载" }
            val (sourceId, path) = parseNasUri(song.uri)
                ?: throw IOException("无效的网络音乐地址：${song.uri}")

            val browser = try {
                nasRepository.browserFor(sourceId)
            } catch (e: IOException) {
                nasRepository.invalidateBrowser(sourceId)
                nasRepository.browserFor(sourceId)
            }
            val access = try {
                browser.open(path)
            } catch (e: IOException) {
                nasRepository.invalidateBrowser(sourceId)
                nasRepository.browserFor(sourceId).open(path)
            }

            try {
                val total = runCatching { access.length }.getOrDefault(0L)
                val fileName = buildFileName(song)
                val mime = song.mimeType.ifBlank { mimeForName(fileName) }
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Audio.Media.MIME_TYPE, mime)
                    put(MediaStore.Audio.Media.TITLE, song.title)
                    put(MediaStore.Audio.Media.ARTIST, song.artist)
                    put(MediaStore.Audio.Media.ALBUM, song.album)
                    if (song.durationMs > 0) put(MediaStore.Audio.Media.DURATION, song.durationMs)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Audio.Media.RELATIVE_PATH, DOWNLOAD_RELATIVE_PATH)
                        put(MediaStore.Audio.Media.IS_PENDING, 1)
                    } else {
                        @Suppress("DEPRECATION")
                        put(MediaStore.Audio.Media.DATA, legacyFilePath(fileName))
                    }
                }
                val uri = context.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IOException("无法在音乐目录创建文件")

                var written = 0L
                try {
                    val out = context.contentResolver.openOutputStream(uri)
                        ?: throw IOException("无法写入下载文件")
                    out.use { os ->
                        val buf = ByteArray(MAX_CHUNK)
                        var chunk = FIRST_CHUNK
                        while (true) {
                            val want = if (total > 0) minOf(chunk.toLong(), total - written).toInt() else chunk
                            if (want <= 0) break
                            var filled = 0
                            while (filled < want) {
                                val n = access.readAt(written + filled, buf, filled, want - filled)
                                if (n <= 0) break
                                filled += n
                            }
                            if (filled <= 0) break
                            os.write(buf, 0, filled)
                            written += filled
                            onProgress(written, total)
                            if (filled >= want) chunk = (chunk * 2).coerceAtMost(MAX_CHUNK)
                            else if (total <= 0) break // 长度未知时短读视为 EOF
                        }
                    }
                    if (written <= 0) throw IOException("没有读取到音频数据，请检查音源连接")
                    // 低版本 MediaStore 由 DATA 列指向文件，写入后触发媒体扫描；
                    // Q+ 通过 IS_PENDING=0 让文件对其它应用可见。
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val published = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
                        context.contentResolver.update(uri, published, null, null)
                    } else {
                        @Suppress("DEPRECATION")
                        context.contentResolver.notifyChange(uri, null)
                    }
                    uri
                } catch (e: Throwable) {
                    runCatching { context.contentResolver.delete(uri, null, null) }
                    throw e
                }
            } finally {
                suspendCatching { access.close() }
            }
        }
    }

    private fun legacyFilePath(fileName: String): String {
        @Suppress("DEPRECATION")
        val root = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), FOLDER_NAME)
        if (!root.exists()) root.mkdirs()
        return File(root, fileName).absolutePath
    }

    companion object {
        private const val FOLDER_NAME = "NasMusic"
        private val DOWNLOAD_RELATIVE_PATH = "${Environment.DIRECTORY_MUSIC}/$FOLDER_NAME"
        private const val FIRST_CHUNK = 96 * 1024
        private const val MAX_CHUNK = 512 * 1024

        /** 清理文件名非法字符，避免 MediaStore 写入失败或目录穿越。 */
        fun buildFileName(song: Song): String {
            val title = song.title.replace(Regex("[\\\\/:*?\"<>|\r\n\t]"), " ").trim()
            val artist = song.artist.replace(Regex("[\\\\/:*?\"<>|\r\n\t]"), " ").trim()
            val base = listOf(title, artist).filter { it.isNotBlank() }.joinToString(" - ")
                .ifBlank { "NasMusic-${song.id.take(12)}" }
                .take(90)
            val ext = extensionFor(song)
            return String.format(Locale.ROOT, "%s.%s", base, ext)
        }

        private fun extensionFor(song: Song): String {
            // URI 可能带 ?sz= 查询参数，须从解析后的远程路径取扩展名
            val path = parseNasUri(song.uri)?.second ?: song.uri
            path.substringAfterLast('.', "").takeIf { it.length in 2..5 && it.all { c -> c.isLetterOrDigit() } }
                ?.let { return it.lowercase(Locale.ROOT) }
            return when {
                song.mimeType.contains("flac") -> "flac"
                song.mimeType.contains("mpeg") || song.mimeType.contains("mp3") -> "mp3"
                song.mimeType.contains("m4a") || song.mimeType.contains("mp4") -> "m4a"
                song.mimeType.contains("ogg") -> "ogg"
                song.mimeType.contains("wav") -> "wav"
                else -> "mp3"
            }
        }
    }
}
