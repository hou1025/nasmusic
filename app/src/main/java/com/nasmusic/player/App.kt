package com.nasmusic.player

import android.app.Application
import com.nasmusic.player.core.AppContainer
import com.nasmusic.player.core.EmbeddedMusicDlService

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val container = AppContainer.get(this)
        // 内嵌服务就绪时主动通知地址探测缓存（Application 单例回调，仅持 applicationContext，不泄漏 Activity）。
        EmbeddedMusicDlService.setOnReadyListener { container.musicDlServiceApi.onEmbeddedReady() }
        // 内嵌 Python 搜索服务后台启动（不阻塞主线程；失败只记 Logcat，APP 回落到外部服务/自研音源）。
        EmbeddedMusicDlService.start(this)
    }
}
