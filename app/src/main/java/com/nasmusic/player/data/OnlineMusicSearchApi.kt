package com.nasmusic.player.data

import com.nasmusic.player.core.OnlineAudioFile
import com.nasmusic.player.core.OnlineSearchBundle
import com.nasmusic.player.core.OnlineSourceOutcome
import com.nasmusic.player.core.OnlineTrack
import com.nasmusic.player.core.OnlineTrackExtra
import com.nasmusic.player.core.WebSourceKey
import com.nasmusic.player.core.extFromMime
import com.nasmusic.player.core.normalizeExt
import com.nasmusic.player.core.normalizeQuality
import com.nasmusic.player.core.qualityRank
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 八大在线音源聚合搜索，Android 原生实现。
 *
 * 接口与解析规则参考 MIT 项目 HRuiCcc/RuiC-MusicDock，保持「单源失败不影响整体」、
 * 「公开接口、不登录、不绕过付费墙」的边界。结果按音源并发拉取，UI 侧一次汇总展示。
 */
class OnlineMusicSearchApi(
    /** 直接引用的本机音源服务（MusicDL-WebPlayer），不做任何修改。 */
    private val serviceApi: MusicDlServiceApi
) {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(9, TimeUnit.SECONDS)
            .writeTimeout(6, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /**
     * 渐进式搜索：每个音源一有结果就通过 [onPartial] 立即回调，UI 可先展示快源结果，
     * 不必等最慢的音源（超时/海外源）拖住整批。回调发生在 IO 子协程，调用方需线程安全。
     */
    suspend fun searchAll(
        keyword: String,
        sourceKeys: List<String>,
        limit: Int = 20,
        onPartial: (OnlineSourceOutcome) -> Unit = {}
    ): OnlineSearchBundle = coroutineScope {
        val query = keyword.trim()
        if (query.isBlank() || sourceKeys.isEmpty()) return@coroutineScope OnlineSearchBundle(query)

        val keys = sourceKeys.mapNotNull { WebSourceKey.from(it) }.distinct()
        // 阻塞式 SSE 的断连由调用方 ViewModel 的 callbackFlow awaitClose / 取消分支负责
        // （见 webSearchResults），这里不再重复挂钩，避免重复取消正在进行的下一次搜索。
        val deferred = keys.map { key ->
            async(Dispatchers.IO) {
                // 直接引用本机音源服务的 SSE 流式结果，不进入自研音源解析链路。
                if (key == WebSourceKey.MUSICDL) {
                    return@async searchViaService(query, limit, onPartial)
                }
                val sourceStarted = System.currentTimeMillis()
                val outcome = try {
                    // 分级超时（参考 Web 版 per-source watchdog 思路）：国内接口 6s 足够，
                    // 海外源（Audius / ccMixter / Wikimedia）跨境往返慢，给 12s 才不会
                    // 每次都被 6s 硬超时砍掉、表现为"这个音源永远搜不到结果"。
                    // 各源并发 + 渐进推送，慢源不会拖住快源上屏。
                    withTimeout(if (key in OVERSEAS_SOURCES) 12_000L else 6_000L) {
                        val tracks = searchSource(key, query, limit.coerceIn(1, 30))
                            .map { it.copy(uid = "${key.key}:${it.sourceId}") }
                            .distinctBy { it.uid }
                            // 过滤无播放链接的结果：既没有 http 直链、也没有可解析参数
                            // 的条目点了必然失败，搜索阶段就剔除，别占用首屏。
                            .filter { hasPlayableRoute(it) }
                            // 剔除 cloudsearch 之类的联想噪声：搜「发如雪」却返回「夜曲」「年轮」。
                            .filter { isRelevant(it, query) }
                            .let { rerank(it, query) }
                            .take(limit)
                        OnlineSourceOutcome(
                            source = key,
                            tracks = tracks,
                            count = tracks.size,
                            elapsedMs = System.currentTimeMillis() - sourceStarted
                        )
                    }
                } catch (e: CancellationException) {
                    // 新关键词/离开页面会取消上一次搜索：取消不是失败，也不能再回调旧结果，
                    // 否则陈旧结果会覆盖新搜索的首屏，表现为「再搜一次变慢/结果错乱」。
                    throw e
                } catch (e: Throwable) {
                    OnlineSourceOutcome(
                        source = key,
                        elapsedMs = System.currentTimeMillis() - sourceStarted,
                        error = friendlySourceError(e)
                    )
                }
                // 单源完成即回调，快源（国内接口）通常 1 秒内即可上屏
                onPartial(outcome)
                outcome
            }
        }
        val outcomes = deferred.map { it.await() }
        OnlineSearchBundle(keyword = query, outcomes = outcomes)
    }

    private fun friendlySourceError(e: Throwable): String = when {
        e.message.isNullOrBlank() -> e.javaClass.simpleName
        e.message!!.length > 80 -> e.message!!.take(80)
        else -> e.message!!
    }

    /**
     * 该结果是否有播放途径：现成 http 直链，或点击后可解析的参数（songId/hash/files…）。
     * 两者都没有就是「无用链接」，搜索阶段剔除。
     */
    private fun hasPlayableRoute(track: OnlineTrack): Boolean {
        val e = track.extra
        // 顶层 sourceId 本身就是解析参数：网易云/酷我/QQ 都把歌曲 id 放在这里，
        // 只有 QQ 额外复制到了 extra.albumMid。若只看 extra 会把这些音源的结果全部误杀
        // （服务未连接时表现为「搜不到任何在线歌曲」）。
        val hasParams = com.nasmusic.player.core.PlayableTrackFilter.sourceIdIsResolvable(track.sourceId) ||
            com.nasmusic.player.core.PlayableTrackFilter.hasResolutionParams(
                songId = e.songId, songType = e.songType, hash = e.hash,
                sqHash = e.sqHash, hqHash = e.hqHash, albumMid = e.albumMid,
                fileCount = e.files.size
            )
        return com.nasmusic.player.core.PlayableTrackFilter.isPlayable(e.directUrl, hasParams)
    }

    private suspend fun searchSource(key: WebSourceKey, query: String, limit: Int): List<OnlineTrack> =
        withContext(Dispatchers.IO) {
            when (key) {
                WebSourceKey.NETEASE -> searchNetease(query, limit)
                WebSourceKey.KUWO -> searchKuwo(query, limit)
                WebSourceKey.FIVESING -> searchFiveSing(query, limit)
                WebSourceKey.AUDIUS -> searchAudius(query, limit)
                WebSourceKey.CCMIXTER -> searchCcMixter(query, limit)
                WebSourceKey.WIKIMEDIA -> searchWikimedia(query, limit)
                WebSourceKey.QQ -> searchQQ(query, limit)
                WebSourceKey.KUGOU -> searchKugou(query, limit)
                // 服务音源走 searchViaService，不走这里
                WebSourceKey.MUSICDL -> emptyList()
            }
        }

    /**
     * 直接引用本机音源服务的 SSE 搜索：服务每解析出一条（已验证直链）就推送一次，
     * 实现与 Web 端一致的「曲目级渐进」。结果保持服务返回的原样顺序，不做二次
     * 过滤/重排/解析 —— 这正是「准确率和下载」与服务端完全一致的根本原因。
     * 服务不可用时按单源失败处理，不影响其它音源。
     */
    private fun searchViaService(
        query: String,
        limit: Int,
        onPartial: (OnlineSourceOutcome) -> Unit
    ): OnlineSourceOutcome {
        val key = WebSourceKey.MUSICDL
        val started = System.currentTimeMillis()
        val tracks = ArrayList<OnlineTrack>()
        return try {
            val ids = serviceApi.selectedSourceIds()
            if (ids.isEmpty()) {
                return OnlineSourceOutcome(
                    source = key, elapsedMs = System.currentTimeMillis() - started,
                    error = "音源服务未连接"
                )
            }
            serviceApi.search(query, ids) { item ->
            var added = false
                val snapshot = synchronized(tracks) {
                    val uid = "musicdl:${item.token}"
                    // 服务端可能把同一 token 推两次（多页 bucket 重叠），必须按 uid 去重，
                    // 否则 LazyColumn 的 key = "web:$uid" 会因重复 key 直接崩溃。
                    if (tracks.none { it.uid == uid } && tracks.size < limit) {
                        tracks.add(item.toOnlineTrack())
                        added = true
                    }
                    tracks.toList()
                }
                if (added) {
                    onPartial(
                        OnlineSourceOutcome(
                            source = key, tracks = snapshot, count = snapshot.size,
                            elapsedMs = System.currentTimeMillis() - started
                        )
                    )
                }
            }
            val final = synchronized(tracks) { tracks.toList() }
            val elapsed = System.currentTimeMillis() - started
            onPartial(OnlineSourceOutcome(source = key, tracks = final, count = final.size, elapsedMs = elapsed))
            OnlineSourceOutcome(source = key, tracks = final, count = final.size, elapsedMs = elapsed)
        } catch (e: Throwable) {
            OnlineSourceOutcome(
                source = key, elapsedMs = System.currentTimeMillis() - started,
                error = friendlySourceError(e)
            )
        }
    }

    /** 服务返回的曲目 -> 统一模型；播放/下载地址直接引用服务的 /api/stream/<token>。 */
    private fun ServiceTrack.toOnlineTrack(): OnlineTrack {
        val losslessExt = ext.lowercase(Locale.ROOT) in setOf("flac", "wav", "ape", "alac")
        val qualities = when {
            lossless || losslessExt -> listOf("flac", "320k", "128k")
            else -> listOf("320k", "128k")
        }
        return OnlineTrack(
            uid = "musicdl:$token",
            source = WebSourceKey.MUSICDL,
            sourceId = token,
            title = songName,
            artists = listOf(singers),
            album = album,
            durationSec = parseServiceDuration(duration),
            // 与 Web 端 <img src="/api/cover/<token>"> 一致，走服务代理避开上游防盗链。
            coverUrl = if (coverUrl.isNotBlank()) serviceApi.coverUrl(token) else "",
            qualities = qualities,
            extra = OnlineTrackExtra(
                directUrl = serviceApi.streamUrl(token),
                // 与播放/下载同一个 token：歌词取自服务已解析好的 song_info.lyric，
                // 等价于 Web 端 fetch('/api/lyric/<token>')。
                lyricUrl = serviceApi.lyricUrl(token),
                ext = ext,
                sizeBytes = parseServiceSize(fileSize)
            ),
            // 服务只推送 with_valid_download_url 的结果，因此不标记为付费受限
            restricted = false
        )
    }

    /** "00:03:29" / "03:29" -> 秒。 */
    private fun parseServiceDuration(value: String): Int = runCatching {
        val parts = value.split(':').map { it.trim().toInt() }
        when (parts.size) {
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            2 -> parts[0] * 60 + parts[1]
            else -> 0
        }
    }.getOrDefault(0)

    /** 服务返回的 "8.2 MB" / "1.1 GB" / "320 KB" -> 字节，用于下载进度总长兜底。 */
    private fun parseServiceSize(value: String): Long = runCatching {
        val s = value.trim()
        if (s.isBlank()) return@runCatching 0L
        val num = Regex("[0-9.]+").find(s)?.value?.toDoubleOrNull() ?: return@runCatching 0L
        val factor = when {
            s.contains("GB", true) -> 1024.0 * 1024 * 1024
            s.contains("MB", true) -> 1024.0 * 1024
            s.contains("KB", true) -> 1024.0
            else -> 1.0
        }
        (num * factor).toLong()
    }.getOrDefault(0L)

    // ---------- 具体音源 ----------

    private fun searchNetease(query: String, limit: Int): List<OnlineTrack> {
        val result = ArrayList<OnlineTrack>()
        val seenIds = HashSet<String>()
        // 1) 官方接口：版权信息（maxbr）最准，优先采用。
        try {
            val body = FormBody.Builder()
                .add("s", query)
                .add("type", "1")
                .add("limit", limit.toString())
                .add("offset", "0")
                .build()
            val request = Request.Builder()
                .url("https://music.163.com/api/cloudsearch/pc")
                .headers(commonHeaders().newBuilder().add("Referer", "https://music.163.com/").build())
                .post(body)
                .build()
            val root = jsonRequest(request).optJSONObject("result")?.optJSONArray("songs")
            if (root != null) {
                for (i in 0 until root.length()) {
                    val song = root.optJSONObject(i) ?: continue
                    val id = song.optString("id")
                    if (id.isBlank() || !seenIds.add(id)) continue
                    val maxBr = song.optJSONObject("privilege")?.optInt("maxbr", 0) ?: 0
                    val qualities = when {
                        maxBr >= 999_000 -> listOf("flac", "320k", "128k")
                        maxBr >= 320_000 -> listOf("320k", "128k")
                        else -> listOf("128k")
                    }
                    val album = song.optJSONObject("al")
                    val cover = album?.optString("picUrl").orEmpty().let {
                        if (it.isNotBlank() && !it.contains("?")) "$it?param=240y240" else it
                    }
                    result += OnlineTrack(
                        uid = "${WebSourceKey.NETEASE.key}:$id",
                        source = WebSourceKey.NETEASE,
                        sourceId = id,
                        title = cleanText(song.optString("name"), "未知曲目"),
                        artists = jsonStrings(song.optJSONArray("ar"), "name").ifEmpty { listOf("未知艺术家") },
                        album = cleanText(album?.optString("name")),
                        durationSec = (song.optLong("dt", 0L) / 1000L).toInt(),
                        coverUrl = cover,
                        qualities = qualities
                    )
                }
            }
        } catch (_: Throwable) {
            // 官方接口失败时仍走镜像兜底
        }

        // 2) GD 音乐台公开镜像补充：官方接口对部分版权歌曲返回受限时，
        //    镜像仍能搜到曲目（实测「周杰伦」等版权歌可正常返回）。
        //    镜像失败不影响官方结果，也不改变音源数量与 UI。
        if (result.size < limit) {
            runCatching { searchNeteaseMirror(query, limit) }.getOrNull()?.let { mirror ->
                for (track in mirror) {
                    if (track.sourceId.isBlank() || !seenIds.add(track.sourceId)) continue
                    result += track
                    if (result.size >= limit) break
                }
            }
        }
        return result
    }

    /** GD 音乐台镜像的网易云搜索（返回 id/name/artist/album/pic_id），失败抛异常由调用方兜底。 */
    private fun searchNeteaseMirror(query: String, limit: Int): List<OnlineTrack> {
        val url = "https://music-api.gdstudio.xyz/api.php".toHttpUrlOrNull()!!.newBuilder()
            .addQueryParameter("types", "search")
            .addQueryParameter("source", "netease")
            .addQueryParameter("name", query)
            .addQueryParameter("count", limit.coerceIn(1, 30).toString())
            .build()
        val headers = okhttp3.Headers.Builder()
            .add("User-Agent", UA)
            .add("Referer", "https://music.gdstudio.xyz/")
            .build()
        val root = jsonAnyRequest(Request.Builder().url(url).headers(headers).build())
        val array = root as? JSONArray ?: return emptyList()
        val result = ArrayList<OnlineTrack>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val id = item.optString("id")
            if (id.isBlank()) continue
            val picId = item.optString("pic_id")
            val cover = if (picId.isNotBlank()) "https://p2.music.126.net/$picId/" else ""
            val artists = when (val a = item.opt("artist")) {
                is JSONArray -> (0 until a.length()).mapNotNull { a.optString(it).takeIf { s -> s.isNotBlank() } }
                is String -> a.split(Regex("\\s*[,，/、]\\s*")).filter { it.isNotBlank() }
                else -> emptyList()
            }
            result += OnlineTrack(
                uid = "${WebSourceKey.NETEASE.key}:$id",
                source = WebSourceKey.NETEASE,
                sourceId = id,
                title = cleanText(item.optString("name"), "未知曲目"),
                artists = artists.ifEmpty { listOf("未知艺术家") },
                album = cleanText(item.optString("album")),
                coverUrl = cover,
                // 镜像未提供版权码，标 128k，解析时再按实际直链判定音质
                qualities = listOf("128k")
            )
        }
        return result
    }

    private fun searchKuwo(query: String, limit: Int): List<OnlineTrack> {
        val url = "http://search.kuwo.cn/r.s".toHttpUrlOrNull()!!.newBuilder()
            .addQueryParameter("all", query)
            .addQueryParameter("ft", "music")
            .addQueryParameter("itemset", "web_2013")
            .addQueryParameter("client", "kt")
            .addQueryParameter("pn", "0")
            .addQueryParameter("rn", limit.toString())
            .addQueryParameter("rformat", "json")
            .addQueryParameter("encoding", "utf8")
            .build()
        val request = Request.Builder().url(url)
            .headers(commonHeaders().newBuilder().add("Referer", "http://www.kuwo.cn/").build())
            .build()
        val root = jsonLooseRequest(request)
        val items = root.optJSONArray("abslist") ?: root.optJSONArray("musiclist") ?: return emptyList()
        val result = ArrayList<OnlineTrack>(items.length())
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val id = cleanText(item.optString("DC_TARGETID").ifBlank { item.optString("MUSICRID") })
                .removePrefix("MUSIC_")
            if (id.isBlank()) continue
            val formats = item.optString("FORMATS").uppercase(Locale.ROOT)
            val qualities = when {
                formats.contains("FLAC") -> listOf("flac", "320k", "128k")
                formats.contains("MUS3") || formats.contains("MP3H") || formats.contains("MP3320") ->
                    listOf("320k", "128k")
                else -> listOf("128k")
            }
            var pic = item.optString("web_albumpic_short").ifBlank { item.optString("PICPATH") }
            if (pic.isNotBlank() && !pic.startsWith("http")) {
                pic = "https://img1.kuwo.cn/star/albumcover/" + pic.trimStart('/')
            }
            result += OnlineTrack(
                uid = "${WebSourceKey.KUWO.key}:$id",
                source = WebSourceKey.KUWO,
                sourceId = id,
                title = cleanText(item.optString("SONGNAME").ifBlank { item.optString("NAME") }, "未知曲目"),
                artists = listOf(cleanText(item.optString("ARTIST"), "未知艺术家")),
                album = cleanText(item.optString("ALBUM")),
                durationSec = item.optInt("DURATION", 0),
                coverUrl = pic,
                qualities = qualities
            )
        }
        return result
    }

    private fun searchFiveSing(query: String, limit: Int): List<OnlineTrack> {
        val url = "http://search.5sing.kugou.com/home/json".toHttpUrlOrNull()!!.newBuilder()
            .addQueryParameter("keyword", query)
            .addQueryParameter("sort", "1")
            .addQueryParameter("page", "1")
            .addQueryParameter("filter", "0")
            .addQueryParameter("type", "0")
            .build()
        val request = Request.Builder().url(url)
            .headers(commonHeaders().newBuilder().add("Referer", "http://5sing.kugou.com/").build())
            .build()
        val items = jsonLooseRequest(request).optJSONArray("list") ?: return emptyList()
        val result = ArrayList<OnlineTrack>()
        for (i in 0 until minOf(items.length(), limit)) {
            val item = items.optJSONObject(i) ?: continue
            val id = item.optString("songId")
            if (id.isBlank()) continue
            val songType = item.optString("typeEname").ifBlank { "yc" }
            val ext = item.optString("ext").ifBlank { "mp3" }
            val qualities = if (ext.lowercase() in setOf("mp3", "flac", "wav")) listOf("320k", "128k") else listOf("128k")
            result += OnlineTrack(
                uid = "${WebSourceKey.FIVESING.key}:$id:$songType",
                source = WebSourceKey.FIVESING,
                sourceId = "$id:$songType",
                title = cleanText(item.optString("songName"), "未知曲目"),
                artists = listOf(cleanText(item.optString("singer"), "未知歌手")),
                album = cleanText(item.optString("typeName")),
                qualities = qualities,
                extra = OnlineTrackExtra(songId = id, songType = songType)
            )
        }
        return result
    }

    private fun searchAudius(query: String, limit: Int): List<OnlineTrack> {
        val url = "https://api.audius.co/v1/tracks/search".toHttpUrlOrNull()!!.newBuilder()
            .addQueryParameter("query", query)
            .addQueryParameter("limit", limit.toString())
            .addQueryParameter("app_name", "MusicDock")
            .build()
        val items = jsonRequest(Request.Builder().url(url).headers(commonHeaders()).build())
            .optJSONArray("data") ?: return emptyList()
        val result = ArrayList<OnlineTrack>(items.length())
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val id = item.optString("id").ifBlank { item.optString("track_id") }
            if (id.isBlank() || item.optBoolean("is_streamable", true).not()) continue
            val artwork = item.optJSONObject("artwork")
            val cover = artwork?.optString("480x480").orEmpty()
                .ifBlank { artwork?.optString("1000x1000").orEmpty() }
                .ifBlank { artwork?.optString("150x150").orEmpty() }
            result += OnlineTrack(
                uid = "${WebSourceKey.AUDIUS.key}:$id",
                source = WebSourceKey.AUDIUS,
                sourceId = id,
                title = cleanText(item.optString("title"), "未知曲目"),
                artists = listOf(cleanText(item.optJSONObject("user")?.optString("name"), "Audius 音乐人")),
                album = cleanText(item.optString("genre"), "Audius"),
                durationSec = item.optDouble("duration", 0.0).toInt(),
                coverUrl = cover,
                qualities = listOf("320k", "128k")
            )
        }
        return result
    }

    private fun searchCcMixter(query: String, limit: Int): List<OnlineTrack> {
        val url = "https://ccmixter.org/api/query".toHttpUrlOrNull()!!.newBuilder()
            .addQueryParameter("f", "json")
            .addQueryParameter("search", query)
            .addQueryParameter("limit", limit.toString())
            .build()
        val payload = jsonAnyRequest(Request.Builder().url(url).headers(commonHeaders()).build())
        val items = payload as? JSONArray ?: return emptyList()
        val result = ArrayList<OnlineTrack>()
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val files = pickCcFiles(item.optJSONArray("files"))
            if (files.isEmpty()) continue
            val id = item.optString("upload_id")
            if (id.isBlank()) continue
            result += OnlineTrack(
                uid = "${WebSourceKey.CCMIXTER.key}:$id",
                source = WebSourceKey.CCMIXTER,
                sourceId = id,
                title = cleanText(item.optString("upload_name"), "未知曲目"),
                artists = listOf(cleanText(item.optString("user_name"), "ccMixter")),
                album = "ccMixter",
                durationSec = files.first().durationSec,
                qualities = if (files.any { it.ext == "flac" }) listOf("flac", "320k") else listOf("320k"),
                extra = OnlineTrackExtra(files = files)
            )
        }
        return result
    }

    private fun pickCcFiles(raw: JSONArray?): List<OnlineAudioFile> {
        if (raw == null) return emptyList()
        val files = ArrayList<OnlineAudioFile>()
        for (i in 0 until raw.length()) {
            val item = raw.optJSONObject(i) ?: continue
            val url = item.optString("download_url")
            if (!url.startsWith("http")) continue
            val info = item.optJSONObject("file_format_info")
            val ext = normalizeExt(info?.optString("default-ext").orEmpty().ifBlank {
                item.optString("file_name").substringAfterLast('.', "")
            })
            if (ext !in setOf("mp3", "flac", "ogg", "wav", "m4a")) continue
            files += OnlineAudioFile(
                url = url,
                ext = ext,
                sizeBytes = item.optLong("file_rawsize", 0L),
                durationSec = parseDuration(info?.optString("ps"))
            )
        }
        return files.sortedBy { if (it.ext == "flac") 0 else 1 }
    }

    private fun searchWikimedia(query: String, limit: Int): List<OnlineTrack> {
        val url = "https://commons.wikimedia.org/w/api.php".toHttpUrlOrNull()!!.newBuilder()
            .addQueryParameter("action", "query")
            .addQueryParameter("format", "json")
            .addQueryParameter("generator", "search")
            .addQueryParameter("gsrsearch", "filetype:audio $query")
            .addQueryParameter("gsrnamespace", "6")
            .addQueryParameter("gsrlimit", limit.toString())
            .addQueryParameter("prop", "imageinfo")
            .addQueryParameter("iiprop", "url|size|mime|extmetadata|dimensions")
            .addQueryParameter("iiextmetadatafilter", "Artist|LicenseShortName|ImageDescription")
            .build()
        val pages = jsonRequest(Request.Builder().url(url).headers(commonHeaders()).build())
            .optJSONObject("query")?.optJSONObject("pages") ?: return emptyList()
        val entries = ArrayList<Pair<Int, JSONObject>>()
        val keys = pages.keys()
        while (keys.hasNext()) {
            val page = pages.optJSONObject(keys.next()) ?: continue
            entries += (page.optInt("index", 999) to page)
        }
        val result = ArrayList<OnlineTrack>()
        for ((_, page) in entries.sortedBy { it.first }) {
            val info = page.optJSONArray("imageinfo")?.optJSONObject(0) ?: continue
            val directUrl = info.optString("url")
            if (!directUrl.startsWith("http")) continue
            val mime = info.optString("mime")
            if (!mime.startsWith("audio/") && mime != "application/ogg") continue
            var ext = normalizeExt(directUrl.substringBefore('?').substringAfterLast('.', ""))
            if (ext !in setOf("flac", "wav", "ogg", "mp3", "m4a", "aiff")) ext = extFromMime(mime)
            val title = cleanText(page.optString("title"))
                .removePrefix("File:")
                .substringBeforeLast('.')
                .replace('_', ' ')
                .ifBlank { "未知音频" }
            val meta = info.optJSONObject("extmetadata")
            val artist = cleanText(meta?.optJSONObject("Artist")?.optString("value"), "Wikimedia Commons")
            val id = page.optString("pageid")
            if (id.isBlank()) continue
            result += OnlineTrack(
                uid = "${WebSourceKey.WIKIMEDIA.key}:$id",
                source = WebSourceKey.WIKIMEDIA,
                sourceId = id,
                title = title,
                artists = listOf(artist),
                album = "Wikimedia Commons",
                durationSec = info.optDouble("duration", 0.0).toInt(),
                qualities = when (ext) {
                    "flac", "wav", "aiff" -> listOf("flac", "320k")
                    "mp3" -> listOf("320k", "128k")
                    else -> listOf("128k")
                },
                extra = OnlineTrackExtra(directUrl = directUrl, ext = ext)
            )
        }
        return result
    }

    private fun searchQQ(query: String, limit: Int): List<OnlineTrack> {
        val url = "https://c.y.qq.com/soso/fcgi-bin/client_search_cp".toHttpUrlOrNull()!!.newBuilder()
            .addQueryParameter("p", "1")
            .addQueryParameter("n", limit.toString())
            .addQueryParameter("w", query)
            .addQueryParameter("format", "json")
            .addQueryParameter("cr", "1")
            .build()
        val items = jsonLooseRequest(
            Request.Builder().url(url)
                .headers(commonHeaders().newBuilder().add("Referer", "https://y.qq.com/").build())
                .build()
        ).optJSONObject("data")?.optJSONObject("song")?.optJSONArray("list") ?: return emptyList()
        val result = ArrayList<OnlineTrack>(items.length())
        for (i in 0 until items.length()) {
            val song = items.optJSONObject(i) ?: continue
            val mid = song.optString("songmid")
            if (mid.isBlank()) continue
            val sizeLossless = song.optLong("sizeflac", 0L) + song.optLong("sizehires", 0L)
            val qualities = when {
                sizeLossless > 0 -> listOf("flac", "320k", "128k")
                song.optLong("size320", 0L) > 0 -> listOf("320k", "128k")
                else -> listOf("128k")
            }
            val albumMid = song.optString("albummid")
            result += OnlineTrack(
                uid = "${WebSourceKey.QQ.key}:$mid",
                source = WebSourceKey.QQ,
                sourceId = mid,
                title = cleanText(song.optString("songname").ifBlank { song.optString("title") }, "未知曲目"),
                artists = jsonStrings(song.optJSONArray("singer"), "name").ifEmpty { listOf("未知艺术家") },
                album = cleanText(song.optString("albumname")),
                durationSec = song.optInt("interval", 0),
                coverUrl = if (albumMid.isNotBlank()) "https://y.gtimg.cn/music/photo_new/T002R300x300M000$albumMid.jpg" else "",
                qualities = qualities,
                extra = OnlineTrackExtra(albumMid = albumMid)
            )
        }
        return result
    }

    private fun searchKugou(query: String, limit: Int): List<OnlineTrack> {
        val url = "https://songsearch.kugou.com/song_search_v2".toHttpUrlOrNull()!!.newBuilder()
            .addQueryParameter("keyword", query)
            .addQueryParameter("page", "1")
            .addQueryParameter("pagesize", limit.toString())
            .addQueryParameter("platform", "WebFilter")
            .addQueryParameter("userid", "-1")
            .addQueryParameter("clientver", "2000")
            .addQueryParameter("iscorrection", "1")
            .addQueryParameter("privilege_filter", "0")
            .addQueryParameter("filter", "10")
            .addQueryParameter("token", "")
            .addQueryParameter("appid", "1014")
            .addQueryParameter("signature", "")
            .build()
        val items = jsonRequest(Request.Builder().url(url).headers(commonHeaders()).build())
            .optJSONObject("data")?.optJSONArray("lists") ?: return emptyList()
        val result = ArrayList<OnlineTrack>(items.length())
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val hash = item.optString("FileHash").ifBlank { item.optString("EMixSongID") }
            if (hash.isBlank()) continue
            // 酷狗用 Privilege / SQPrivilege / HQPrivilege 标记付费门槛。实测 >=10 的条目
            // 普通/HQ/SQ 三档 playInfo 全部返回「需要付费」，==0 则必定有公开直链。
            // 这里只把它当作"是否有公开音频地址"的判据用于排序与标注，绝不绕过付费校验。
            val privilege = maxOf(
                item.optInt("Privilege", 0),
                item.optInt("SQPrivilege", 0),
                item.optInt("HQPrivilege", 0)
            )
            val restricted = privilege >= 10
            val hasSq = !restricted &&
                (item.optString("SQFileHash").isNotBlank() || item.optInt("SQPrivilege", 0) >= 5)
            val hasHq = !restricted &&
                (item.optString("HQFileHash").isNotBlank() || item.optInt("HQPrivilege", 0) >= 5)
            var image = item.optString("Image")
            if (image.startsWith("//")) image = "https:$image"
            result += OnlineTrack(
                uid = "${WebSourceKey.KUGOU.key}:$hash",
                source = WebSourceKey.KUGOU,
                sourceId = hash,
                title = cleanText(item.optString("SongName"), "未知曲目"),
                artists = listOf(cleanText(item.optString("SingerName"), "未知艺术家")),
                album = cleanText(item.optString("AlbumName")),
                durationSec = item.optInt("Duration", 0),
                coverUrl = image,
                // 付费受限曲目不再虚标「无损」：SQFileHash 只说明存在无损版本，
                // 不代表公开可下载，旧逻辑让这批下不了的条目霸占音质排序首位。
                qualities = when {
                    restricted -> listOf("128k")
                    hasSq -> listOf("flac", "320k", "128k")
                    hasHq -> listOf("320k", "128k")
                    else -> listOf("128k")
                },
                extra = OnlineTrackExtra(
                    hash = hash,
                    sqHash = item.optString("SQFileHash"),
                    hqHash = item.optString("HQFileHash")
                ),
                restricted = restricted
            )
        }
        return result
    }

    // ---------- HTTP / JSON ----------

    private fun commonHeaders(): okhttp3.Headers = okhttp3.Headers.Builder()
        .add("User-Agent", UA)
        .add("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
        .add("Accept", "application/json, text/plain, */*")
        .build()

    private fun jsonRequest(request: Request): JSONObject = jsonAnyRequest(request) as? JSONObject
        ?: throw IOException("接口返回的不是 JSON 对象")

    private fun jsonLooseRequest(request: Request): JSONObject = parseLoose(textRequest(request)) as? JSONObject
        ?: throw IOException("接口返回的不是 JSON 对象")

    private fun jsonAnyRequest(request: Request): Any = parseLoose(textRequest(request))
        ?: throw IOException("接口返回空内容")

    private fun textRequest(request: Request): String {
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            if (body.isBlank()) throw IOException("接口返回空内容")
            return body
        }
    }

    /** 兼容标准 JSON、JSONP、前后杂质和酷我的单引号伪 JSON。 */
    private fun parseLoose(text: String): Any? {
        val raw = text.trim()
        if (raw.isBlank()) return null
        try { return JSONObject(raw) } catch (_: Exception) {}
        try { return JSONArray(raw) } catch (_: Exception) {}

        val jsonp = Regex("^[^(]*\\((.*)\\)\\s*;?$", RegexOption.DOT_MATCHES_ALL).matchEntire(raw)
        if (jsonp != null) {
            val inner = jsonp.groupValues[1].trim()
            try { return JSONObject(inner) } catch (_: Exception) {}
            try { return JSONArray(inner) } catch (_: Exception) {}
        }

        val start = listOf(raw.indexOf('{'), raw.indexOf('[')).filter { it >= 0 }.minOrNull() ?: return null
        val end = maxOf(raw.lastIndexOf('}'), raw.lastIndexOf(']'))
        if (end <= start) return null
        var snippet = raw.substring(start, end + 1)
        try { return JSONObject(snippet) } catch (_: Exception) {}
        try { return JSONArray(snippet) } catch (_: Exception) {}

        // 单引号字符串转双引号；音符名里的英文撇号已由音源转义，简单替换足够安全。
        snippet = snippet.replace(Regex("'((?:\\\\.|[^'\\\\])*)'"), "\"$1\"")
            .replace(Regex(",\\s*([}\\]])"), "$1")
        try { return JSONObject(snippet) } catch (_: Exception) {}
        try { return JSONArray(snippet) } catch (_: Exception) {}
        return null
    }

    private fun jsonStrings(array: JSONArray?, key: String): List<String> {
        if (array == null) return emptyList()
        val result = ArrayList<String>()
        for (i in 0 until array.length()) {
            val value = array.optJSONObject(i)?.optString(key).orEmpty()
            if (value.isNotBlank()) result += value
        }
        return result
    }

    private fun cleanText(value: Any?, fallback: String = ""): String {
        var text = value?.toString().orEmpty()
        // 音源偶发返回字面量 \u0026；先还原，再去 HTML 标签。
        text = Regex("\\\\u([0-9a-fA-F]{4})").replace(text) { match ->
            match.groupValues[1].toInt(16).toChar().toString()
        }
        text = text.replace("\\&", "&").replace("\\/", "/")
        text = Regex("<[^>]*>").replace(text, "")
        text = text.replace("&nbsp;", " ").replace("&amp;", "&").replace("&quot;", "\"")
        return text.trim().ifBlank { fallback }
    }

    private fun parseDuration(value: String?): Int {
        if (value.isNullOrBlank()) return 0
        val digits = Regex("\\d+").findAll(value).map { it.value.toIntOrNull() ?: 0 }.toList()
        return when (digits.size) {
            0 -> 0
            1 -> digits[0]
            2 -> digits[0] * 60 + digits[1]
            3 -> digits[0] * 3600 + digits[1] * 60 + digits[2]
            else -> digits.takeLast(3).let { it[0] * 3600 + it[1] * 60 + it[2] }
        }
    }

    /**
     * 剔除联想噪声：标题、歌手、专辑都不含关键词（也不满足全部分词）的结果，
     * 例如网易云 cloudsearch 搜「发如雪」会夹带「夜曲」「年轮」「杜康」。
     */
    private fun isRelevant(track: OnlineTrack, keyword: String): Boolean {
        val key = normalize(keyword)
        if (key.isBlank()) return true
        val haystack = normalize(track.title) + normalize(track.artistText) + normalize(track.album)
        if (haystack.contains(key)) return true
        val tokens = keyword.split(Regex("\\s+")).map { normalize(it) }.filter { it.isNotBlank() }
        return tokens.isNotEmpty() && tokens.all { haystack.contains(it) }
    }

    /** 相关性排序：精确匹配 > 非伴奏翻唱 > 分词命中；同分保留音源返回的原始顺序。 */
    private fun rerank(tracks: List<OnlineTrack>, keyword: String): List<OnlineTrack> {
        val target = normalize(keyword)
        val tokens = keyword.split(Regex("\\s+")).map { normalize(it) }.filter { it.isNotBlank() }
        // 注意："原唱"是版权歌曲的常见正式标注（如「晴天 (原唱 周杰伦)」），
        // 不能当低优先级，否则搜版权歌时正版结果会被压到后面，看起来像"搜不到"。
        val lowPriority = listOf("伴奏", "翻唱", "cover", "karaoke", "ktv", "纯音乐")
        fun score(track: OnlineTrack): Int {
            val title = normalize(track.title)
            val haystack = "$title ${normalize(track.artistText)}"
            val exact = if (title == target) 1 else 0
            val penalty = if (lowPriority.any { title.contains(it) }) 1 else 0
            val allTokens = if (tokens.isNotEmpty() && tokens.all { haystack.contains(it) }) 1 else 0
            val titleHits = tokens.count { title.contains(it) }
            val matched = tokens.count { haystack.contains(it) }
            // 不再给 lossless 加分：酷狗把"存在无损版本"标成 flac，翻唱因此 +2 分
            // 压过音源首位的正版原唱。音质由展示层统一作为第一排序主键处理。
            return exact * 1000 - penalty * 500 + allTokens * 200 + titleHits * 20 + matched * 5
        }
        // 同分按原始索引升序，保留平台自身的相关性顺序（周杰伦原版通常是第 1 条）。
        return tracks.mapIndexed { index, track -> index to track }
            .sortedWith(
                compareByDescending<Pair<Int, OnlineTrack>> { score(it.second) }
                    .thenBy { it.first }
            )
            .map { it.second }
    }

    private fun normalize(value: String): String =
        value.lowercase(Locale.ROOT).replace(Regex("[\\s\\p{Punct}]"), "")

    companion object {
        private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        /** 跨境接口较慢的音源，单独放宽单源超时。 */
        private val OVERSEAS_SOURCES = setOf(
            WebSourceKey.AUDIUS, WebSourceKey.CCMIXTER, WebSourceKey.WIKIMEDIA
        )
    }
}
