package com.nasmusic.player.data

import com.nasmusic.player.core.AudioTarget
import com.nasmusic.player.core.OnlineTrack
import com.nasmusic.player.core.WebSourceKey
import com.nasmusic.player.core.normalizeExt
import com.nasmusic.player.core.normalizeQuality
import com.nasmusic.player.core.qualityFrom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 在线曲目直链解析：下载/播放前才把「音源 + ID」换成真实音频地址。
 *
 * 无损策略与参考项目一致：网易云先走公开聚合镜像 FLAC，失败回落官方 320K / 外链 128K；
 * 其他音源按各自公开接口取最高可用音质。所有接口均不携带账号 Cookie。
 */
class OnlineMusicResolver {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val mirrorCache = ConcurrentHashMap<String, Pair<Long, AudioTarget>>()

    suspend fun resolve(track: OnlineTrack, preferLossless: Boolean = true): Result<AudioTarget> =
        runCatching {
            withContext(Dispatchers.IO) {
                when (track.source) {
                    WebSourceKey.NETEASE -> resolveNetease(track, preferLossless)
                    WebSourceKey.KUWO -> resolveKuwo(track, preferLossless)
                    WebSourceKey.FIVESING -> resolveFiveSing(track)
                    WebSourceKey.AUDIUS -> resolveAudius(track)
                    WebSourceKey.CCMIXTER -> resolveCcMixter(track, preferLossless)
                    WebSourceKey.WIKIMEDIA -> resolveWikimedia(track)
                    WebSourceKey.QQ -> resolveQQ(track, preferLossless)
                    WebSourceKey.KUGOU -> resolveKugou(track, preferLossless)
                    WebSourceKey.MUSICDL -> resolveService(track)
                }
            }
        }

    // ---------- 各音源 ----------

    /**
     * 本机音源服务：搜索阶段服务就已把直链解析并验证好，这里不再发任何解析请求，
     * 直接引用 /api/stream/<token> 代理地址，交给播放缓存 / 下载器拉取音频。
     */
    private fun resolveService(track: OnlineTrack): AudioTarget {
        val url = track.extra.directUrl
        if (!url.startsWith("http")) throw IOException("音源服务地址不可用")
        val ext = normalizeExt(track.extra.ext.ifBlank { "mp3" })
        val lossless = ext in setOf("flac", "wav", "ape", "alac")
        return AudioTarget(
            url = url,
            ext = ext,
            bitrateKbps = if (lossless) 0 else 320,
            quality = if (lossless) "flac" else "320k",
            sizeBytes = track.extra.sizeBytes,
            provider = "本机音源服务"
        )
    }

    private fun resolveNetease(track: OnlineTrack, preferLossless: Boolean): AudioTarget {
        if (preferLossless) {
            resolveNeteaseMirror(track.sourceId)?.let { return it }
        }

        val ids = "[${track.sourceId}]"
        val url = "https://music.163.com/api/song/enhance/player/url/v1".toHttpUrlOrNull()!!.newBuilder()
            .addQueryParameter("ids", ids)
            .addQueryParameter("level", "exhigh")
            .addQueryParameter("encodeType", "mp3")
            .build()
        val body = FormBody.Builder()
            .add("ids", ids)
            .add("level", "exhigh")
            .add("encodeType", "mp3")
            .build()
        val request = Request.Builder().url(url).headers(neteaseHeaders()).post(body).build()
        try {
            val item = json(request).optJSONArray("data")?.optJSONObject(0)
            val direct = item?.optString("url").orEmpty()
            if (direct.startsWith("http")) {
                val br = item?.optInt("br", 0) ?: 0
                return AudioTarget(
                    url = direct,
                    ext = "mp3",
                    bitrateKbps = br / 1000,
                    quality = normalizeQuality(br / 1000),
                    sizeBytes = item?.optLong("size", 0L) ?: 0L,
                    provider = "网易云 · 官方播放地址"
                )
            }
        } catch (_: Throwable) {
            // 官方地址拿不到时继续走外链兜底
        }

        val outer = "https://music.163.com/song/media/outer/url?id=${track.sourceId}.mp3"
        if (reachable(outer, neteaseHeaders())) {
            return AudioTarget(
                url = outer,
                ext = "mp3",
                bitrateKbps = 128,
                quality = "128k",
                provider = "网易云 · 外链播放地址"
            )
        }
        throw IOException("该曲目暂无可用的公开音频地址")
    }

