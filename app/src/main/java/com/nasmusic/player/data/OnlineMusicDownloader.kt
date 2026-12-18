package com.nasmusic.player.data

import android.content.Context
import android.net.Uri
import com.nasmusic.player.core.AudioTarget
import com.nasmusic.player.core.OnlineTrack
import com.nasmusic.player.core.SettingsStore
import com.nasmusic.player.core.mimeForExt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 把在线搜索结果直接下载到本机公共音乐目录。
 *
 * 与 NAS 下载器的区别：这里处理的是公开 http(s) 音频直链，先解析真实地址，
 * 再以流式写入 MediaStore；完成后触发本地曲库扫描，作为普通本地歌曲出现。
 */
class OnlineMusicDownloader(
    private val context: Context,
    private val settings: SettingsStore
) {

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
            // 目录取用户设置：系统文件夹选择器选中的目录优先，否则公共「音乐/<子目录>」。
            val sink = DownloadSink(context, settings).open(
                fileName = fileName,
                mime = mimeForExt(target.ext),
                title = track.title,
                artist = track.artistText,
                album = track.album,
                durationMs = track.durationSec * 1000L
            )

            val builder = Request.Builder().url(target.url)
            target.headers.forEach { (name, value) -> builder.header(name, value) }
            builder.header("User-Agent", UA)

            var written = 0L
            try {
                client.newCall(builder.build()).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("下载失败：HTTP ${response.code}")
                    val body = response.body ?: throw IOException("下载失败：响应为空")
                    val total = body.contentLength().takeIf { it > 0 } ?: target.sizeBytes
                    val out = sink.output()
                    out.use { os ->
                        body.byteStream().use { input ->
                            // 与服务端 run_download 的 iter_content(chunk_size=256*1024) 对齐，
                            // 减少逐块 IO 次数，代理流式下载更快。
                            val buffer = ByteArray(256 * 1024)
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
                sink.publish()
                sink.uri
            } catch (e: Throwable) {
                sink.discard()
                throw e
            }
        }
    }

    companion object {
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
