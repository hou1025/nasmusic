package com.nasmusic.player.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.nasmusic.player.core.AudioTarget
import com.nasmusic.player.core.OnlineTrack
import com.nasmusic.player.core.mimeForExt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 把在线搜索结果直接下载到本机公共音乐目录。
 *
 * 与 NAS 下载器的区别：这里处理的是公开 http(s) 音频直链，先解析真实地址，
 * 再以流式写入 MediaStore；完成后触发本地曲库扫描，作为普通本地歌曲出现。
 */
class OnlineMusicDownloader(private val context: Context) {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    suspend fun download(
        track: OnlineTrack,
        target: AudioTarget,
        onProgress: (done: Long, total: Long) -> Unit = { _, _ -> }
    ): Result<Uri> = runCatching {
        withContext(Dispatchers.IO) {
            val fileName = buildFileName(track, target.ext)
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Audio.Media.MIME_TYPE, mimeForExt(target.ext))
                put(MediaStore.Audio.Media.TITLE, track.title)
                put(MediaStore.Audio.Media.ARTIST, track.artistText)
                put(MediaStore.Audio.Media.ALBUM, track.album)
                if (track.durationSec > 0) put(MediaStore.Audio.Media.DURATION, track.durationSec * 1000L)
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

            val builder = Request.Builder().url(target.url)
            target.headers.forEach { (name, value) -> builder.header(name, value) }
            builder.header("User-Agent", UA)

            var written = 0L
            try {
                client.newCall(builder.build()).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("下载失败：HTTP ${response.code}")
                    val body = response.body ?: throw IOException("下载失败：响应为空")
                    val total = body.contentLength().takeIf { it > 0 } ?: target.sizeBytes
                    val out = context.contentResolver.openOutputStream(uri)
                        ?: throw IOException("无法写入下载文件")
                    out.use { os ->
                        body.byteStream().use { input ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                if (n == 0) continue
                                os.write(buffer, 0, n)
                                written += n
                                onProgress(written, total)
                            }
                        }
                    }
                }
                if (written < 4096) throw IOException("下载内容过小，可能是无效链接")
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
        private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        fun buildFileName(track: OnlineTrack, ext: String): String {
            val title = track.title.replace(Regex("[\\\\/:*?\"<>|\r\n\t]"), " ").trim()
            val artist = track.artistText.replace(Regex("[\\\\/:*?\"<>|\r\n\t]"), " ").trim()
            val base = listOf(title, artist).filter { it.isNotBlank() }.joinToString(" - ")
                .ifBlank { "NasMusic-${track.uid.take(12)}" }
                .take(90)
            return String.format(Locale.ROOT, "%s.%s", base, ext)
        }
    }
}