    private fun resolveNeteaseMirror(songId: String): AudioTarget? {
        mirrorCache[songId]?.let { (created, target) ->
            if (System.currentTimeMillis() - created < 6 * 60 * 1000L) return target
            mirrorCache.remove(songId)
        }
        val url = "https://music-api.gdstudio.xyz/api.php".toHttpUrlOrNull()!!.newBuilder()
            .addQueryParameter("types", "url")
            .addQueryParameter("source", "netease")
            .addQueryParameter("id", songId)
            .addQueryParameter("br", "999")
            .build()
        val headers = okhttp3.Headers.Builder()
            .add("User-Agent", UA)
            .add("Referer", "https://music.gdstudio.xyz/")
            .add("Origin", "https://music.gdstudio.xyz")
            .add("Accept", "application/json, text/plain, */*")
            .build()
        repeat(2) { attempt ->
            try {
                client.newCall(Request.Builder().url(url).headers(headers).build()).execute().use { response ->
                    if (response.code in setOf(429, 503)) {
                        Thread.sleep(1500L * (attempt + 1))
                        return@use
                    }
                    if (!response.isSuccessful) return@use
                    val root = JSONObject(response.body?.string().orEmpty())
                    val direct = root.optString("url")
                    if (!direct.startsWith("http")) return@use
                    val bitrate = root.optInt("br", 0)
                    val size = root.optLong("size", 0L)
                    val ext = if (direct.lowercase().contains("flac") || bitrate >= 900) "flac"
                    else normalizeExt(direct.substringBefore('?').substringAfterLast('.', ""))
                    if (ext != "flac") return@use
                    val target = AudioTarget(
                        url = direct,
                        ext = ext,
                        bitrateKbps = bitrate,
                        quality = "flac",
                        sizeBytes = size,
                        provider = "GD 音乐台 · 公开镜像",
                        headers = mapOf("Referer" to "https://music.gdstudio.xyz/")
                    )
                    mirrorCache[songId] = System.currentTimeMillis() to target
                    return target
                }
            } catch (_: Throwable) {
                if (attempt == 0) Thread.sleep(1200L)
            }
        }
        return null
    }

    private fun resolveKuwo(track: OnlineTrack, preferLossless: Boolean): AudioTarget {
        val attempts = if (preferLossless) listOf("2000kflac", "320kmp3") else listOf("320kmp3", "128kmp3")
        var lastError = ""
        for (br in attempts) {
            try {
                val target = kuwoConvert(track.sourceId, br)
                if (target == null) continue
                if (br == "2000kflac" && target.quality != "flac") continue
                return target
            } catch (e: Throwable) {
                lastError = e.message.orEmpty()
            }
        }
        if (preferLossless) {
            kuwoConvert(track.sourceId, "320kmp3")?.let { return it }
        }
        throw IOException(lastError.ifBlank { "酷我暂时没有取到可播放的地址" })
    }

    private fun kuwoConvert(id: String, br: String): AudioTarget? {
        val url = "http://mobi.kuwo.cn/mobi.s".toHttpUrlOrNull()!!.newBuilder()
            .addQueryParameter("f", "web")
            .addQueryParameter("source", "kwplayer_ar_5.1.0.0_B_jiakong_vh.apk")
            .addQueryParameter("type", "convert_url_with_sign")
            .addQueryParameter("br", br)
            .addQueryParameter("rid", id)
            .build()
        val request = Request.Builder().url(url).header("User-Agent", "okhttp/3.10.0").build()
        val data = json(request).optJSONObject("data") ?: return null
        val direct = data.optString("url")
        if (!direct.startsWith("http")) return null
        var fmt = data.optString("format").ifBlank { "mp3" }.lowercase(Locale.ROOT)
        if (fmt !in setOf("mp3", "flac", "m4a", "aac", "ogg", "wav", "wma")) {
            fmt = if (direct.lowercase().contains("flac")) "flac" else "mp3"
        }
        var bitrate = data.optInt("bitrate", 0)
        if (bitrate > 1000) bitrate = if (fmt == "mp3") 320 else 0
        return AudioTarget(
            url = direct,
            ext = fmt,
            bitrateKbps = bitrate,
            quality = qualityFrom(fmt, bitrate),
            provider = "酷我 · 移动端公开接口"
        )
    }

