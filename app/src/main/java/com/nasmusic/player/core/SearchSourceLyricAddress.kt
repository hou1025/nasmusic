package com.nasmusic.player.core

/**
 * 「下载歌词 = 搜索下载音乐源」的地址契约（纯逻辑，无 Android 依赖，便于单测）。
 *
 * 桌面服务 MusicDL-WebPlayer 的 /api/stream、/api/cover、/api/lyric、/api/download
 * 共用同一张 token 注册表。因此搜索下载音乐拿到的 token，可以直接拼出同一台服务上的
 * /api/lyric/<token> 下载歌词——这就是「搜索下载源」歌词源。
 *
 * 服务地址自动探测变化后，歌词地址按当前 baseUrl 重新拼装，不缓存旧主机地址。
 */
object SearchSourceLyricAddress {

    /** 歌词源 key：搜索下载源（与搜索下载音乐同一条服务链路）。 */
    const val SERVICE_KEY = "SERVICE"

    /**
     * 老版本遗留的歌词源 key 归并：AUTO（自动/服务优先）与未知值都归到搜索下载源。
     * LRCLIB / NETEASE 是用户显式选择的第三方源，保留。
     */
    fun normalizeSourceKey(key: String?): String = when (key) {
        "LRCLIB", "NETEASE" -> key
        else -> SERVICE_KEY
    }

    /** 下载歌词地址：搜索下载源当前生效的服务地址 + /api/lyric/<token>。 */
    fun lyricUrl(baseUrl: String, token: String): String =
        "${baseUrl.trim().trimEnd('/')}/api/lyric/$token"

    /** 下载音乐地址：与歌词共用 baseUrl + token。 */
    fun streamUrl(baseUrl: String, token: String): String =
        "${baseUrl.trim().trimEnd('/')}/api/stream/$token"

    /**
     * 从搜索下载源的一类地址里取 token：stream / lyric / cover / download 通用；
     * 也接受裸 token。取不到返回空串。
     */
    fun tokenOf(source: String): String {
        val value = source.trim()
        if (value.isBlank()) return ""
        for (prefix in listOf("/api/stream/", "/api/lyric/", "/api/cover/", "/api/download/")) {
            val idx = value.lastIndexOf(prefix)
            if (idx >= 0) {
                return value.substring(idx + prefix.length)
                    .substringBefore('?').substringBefore('/')
            }
        }
        return value.takeIf {
            !it.contains('/') && !it.contains(':') && !it.contains('?')
        }.orEmpty()
    }

    /**
     * 从下载音乐的地址推出同一条链路的歌词地址（核心契约）：
     * 换协议头不改 token，地址始终指向同一台服务的 /api/lyric/<token>。
     */
    fun lyricUrlFromMusicUrl(baseUrl: String, musicUrl: String): String {
        val token = tokenOf(musicUrl)
        return if (token.isBlank()) "" else lyricUrl(baseUrl, token)
    }
}
