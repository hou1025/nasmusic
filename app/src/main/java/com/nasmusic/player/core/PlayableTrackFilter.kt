package com.nasmusic.player.core

/**
 * 搜索结果「可播放链接」过滤（纯逻辑，无 Android 依赖，便于单测）。
 *
 * 在线结果有两类播放途径：
 * 1) 直接链接：服务代理 /api/stream 或音源返回的 http 直链（directUrl）；
 * 2) 点击后再解析：自研音源给出 songId / hash / 文件列表等参数，由 resolver 现算直链。
 *
 * 只有两者都没有的条目才是「无用链接」，搜索时应剔除，避免显示点了必然失败的歌。
 * 注意：不绕过付费墙；restricted 条目即使有标题也按不可播处理（除非带公开直链）。
 */
object PlayableTrackFilter {

    /** 是否带有任意可用的解析参数。 */
    fun hasResolutionParams(
        songId: String,
        songType: String,
        hash: String,
        sqHash: String,
        hqHash: String,
        albumMid: String,
        fileCount: Int
    ): Boolean = songId.isNotBlank() || songType.isNotBlank() ||
        hash.isNotBlank() || sqHash.isNotBlank() || hqHash.isNotBlank() ||
        albumMid.isNotBlank() || fileCount > 0

    /** 直链是否是可用的 http(s) 地址。 */
    fun isHttpUrl(url: String): Boolean {
        val v = url.trim()
        return v.startsWith("http://", true) || v.startsWith("https://", true)
    }

    /**
     * 该条目是否有播放途径。
     * @param directUrl 现成的直链
     * @param hasResolveParams 是否能点击后解析
     */
    fun isPlayable(directUrl: String, hasResolveParams: Boolean): Boolean =
        isHttpUrl(directUrl) || hasResolveParams

    /**
     * 顶层 sourceId 是否可作为解析参数。网易云 / 酷我 / QQ 的搜索结果把歌曲 id
     * 放在 sourceId 而非 extra.songId，过滤时必须算上，否则会把这些结果全部误杀。
     */
    fun sourceIdIsResolvable(sourceId: String): Boolean = sourceId.isNotBlank()
}