    private fun resolveFiveSing(track: OnlineTrack): AudioTarget {
        val songId = track.extra.songId.ifBlank { track.sourceId.substringBefore(':') }
        val primary = track.extra.songType.ifBlank { "yc" }
        // 5sing 的原唱(yc)/翻唱(fc)必须用对应 songtype，填错会返回「歌曲不存在」。
        // 搜索结果已带正确的 typeEname，这里再做一次兜底：首选失败自动试另一种。
        val candidates = listOf(primary, if (primary == "fc") "yc" else "fc").distinct()
        var lastError = "5sing 这首没有公开下载地址"
        for (songType in candidates) {
            val url = "http://mobileapi.5sing.kugou.com/song/getSongUrl".toHttpUrlOrNull()!!.newBuilder()
                .addQueryParameter("songid", songId)
                .addQueryParameter("songtype", songType)
                .build()
            val data = runCatching {
                json(Request.Builder().url(url).headers(commonHeaders()).build()).optJSONObject("data")
            }.getOrNull()
            if (data == null) {
                lastError = "5sing 没有返回可用的下载地址"
                continue
            }
            for (key in listOf("squrl", "hqurl", "lqurl")) {
                val direct = data.optString(key).ifBlank { data.optString("${key}_backup") }
                if (!direct.startsWith("http")) continue
                val prefix = key.removeSuffix("url")
                val ext = normalizeExt(data.optString("${prefix}ext").ifBlank {
                    direct.substringBefore('?').substringAfterLast('.', "")
                })
                val bitrate = if (key == "lqurl") 128 else 320
                return AudioTarget(
                    url = direct,
                    ext = ext,
                    bitrateKbps = bitrate,
                    quality = qualityFrom(ext, bitrate),
                    sizeBytes = data.optLong("${prefix}size", 0L),
                    provider = "5sing · 公开接口"
                )
            }
        }
        throw IOException(lastError)
    }

    private fun resolveAudius(track: OnlineTrack): AudioTarget = AudioTarget(
        url = "https://api.audius.co/v1/tracks/${track.sourceId}/stream?app_name=MusicDock",
        ext = "mp3",
        bitrateKbps = 320,
        quality = "320k",
        provider = "Audius · 公开流"
    )

    private fun resolveCcMixter(track: OnlineTrack, preferLossless: Boolean): AudioTarget {
        val files = track.extra.files
        val chosen = (if (preferLossless) files.firstOrNull { it.ext == "flac" } else null)
            ?: files.firstOrNull { it.ext == "mp3" }
            ?: files.firstOrNull()
            ?: throw IOException("ccMixter 这首没有可下载文件")
        return AudioTarget(
            url = chosen.url,
            ext = chosen.ext,
            bitrateKbps = if (chosen.ext == "flac") 900 else 320,
            quality = if (chosen.ext == "flac") "flac" else "320k",
            sizeBytes = chosen.sizeBytes,
            provider = "ccMixter · 直链",
            headers = mapOf("Referer" to "https://ccmixter.org/")
        )
    }

    private fun resolveWikimedia(track: OnlineTrack): AudioTarget {
        val direct = track.extra.directUrl
        if (!direct.startsWith("http")) throw IOException("维基共享资源没有可用直链")
        val ext = track.extra.ext.ifBlank { "ogg" }
        val quality = when (ext) {
            "flac", "wav", "aiff" -> "flac"
            "mp3" -> "320k"
            else -> "128k"
        }
        return AudioTarget(
            url = direct,
            ext = ext,
            bitrateKbps = when (quality) { "flac" -> 900; "320k" -> 320; else -> 128 },
            quality = quality,
            provider = "维基共享资源 · 直链"
        )
    }

    private fun resolveQQ(track: OnlineTrack, preferLossless: Boolean): AudioTarget {
        val mid = track.extra.songId.ifBlank { track.sourceId }
        val candidates = ArrayList<Triple<String, String, Int>>()
        if (preferLossless) candidates += Triple("F000$mid$mid.flac", "flac", 900)
        candidates += Triple("M800$mid$mid.mp3", "mp3", 320)
        candidates += Triple("M500$mid$mid.mp3", "mp3", 128)
        for ((filename, ext, bitrate) in candidates) {
            qqVkey(mid, filename)?.let { direct ->
                return AudioTarget(
                    url = direct,
                    ext = ext,
                    bitrateKbps = bitrate,
                    quality = qualityFrom(ext, bitrate),
                    provider = "QQ 音乐 · vkey 公开接口"
                )
            }
        }
        throw IOException("QQ 音乐：该曲目暂无可用的公开音频地址")
    }

