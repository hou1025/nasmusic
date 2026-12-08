package com.nasmusic.player.data

import android.content.Context
import com.nasmusic.player.core.AudioTarget
import com.nasmusic.player.core.OnlineTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 在线曲目「试听」缓存。
 *
 * 背景：八大音源给出的公开直链能下载（OkHttp 链路稳定），但不同机型的 ExoPlayer
 * HttpDataSource 对这些直链的 Range / 重定向 / 证书兼容不一，容易报 Source error。
 * 因此在线播放改为：先用 OkHttp 把直链下载到 App 私有缓存目录，再用本地文件 URI
 * 交给 ExoPlayer 播放——绕开所有网络直链兼容问题，且与「下载到本地」功能互不干扰
 * （试听缓存不写 MediaStore、不进系统媒体库）。
 *
 * 缓存按 uid 命名复用，命中后点同一首歌秒开；超过上限按最旧淘汰。
 */
class OnlinePlaybackCache(private val context: Context) {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val directory: File
        get() = File(context.cacheDir, DIR).apply { if (!exists()) mkdirs() }

    /** 就绪后返回本地音频文件；命中缓存直接返回。失败抛异常，由调用方静默处理。 */
    suspend fun prepare(track: OnlineTrack, target: AudioTarget): File = withContext(Dispatchers.IO) {
        val key = track.uid.replace(Regex("[^A-Za-z0-9_.-]"), "_").take(80)
        val ext = target.ext.ifBlank { "mp3" }
        val file = File(directory, "$key.$ext")
        if (file.exists() && file.length() > 4096) {
            file.setLastModified(System.currentTimeMillis())
            return@withContext file
        }

        val tmp = File(directory, "$key.part")
        val request = Request.Builder().url(target.url).apply {
            target.headers.forEach { (name, value) -> header(name, value) }
            header("User-Agent", UA)
        }.build()
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                val body = response.body ?: throw IOException("空响应")
                body.byteStream().use { input ->
                    tmp.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            if (n > 0) out.write(buffer, 0, n)
                        }
                    }
                }
            }
            if (tmp.length() < 4096) throw IOException("音频内容过小")
            if (file.exists()) file.delete()
            if (!tmp.renameTo(file)) throw IOException("缓存写入失败")
            trim()
            file
        } catch (e: Throwable) {
            runCatching { tmp.delete() }
            throw e
        }
    }

    /** 控制试听缓存总量，按最旧淘汰。 */
    private fun trim() {
        val files = directory.listFiles { f -> f.isFile }?.toList() ?: return
        if (files.size <= MAX_FILES) return
        files.sortedBy { it.lastModified() }
            .take(files.size - MAX_FILES)
            .forEach { runCatching { it.delete() } }
    }

    companion object {
        private const val DIR = "online-playback"
        private const val MAX_FILES = 40
        private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
