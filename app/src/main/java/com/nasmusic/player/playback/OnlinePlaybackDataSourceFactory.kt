package com.nasmusic.player.playback

import android.content.Context
import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.TransferListener

/**
 * 播放数据源工厂：在 DefaultDataSource 之外增加 ResolvingDataSource，在每次 HTTP 请求
 * 发出前按 URI 注入解析阶段得到的 Referer / User-Agent；同时按 scheme 路由：
 * nas:// -> NasDataSource，http(s) -> DefaultHttpDataSource，其余交给 DefaultDataSource。
 *
 * 关键：DefaultDataSource 对 http(s) 也使用传入的 baseDataSourceFactory。旧实现只传了
 * NasDataSourceFactory，网络 URI 会落进去并抛「无效的 NAS 音乐地址」，因此在线音源
 * 只能先整首下载成本地文件再播。本机音源服务的 /api/stream/<token> 是稳定且支持
 * Range 的代理地址，现在可直接交给 Media3 边下边播，与 Web 端 <audio src> 一致。
 */
class OnlinePlaybackDataSourceFactory(
    context: Context,
    nasUpstream: DataSource.Factory
) : DataSource.Factory {

    private val delegate: DataSource.Factory = ResolvingDataSource.Factory(
        DefaultDataSource.Factory(context, RoutingDataSourceFactory(nasUpstream))
    ) { spec ->
        val extra = OnlinePlaybackRegistry.headersFor(spec.uri.toString())
        if (extra.isEmpty()) {
            spec
        } else {
            val merged = spec.httpRequestHeaders.toMutableMap().apply { putAll(extra) }
            spec.buildUpon().setHttpRequestHeaders(merged).build()
        }
    }

    override fun createDataSource(): DataSource = delegate.createDataSource()

    /** 超时与服务端 requests.get(timeout=(10, 30)) 对齐，避免上游首字节稍慢就被默认 8s 砍断。 */
    private class RoutingDataSourceFactory(
        private val nas: DataSource.Factory,
        private val http: DataSource.Factory = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(30_000)
            .setAllowCrossProtocolRedirects(true)
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            RoutingDataSource(nas.createDataSource(), http.createDataSource())
    }

    /** 在 open() 拿到 URI 时再决定实际数据源，Factory 阶段拿不到 DataSpec。 */
    private class RoutingDataSource(
        private val nas: DataSource,
        private val http: DataSource
    ) : DataSource {
        private var current: DataSource? = null

        override fun open(spec: DataSpec): Long {
            val picked = if (spec.uri.scheme?.equals("nas", ignoreCase = true) == true) nas else http
            current = picked
            return picked.open(spec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            current?.read(buffer, offset, length) ?: -1

        override fun addTransferListener(transferListener: TransferListener) {
            nas.addTransferListener(transferListener)
            http.addTransferListener(transferListener)
        }

        override fun getUri(): Uri? = current?.uri

        override fun getResponseHeaders(): Map<String, List<String>> =
            current?.responseHeaders ?: emptyMap()

        override fun close() {
            try {
                current?.close()
            } finally {
                current = null
            }
        }
    }
}
