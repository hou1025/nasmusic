@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nasmusic.player.playback

import android.content.Context
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource

/**
 * 播放数据源工厂：在 DefaultDataSource（含 nas:// 自定义源）之外，
 * 增加一个 ResolvingDataSource 层，在每次 HTTP 请求发出前按 URI 注入
 * 解析阶段得到的 Referer / User-Agent。
 *
 * 这样在线直链与本地/NAS 走同一条播放链路，但只有在线直链会带上专属请求头；
 * 没有注册请求头的 URI 原样透传，不影响本地文件与 NAS 播放性能。
 */
class OnlinePlaybackDataSourceFactory(
    context: Context,
    nasUpstream: DataSource.Factory
) : DataSource.Factory {

    private val delegate: DataSource.Factory = ResolvingDataSource.Factory(
        DefaultDataSource.Factory(context, nasUpstream)
    ) { spec ->
        val extra = OnlinePlaybackRegistry.headersFor(spec.uri?.toString())
        if (extra.isEmpty()) {
            spec
        } else {
            val merged = spec.httpRequestHeaders.toMutableMap().apply { putAll(extra) }
            spec.buildUpon().setHttpRequestHeaders(merged).build()
        }
    }

    override fun createDataSource(): DataSource = delegate.createDataSource()
}