    private fun qqVkey(mid: String, filename: String): String? {
        val req = JSONObject().put(
            "req_0",
            JSONObject()
                .put("module", "vkey.GetVkeyServer")
                .put("method", "CgiGetVkey")
                .put(
                    "param", JSONObject()
                        .put("guid", "10000")
                        .put("songmid", org.json.JSONArray().put(mid))
                        .put("songtype", org.json.JSONArray().put(0))
                        .put("uin", "0")
                        .put("loginflag", 1)
                        .put("platform", "20")
                        .put("filename", org.json.JSONArray().put(filename))
                )
        )
        val url = "https://u.y.qq.com/cgi-bin/musicu.fcg".toHttpUrlOrNull()!!.newBuilder()
            .addQueryParameter("format", "json")
            .addQueryParameter("data", req.toString())
            .build()
        try {
            val data = json(Request.Builder().url(url).headers(qqHeaders()).build())
                .optJSONObject("req_0")?.optJSONObject("data") ?: return null
            var purl = data.optJSONArray("midurlinfo")?.optJSONObject(0)?.optString("purl").orEmpty()
            if (purl.isNotBlank() && !purl.startsWith("http")) {
                val sip = data.optJSONArray("sip")?.optString(0).orEmpty().trimEnd('/')
                purl = "$sip/${purl.trimStart('/')}"
            }
            return purl.takeIf { it.startsWith("http") }
        } catch (_: Throwable) {
            return null
        }
    }

    private fun resolveKugou(track: OnlineTrack, preferLossless: Boolean): AudioTarget {
        // 搜索结果里版权歌曲往往带 SQ/HQ hash（无损/高品质），但 sourceId 是普通 hash。
        // 实测：SQ 无损档对版权歌曲几乎必然返回「需要付费」，而 HQ / 普通 128K 有时是
        // 公开发布的。因此「非无损优先」时跳过 SQ，直接试公开概率更高的档位 —— 这也让
        // 上层 downloadOnlineTrack 的 preferLossless=false 回落对酷狗真正生效（此前
        // 两次解析试的是同一组 hash，等于没回落）。
        val all = linkedMapOf(
            "SQ" to track.extra.sqHash,
            "HQ" to track.extra.hqHash,
            "" to track.sourceId
        ).filter { !it.value.isNullOrBlank() }
        val withoutSq = all.filterKeys { it != "SQ" }
        val candidates = if (preferLossless || withoutSq.isEmpty()) all else withoutSq
        var lastError = ""
        for ((tier, hash) in candidates) {
            try {
                val url = "http://m.kugou.com/app/i/getSongInfo.php".toHttpUrlOrNull()!!.newBuilder()
                    .addQueryParameter("cmd", "playInfo")
                    .addQueryParameter("hash", hash)
                    .build()
                val root = json(Request.Builder().url(url).header("Referer", "https://m.kugou.com/").build())
                val direct = root.optString("url")
                if (!direct.startsWith("http")) {
                    // 不透传平台返回的「需要付费 / 会员」文案：App 本身没有付费通道，
                    // 显示出来只会误导用户以为付费就能下。统一改为中性说明。
                    val raw = root.optString("error")
                    lastError = if (raw.contains("付费") || raw.contains("会员") ||
                        raw.contains("vip", true) || raw.contains("收费")) "" else raw
                    continue
                }
                val ext = normalizeExt(root.optString("extName").ifBlank { "mp3" })
                val bitrate = root.optInt("bitRate", 0)
                return AudioTarget(
                    url = direct,
                    ext = ext,
                    bitrateKbps = bitrate,
                    quality = when {
                        ext.equals("flac", true) || bitrate >= 900 -> "flac"
                        bitrate > 128 -> "320k"
                        else -> "128k"
                    },
                    sizeBytes = root.optLong("fileSize", 0L),
                    provider = "酷狗 · 移动端公开接口${if (tier.isNotBlank()) " · $tier" else ""}"
                )
            } catch (_: Throwable) {
                // 换下一个 hash 试
            }
        }
        throw IOException("酷狗音乐：${lastError.ifBlank { "该曲目暂无可用的公开音频地址" }}")
    }

    // ---------- HTTP ----------

    private fun commonHeaders(): okhttp3.Headers = okhttp3.Headers.Builder()
        .add("User-Agent", UA)
        .add("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
        .build()

    private fun neteaseHeaders(): okhttp3.Headers = commonHeaders().newBuilder()
        .add("Referer", "https://music.163.com/")
        .build()

    private fun qqHeaders(): okhttp3.Headers = commonHeaders().newBuilder()
        .add("Referer", "https://y.qq.com/")
        .build()

    private fun json(request: Request): JSONObject {
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            if (body.isBlank()) throw IOException("接口返回空内容")
            return JSONObject(body)
        }
    }

    /** 只验证外链可达，不读取整首歌。 */
    private fun reachable(url: String, headers: okhttp3.Headers): Boolean {
        val request = Request.Builder().url(url).headers(headers).header("Range", "bytes=0-0").build()
        return try {
            client.newCall(request).execute().use { response ->
                response.code in setOf(200, 206)
            }
        } catch (_: Throwable) {
            false
        }
    }

    companion object {
        private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
