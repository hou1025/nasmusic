package com.nasmusic.player.data

import android.content.Context
import com.nasmusic.player.core.Song

/**
 * 「搜索歌曲下载源」与曲库曲目的对应关系：songId -> 服务端 token。
 *
 * 服务端的 /api/stream、/api/cover、/api/lyric、/api/download 共用同一张
 * TrackRegistry（token 注册表）。在线结果播放时 uri 就是 /api/stream/<token>，
 * 但歌曲下载到本地后 uri 变成 content://...，token 就丢了，点「下载歌词」
 * 只能回落到第三方歌词站。这里在下载登记时把 token 迁到新的本地 songId，
 * 让本地歌曲依旧能用当初那条搜索下载源取同一份已解析好的歌词。
 *
 * 只保存 token（不含主机地址），真正请求时按 MusicDlServiceApi 当前 baseUrl
 * 重新拼装 /api/lyric/<token>，服务地址自动探测变化后原地址随之更新。
 */
class ServiceLyricRegistry(context: Context) {
    private val prefs = context.getSharedPreferences("nasmusic_service_lyrics", Context.MODE_PRIVATE)

    fun remember(songId: String, token: String) {
        if (songId.isBlank() || token.isBlank()) return
        prefs.edit().putString("t:$songId", token).apply()
    }

    /** 在线临时曲目登记：同时按「标题|艺人」存一份，便于下载后新 id 兜底命中。 */
    fun rememberSong(song: Song, token: String) {
        if (token.isBlank()) return
        prefs.edit()
            .putString("t:${song.id}", token)
            .putString("k:${key(song.title, song.artist)}", token)
            .apply()
    }

    fun tokenFor(song: Song): String =
        prefs.getString("t:${song.id}", null)?.takeIf { it.isNotBlank() }
            ?: prefs.getString("k:${key(song.title, song.artist)}", null).orEmpty()

    fun forget(songId: String) {
        prefs.edit().remove("t:$songId").apply()
    }

    private fun key(title: String, artist: String): String =
        (title.trim().lowercase() + "|" + artist.trim().lowercase())
}
