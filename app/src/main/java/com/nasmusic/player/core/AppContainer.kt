package com.nasmusic.player.core

import android.content.Context
import com.nasmusic.player.data.CoverFetcher
import com.nasmusic.player.data.LyricsFetcher
import com.nasmusic.player.data.LyricsLoader
import com.nasmusic.player.data.LyricsStore
import com.nasmusic.player.data.MetadataPrefetcher
import com.nasmusic.player.data.MusicDlServiceApi
import com.nasmusic.player.data.MusicRepository
import com.nasmusic.player.data.NasCacheManager
import com.nasmusic.player.data.SongDownloader
import com.nasmusic.player.data.OnlineMusicApi
import com.nasmusic.player.data.NasCredentialsCrypto
import com.nasmusic.player.data.NasRepository
import com.nasmusic.player.data.NasScanner
import com.nasmusic.player.data.OnlineMusicDownloader
import com.nasmusic.player.data.OnlinePlaybackCache
import com.nasmusic.player.data.OnlineMusicResolver
import com.nasmusic.player.data.OnlineMusicSearchApi
import com.nasmusic.player.data.PlaylistRepository
import com.nasmusic.player.data.ServiceLyricRegistry
import com.nasmusic.player.data.db.AppDatabase
import com.nasmusic.player.playback.PlaybackController

/** 轻量手动依赖容器：保持 MVVM 分层，同时避免引入 Hilt/Kapt 的构建复杂度。 */
class AppContainer(private val appContext: Context) {

    val database by lazy { AppDatabase.build(appContext) }
    val settings by lazy { SettingsStore(appContext) }
    val playbackState by lazy { PlaybackStateStore(appContext) }
    val crypto by lazy { NasCredentialsCrypto() }
    /** Subsonic 在线音源客户端：UI 组通过 container.onlineApi 调用测试连接/搜索等接口。 */
    val onlineApi by lazy { OnlineMusicApi(crypto) }
    /** 直接引用本机音源服务（MusicDL-WebPlayer）的地址，服务本身不做任何修改。 */
    val musicDlServiceApi by lazy { MusicDlServiceApi(appContext) }
    /** 搜索下载源 token 与曲库曲目的对应关系，供「下载歌词」回查同一份服务端歌词。 */
    val serviceLyricRegistry by lazy { ServiceLyricRegistry(appContext) }
    /** 公开音乐源聚合搜索 / 直链解析 / 直接下载；含一个直连本机服务的音源。 */
    val webMusicApi by lazy { OnlineMusicSearchApi(musicDlServiceApi) }
    val webMusicResolver by lazy { OnlineMusicResolver() }
    val webMusicDownloader by lazy { OnlineMusicDownloader(appContext, settings) }
    /** 在线试听缓存：先把直链下到私有目录，再用本地文件播放，规避 ExoPlayer 直链兼容问题。 */
    val onlinePlaybackCache by lazy { OnlinePlaybackCache(appContext) }

    val musicRepository by lazy { MusicRepository(appContext, database.songDao(), settings) }
    val playlistRepository by lazy { PlaylistRepository(database.playlistDao()) }
    val nasRepository by lazy {
        NasRepository(appContext, database.nasSourceDao(), database.songDao(), database.playlistDao(), crypto)
    }
    val nasCache by lazy { NasCacheManager(appContext, settings, nasRepository) }
    /** 网络音源歌曲下载到本地公共音乐目录（与临时缓存分开，持久保存且进系统媒体库）。 */
    val songDownloader by lazy { SongDownloader(appContext, nasRepository, settings) }
    val nasScanner by lazy {
        NasScanner(appContext, nasRepository, database.songDao(), settings, onlineApi)
    }
    val lyricsLoader by lazy { LyricsLoader(appContext, nasRepository) }
    val lyricsFetcher by lazy { LyricsFetcher() }
    val lyricsStore by lazy { LyricsStore(appContext) }
    val coverFetcher by lazy { CoverFetcher(appContext) }
    /** 扫描入库后的歌词/封面批量预下载，由 ViewModel 传入 scope 后实例化。 */
    fun newMetadataPrefetcher(
        scope: kotlinx.coroutines.CoroutineScope,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ) = MetadataPrefetcher(
        scope, musicRepository, lyricsFetcher, lyricsStore, coverFetcher, onProgress
    )
    val playbackController by lazy {
        PlaybackController(appContext, musicRepository, nasCache)
    }

    companion object {
        @Volatile
        private var instance: AppContainer? = null

        fun get(context: Context): AppContainer =
            instance ?: synchronized(this) {
                instance ?: AppContainer(context.applicationContext).also { instance = it }
            }
    }
}
