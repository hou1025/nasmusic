package com.nasmusic.player.playback

import java.util.concurrent.ConcurrentHashMap

/**
 * 在线音源直链的播放请求头注册表。
 *
 * 背景：部分音源的公开直链要求特定的 User-Agent / Referer 才会返回音频数据
 * （例如网易云外链、部分 FLAC 镜像）。这些参数在解析阶段由 [com.nasmusic.player.data.OnlineMusicResolver]
 * 得到，但 MediaItem 本身无法携带 HTTP 请求头。这里以播放 URI 为 key 暂存，
 * 由 [OnlinePlaybackDataSourceFactory] 在真正发出 HTTP 请求前注入。
 *
 * 只存内存、按 URI 精确匹配、不写数据库、不回传第三方；条目数做上限防止无限增长。
 */
object OnlinePlaybackRegistry {
    private val headers = ConcurrentHashMap<String, Map<String, String>>()

    fun register(uri: String, extra: Map<String, String>) {
        if (uri.isBlank() || extra.isEmpty()) return
        if (headers.size > 300) headers.clear()
        headers[uri] = extra
    }

    fun headersFor(uri: String?): Map<String, String> =
        if (uri.isNullOrBlank()) emptyMap() else headers[uri] ?: emptyMap()
}
