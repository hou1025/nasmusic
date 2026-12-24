package com.nasmusic.player.core

import android.app.Application
import android.util.Log
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.io.File

/**
 * 内嵌 Python 搜索服务（Chaquopy）：把桌面 MusicDL-WebPlayer 的裁剪版在设备本地跑起来，
 * 绑 127.0.0.1:5000，手机不连电脑也能得到与桌面一致的搜索结果。
 *
 * 启动流程（Application.onCreate 后台线程调用 [start]）：
 *  1. 启动 CPython（仅一次），加载 main 模块；
 *  2. 调用 main.start_server(web_dir, files_dir, 5000, ready_file) —— 该方法阻塞到进程结束，
 *     内部 ThreadingHTTPServer 在后台线程监听；
 *  3. Python 侧就绪后写 ready 文件；本类轮询 ready 文件置 [ready] 标志。
 *
 * 不阻塞主线程；任何异常只记 Logcat（Application 无 UI）。
 */
object EmbeddedMusicDlService {
    private const val TAG = "musicdl"
    private const val PORT = 5000

    /** 内嵌服务是否就绪（Python 已监听 127.0.0.1:5000）。 */
    @Volatile
    var ready: Boolean = false
        private set

    /** 是否已尝试启动（避免 onCreate 重复调用）。 */
    @Volatile
    private var started = false

    /**
     * 就绪通知回调（不携带 Context，由 Application 单例注册，避免泄漏 Activity/Context）。
     * 用于解决 probe() 只等 10s 而 ready 轮询 60s 的时序竞态：
     * 若 Python 冷启动 >10s，probe 会先缓存外部地址；ready 就绪时主动回调重新优先内嵌服务。
     */
    @Volatile
    private var onReadyListener: (() -> Unit)? = null

    fun setOnReadyListener(listener: (() -> Unit)?) {
        onReadyListener = listener
        // 若注册时服务已就绪，立即补发一次，避免漏通知
        if (ready) runCatching { listener?.invoke() }
    }

    fun start(app: Application) {
        if (started) return
        started = true
        val readyFile = File(app.filesDir, "server.ready")
        runCatching { if (readyFile.exists()) readyFile.delete() }

        // 后台线程启动 Python 解释器与 HTTP 服务（start_server 内部另起监听线程）。
        Thread {
            try {
                if (!Python.isStarted()) {
                    Python.start(AndroidPlatform(app))
                }
                val py = Python.getInstance()
                val main = py.getModule("main")
                // web_dir 传 filesDir（NasMusic 不请求静态路由）；files_dir 同为该目录。
                main.callAttr(
                    "start_server",
                    app.filesDir.absolutePath,
                    app.filesDir.absolutePath,
                    PORT,
                    readyFile.absolutePath
                )
                Log.i(TAG, "[musicdl] start_server returned (server stopped)")
            } catch (t: Throwable) {
                Log.e(TAG, "[musicdl] failed to start embedded python: ${t.message}", t)
            }
        }.apply { isDaemon = true; name = "musicdl-python" }.start()

        // 独立线程轮询 ready 文件（最多 60s，每 100ms），就绪后置标志。
        Thread {
            val deadline = System.currentTimeMillis() + 60_000L
            while (System.currentTimeMillis() < deadline) {
                if (readyFile.exists()) {
                    ready = true
                    Log.i(TAG, "[musicdl] backend listening on http://127.0.0.1:$PORT")
                    // 主动通知 MusicDlServiceApi 清理此前 probe 缓存的外部地址，使下次搜索优先内嵌服务
                    runCatching { onReadyListener?.invoke() }
                        .onFailure { Log.w(TAG, "[musicdl] onReadyListener failed: ${it.message}") }
                    return@Thread
                }
                try {
                    Thread.sleep(100L)
                } catch (_: InterruptedException) {
                    return@Thread
                }
            }
            Log.w(TAG, "[musicdl] ready file not seen within 60s; will fall back to external service")
        }.apply { isDaemon = true; name = "musicdl-ready" }.start()
    }
}
