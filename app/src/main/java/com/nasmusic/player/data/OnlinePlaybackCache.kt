package com.nasmusic.player.data

import android.content.Context
import com.nasmusic.player.core.AudioTarget
import com.nasmusic.player.core.OnlineTrack
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 在线曲目「试听」缓存。
 *
 * 各音源公开直链用 OkHttp 下载是稳定的，但不同机型的 ExoPlayer HttpDataSource 对
 * Range / 重定向 / 证书兼容不一，容易报 Source error。因此在线播放先用 OkHttp 把
 * 直链落到 App 私有缓存，再用本地文件 URI 交给播放器。
 *
 * 关键约束：交给 ExoPlayer 的必须是「下载完成、扩展名正确」的完整文件。
 * v2.3.66 曾把仍在写入的 .part 文件提前交给播放器（边下边播），但 FileDataSource
 * 在 open() 时按当时的文件长度锁定 bytesRemaining，读到末尾即判定 EOF；下载完成后
 * renameTo 又会移走播放器正在读的路径 —— 表现为起播失败或播放中途断流。
 * v2.3.67 起恢复为「整首下载完成后再播」，起播等待改由「试听走较小码率 + 跳过
 * 慢镜像 + 缓存命中秒开」来压缩，而不是牺牲可播放性。
 */
class OnlinePlaybackCache(private val context: Context) {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    // 后台下载作用域：ViewModel 销毁也不中断正在写入的音频。
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val directory: File
        get() = File(context.cacheDir, DIR).apply { if (!exists()) mkdirs() }

    /** 同一首歌的下载任务复用，避免重复点击发起多条连接。 */
    private class DownloadJob(val done: CompletableDeferred<File>)
    private val inFlight = ConcurrentHashMap<String, DownloadJob>()

    /**
     * 返回可立即交给播放器播放的本地文件（完整的、带正确扩展名）。
     * - 命中完整缓存：直接返回（秒开）。
     * - 未命中：等整首下载完成后返回正式缓存文件。
     *
     * 保留 prepareForPlayback 这个名字是为了兼容调用方；它现在与 prepare 语义一致，
     * 但明确表达「这是给播放器用的入口」。
     */
    suspend fun prepareForPlayback(track: OnlineTrack, target: AudioTarget): File =
        prepare(track, target)

    /** 整首下载完成后返回正式缓存文件。 */
    suspend fun prepare(track: OnlineTrack, target: AudioTarget): File = withContext(Dispatchers.IO) {
        val key = cacheKey(track)
        val ext = target.ext.ifBlank { "mp3" }
        val file = File(directory, "$key.$ext")
        if (file.exists() && file.length() > 4096) {
            file.setLastModified(System.currentTimeMillis())
            return@withContext file
        }
        val job = inFlight.computeIfAbsent(key) { startDownload(key, file, target) }
        job.done.await()
    }

    /** 启动后台下载：单条连接流式写 .part，下完校验后改名为正式缓存。 */
    private fun startDownload(key: String, file: File, target: AudioTarget): DownloadJob {
        val done = CompletableDeferred<File>()
        scope.launch {
            val part = File(directory, "$key.part")
            runCatching { part.delete() } // 清掉上次失败残留的半截文件
            try {
                val request = Request.Builder().url(target.url).apply {
                    target.headers.forEach { (name, value) -> header(name, value) }
                    header("User-Agent", UA)
                }.build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                    val body = response.body ?: throw IOException("空响应")
                    part.outputStream().use { out ->
                        body.byteStream().use { input ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                if (n > 0) out.write(buffer, 0, n)
                            }
                        }
                    }
                }
                if (part.length() < 4096) throw IOException("音频内容过小")
                if (file.exists()) file.delete()
                if (!part.renameTo(file)) throw IOException("缓存写入失败")
                trim()
                done.complete(file)
            } catch (e: Throwable) {
                done.completeExceptionally(e)
            } finally {
                inFlight.remove(key)
            }
        }
        return DownloadJob(done)
    }

    private fun cacheKey(track: OnlineTrack): String =
        track.uid.replace(Regex("[^A-Za-z0-9_.-]"), "_").take(80)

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
