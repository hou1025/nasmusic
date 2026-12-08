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
class OnlineMusicSearchApi {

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
        val deferred = keys.map { key ->
            async(Dispatchers.IO) {
                val sourceStarted = System.currentTimeMillis()
                val outcome = try {
                    withTimeout(6_000) {
                        val tracks = searchSource(key, query, limit.coerceIn(1, 30))
                            .map { it.copy(uid = "${key.key}:${it.sourceId}") }
                            .distinctBy { it.uid }
                            .let { rerank(it, query) }
                            .take(limit)
                        OnlineSourceOutcome(
                            source = key,
                            tracks = tracks,
                            count = tracks.size,
                            elapsedMs = System.currentTimeMillis() - sourceStarted
                        )
                    }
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
            }
        }

    // ---------- 具体音源 ----------

    private fun searchNetease(query: String, limit: Int): List<OnlineTrack> {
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
        val root = jsonRequest(request).optJSONObject("result")?.optJSONArray("songs") ?: return emptyList()
        val result = ArrayList<OnlineTrack>(root.length())
        for (i in 0 until root.length()) {
            val song = root.optJSONObject(i) ?: continue
            val id = song.optString("id")
            if (id.isBlank()) continue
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
            val hasSq = item.optString("SQFileHash").isNotBlank() || item.optInt("SQPrivilege", 0) >= 5
            val hasHq = item.optString("HQFileHash").isNotBlank() || item.optInt("HQPrivilege", 0) >= 5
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
                qualities = when {
                    hasSq -> listOf("flac", "320k", "128k")
                    hasHq -> listOf("320k", "128k")
                    else -> listOf("128k")
                },
                extra = OnlineTrackExtra(
                    hash = hash,
                    sqHash = item.optString("SQFileHash"),
                    hqHash = item.optString("HQFileHash")
                )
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

    /** 与参考项目一致的相关性排序：精确匹配 > 非伴奏翻唱 > 分词命中 > 无损优先。 */
    private fun rerank(tracks: List<OnlineTrack>, keyword: String): List<OnlineTrack> {
        val target = normalize(keyword)
        val tokens = keyword.split(Regex("\\s+")).map { normalize(it) }.filter { it.isNotBlank() }
        val lowPriority = listOf("伴奏", "翻唱", "原唱", "cover", "karaoke", "ktv", "纯音乐")
        fun score(track: OnlineTrack): Int {
            val title = normalize(track.title)
            val haystack = "$title ${normalize(track.artistText)}"
            val exact = if (title == target) 1 else 0
            val penalty = if (lowPriority.any { title.contains(it) }) 1 else 0
            val allTokens = if (tokens.isNotEmpty() && tokens.all { haystack.contains(it) }) 1 else 0
            val titleHits = tokens.count { title.contains(it) }
            val matched = tokens.count { haystack.contains(it) }
            return exact * 1000 - penalty * 500 + allTokens * 200 + titleHits * 20 + matched * 5 +
                if (track.lossless) 2 else 0
        }
        return tracks.sortedByDescending { score(it) }
    }

    private fun normalize(value: String): String =
        value.lowercase(Locale.ROOT).replace(Regex("[\\s\\p{Punct}]"), "")

    companion object {
        private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
