package com.nasmusic.player.data

import android.content.Context
import com.nasmusic.player.core.EmbeddedMusicDlService
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * 服务返回的一条「已解析好直链」的曲目。字段与 /api/search 的 result 事件一一对应，
 * 不做任何改写：这是服务端 musicdl 已经验证过 with_valid_download_url 的结果。
 */
/** /api/sources 返回的音源平台，原样映射，不改写。 */
data class ServiceSource(
    val id: String,
    val label: String,
    val short: String,
    val default: Boolean
)

/** 地址测试结果：设置页据此显示明确状态，避免「填了地址没反应」。 */
data class ServiceCheck(
    val ok: Boolean,
    val url: String,
    val sources: List<ServiceSource> = emptyList(),
    val reason: String = ""
)

data class ServiceTrack(
    val token: String,
    val source: String,
    val sourceLabel: String,
    val songName: String,
    val singers: String,
    val album: String,
    val ext: String,
    val fileSize: String,
    val duration: String,
    val coverUrl: String,
    val hasLyric: Boolean,
    val lossless: Boolean
)

/**
 * 直接引用本机「声轨 / MusicDL-WebPlayer」的 Flask 服务地址，不做任何修改：
 * 搜索走 /api/search 的 SSE 流式结果，播放/下载走 /api/stream/<token> 代理，
 * 歌词/封面走 /api/lyric、/api/cover。APP 不自己解析任何平台直链。
 *
 * 默认地址就是该服务自带的 http://127.0.0.1:5000；手机/车机与电脑不是同一台设备时，
 * 只需把主机换成电脑的局域网 IP，端口与所有 API 路径保持原样。
 */
class MusicDlServiceApi(private val context: Context) {

    private val prefs = context.getSharedPreferences("nasmusic_web_search", Context.MODE_PRIVATE)

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            // 服务端单源 watchdog 为 35s，SSE 连接必须比它长
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    /** 歌词专用短超时：歌词只是个小 JSON，不必等 SSE 的长读超时。 */
    private val lyricClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    /** 地址探测专用：短超时快速失败，避免逐个候选拖慢启动。 */
    private val probeClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(1, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .build()
    }

    @Volatile
    private var probedUrl: String? = null

    /** P2-04：内嵌服务已就绪并回调过 onEmbeddedReady，后续 probe 不再用外部地址覆盖内嵌优先。 */
    @Volatile
    private var embeddedReadyNotified = false

    /** 当前正在读取的 SSE 搜索连接。新搜索/离开页面时必须取消，否则旧请求会继续占着服务端四路并发。 */
    @Volatile
    private var activeSearchCall: okhttp3.Call? = null

    fun cancelSearch() {
        activeSearchCall?.cancel()
        activeSearchCall = null
    }

    /** 用户手动设置优先；否则用自动探测结果；都不可用才回落到服务自带默认地址。 */
    val baseUrl: String
        get() {
            val manual = prefs.getString(KEY_BASE_URL, null)
            if (!manual.isNullOrBlank()) return manual.trim().trimEnd('/')
            return probedUrl ?: DEFAULT_BASE_URL
        }

    /**
     * 规范化用户输入：缺协议时补 http://、去掉尾斜杠，其它一律不改。
     * 用户常只填「192.168.1.10:5000」，缺协议会让 OkHttp 直接抛异常且界面无反馈。
     */
    fun normalizeUrl(value: String): String {
        var v = value.trim().trimEnd('/')
        if (v.isBlank()) return ""
        if (!v.contains("://")) v = "http://$v"
        return v
    }

    /** 清除手动地址，回到自动探测结果（点「自动探测」/「恢复默认」时用）。 */
    fun clearBaseUrl() {
        prefs.edit().remove(KEY_BASE_URL).apply()
        cachedSources = emptyList()
        sourcesAt = 0L
    }

    /** 自动探测到的地址，用于设置页展示「当前实际生效地址」。 */
    fun autoDetectedUrl(): String? = probedUrl

    /** 把一次测试拿到的音源列表写进短缓存，避免紧跟着的 sources() 再发一次请求。 */
    fun acceptSources(list: List<ServiceSource>) {
        if (list.isEmpty()) return
        cachedSources = list
        sourcesAt = System.currentTimeMillis()
    }

    /**
     * 测试指定地址能否连通：只请求 /api/sources，把结果变成可直接展示的状态与原因。
     * 应在 IO 线程调用。
     */
    fun check(url: String): ServiceCheck {
        val base = normalizeUrl(url)
        if (base.isBlank()) return ServiceCheck(false, base, reason = "请先填写服务地址")
        if (!base.startsWith("http://", true) && !base.startsWith("https://", true)) {
            return ServiceCheck(false, base, reason = "地址需以 http:// 或 https:// 开头")
        }
        return try {
            val request = Request.Builder().url("$base/api/sources").build()
            probeClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    ServiceCheck(false, base, reason = "服务返回 HTTP ${resp.code}，请确认端口 5000 与 API 路径")
                } else {
                    val list = parseSources(resp.body?.string().orEmpty())
                    if (list.isEmpty()) ServiceCheck(false, base, reason = "服务有响应，但没有可用音源")
                    else ServiceCheck(true, base, list, "已连接 · 可用 ${list.size} 个音源")
                }
            }
        } catch (e: java.net.ConnectException) {
            ServiceCheck(false, base, reason = "连接被拒绝：电脑上的音乐服务可能没有启动")
        } catch (e: java.net.SocketTimeoutException) {
            ServiceCheck(false, base, reason = "连接超时：手机与电脑需在同一网络")
        } catch (e: java.net.UnknownHostException) {
            ServiceCheck(false, base, reason = "找不到主机：请检查 IP 地址是否正确")
        } catch (e: IllegalArgumentException) {
            ServiceCheck(false, base, reason = "地址格式不对，例如 http://192.168.1.10:5000")
        } catch (e: Exception) {
            ServiceCheck(
                false, base,
                reason = "连接失败：" + (e.message?.take(60)?.ifBlank { null } ?: e.javaClass.simpleName)
            )
        }
    }

    fun setBaseUrl(value: String) {
        val v = normalizeUrl(value)
        if (v.isBlank()) return
        prefs.edit().putString(KEY_BASE_URL, v).apply()
        cachedSources = emptyList()
        sourcesAt = 0L
    }

    @Volatile
    private var cachedSources: List<ServiceSource> = emptyList()

    @Volatile
    private var sourcesAt = 0L

    /** 服务端已解析好的音频代理地址，直接交给播放缓存 / 下载器。 */
    fun streamUrl(token: String): String =
        com.nasmusic.player.core.SearchSourceLyricAddress.streamUrl(baseUrl, token)
    fun coverUrl(token: String): String = "$baseUrl/api/cover/$token"
    /** 下载歌词地址 = 搜索下载音乐源当前生效的服务地址 + /api/lyric/<token>，与音乐同源。 */
    fun lyricUrl(token: String): String =
        com.nasmusic.player.core.SearchSourceLyricAddress.lyricUrl(baseUrl, token)

    /**
     * 从「搜索结果下载源」地址里取出 token：播放 /api/stream/<token>、下载源、
     * 封面 /api/cover/<token>、歌词 /api/lyric/<token> 共用同一个服务端注册表。
     * 也接受直接传入 token 本身，便于下载后的本地曲目按映射回查。
     */
    fun tokenOf(source: String): String =
        com.nasmusic.player.core.SearchSourceLyricAddress.tokenOf(source)

    /**
     * 与 Web 端 `fetch('/api/lyric/<token>')` 同一份 musicdl 已解析歌词。
     * 传入播放/下载/封面/歌词任意一种服务地址（或 token），按当前 baseUrl 重新拼装
     * /api/lyric/<token>，因此服务地址自动探测变化后「歌词原地址」会随之更新，
     * 不会再去请求旧主机上的失效地址。无歌词/服务不可用返回空串。应在 IO 线程调用。
     */
    fun lyricFor(source: String): String = lyricForToken(tokenOf(source))

    fun lyricForToken(token: String): String {
        if (token.isBlank()) return ""
        return runCatching {
            val request = Request.Builder().url(lyricUrl(token)).build()
            lyricClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching ""
                JSONObject(resp.body?.string().orEmpty()).optString("lyric").orEmpty()
            }
        }.getOrDefault("")
    }

    /**
     * P2-04：内嵌 Python 服务就绪时由 EmbeddedMusicDlService 回调（Application 单例线程，幂等）。
     *
     * probe() 首次搜索最多等 ready 10s，而 ready 线程轮询 60s；若 Python 冷启动 >10s，
     * probe 已缓存外部地址，之后即使 ready=true 也不会自动切回 127.0.0.1:5000。
     * 这里清理外部探测结果，使下次搜索重新优先内嵌服务；若用户手填了地址则绝不覆盖。
     */
    fun onEmbeddedReady() {
        if (!prefs.getString(KEY_BASE_URL, null).isNullOrBlank()) return
        embeddedReadyNotified = true
        probedUrl = null
        cachedSources = emptyList()
        sourcesAt = 0L
    }

    /**
     * 自动探测可连通的服务地址。服务只监听主机回环，APP 跑在模拟器 / 真机时
     * 默认的 127.0.0.1 会指向设备自己，导致「音源服务」永远 0 结果。
     * 依次尝试主机别名，命中后缓存；不改动桌面服务的任何文件。
     */
    fun probe(): String? {
        // 手动设置的地址最高优先：不破坏用户手填电脑地址能力。
        val manual = prefs.getString(KEY_BASE_URL, null)
        if (!manual.isNullOrBlank()) return null // 交给 check(baseUrl) 测手动地址

        // 内嵌 Python 服务优先：首次搜索等 ready 标志最多 10s（冷启动 Python 需几秒），
        // 一旦就绪且 /api/sources 有返回，就固定用 127.0.0.1:5000，手机不连电脑也能搜。
        // P2-04：若 ready 线程已回调 onEmbeddedReady（Python 冷启动 >10s），不再等待，直接优先内嵌。
        if (!embeddedReadyNotified) {
            val embedDeadline = System.currentTimeMillis() + 10_000L
            while (!EmbeddedMusicDlService.ready && System.currentTimeMillis() < embedDeadline) {
                try {
                    Thread.sleep(100L)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }
        if (EmbeddedMusicDlService.ready || embeddedReadyNotified) {
            val embedded = DEFAULT_BASE_URL
            val list = fetchSources(embedded)
            if (list.isNotEmpty()) {
                probedUrl = embedded
                cachedSources = list
                sourcesAt = System.currentTimeMillis()
                return embedded
            }
        }

        // 内嵌失败 → 原外部服务 fallback（主机别名）。
        // 若探测期间 onEmbeddedReady 回调置位，说明内嵌刚就绪，不再缓存外部结果，
        // 避免覆盖「下次搜索优先 127.0.0.1:5000」；此时 baseUrl 已回落为 DEFAULT_BASE_URL。
        for (candidate in CANDIDATE_URLS) {
            if (embeddedReadyNotified) break
            val list = fetchSources(candidate)
            if (list.isNotEmpty()) {
                if (embeddedReadyNotified) break
                probedUrl = candidate
                cachedSources = list
                sourcesAt = System.currentTimeMillis()
                return candidate
            }
        }
        return null
    }

    /** 原样读取服务 /api/sources，带短缓存：避免每次搜索都多一次往返拖慢反应速度。 */
    fun sources(): List<ServiceSource> {
        val cached = cachedSources
        if (cached.isNotEmpty() && System.currentTimeMillis() - sourcesAt < SOURCES_TTL_MS) return cached
        val list = fetchSources(baseUrl)
        if (list.isNotEmpty()) {
            cachedSources = list
            sourcesAt = System.currentTimeMillis()
            return list
        }
        // 失败时用旧缓存兜底，服务短暂不可用时不用每次都重试。
        return cached
    }

    private fun fetchSources(base: String): List<ServiceSource> = runCatching {
        val request = Request.Builder().url("$base/api/sources").build()
        probeClient.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching emptyList()
            parseSources(resp.body?.string().orEmpty())
        }
    }.getOrDefault(emptyList())

    private fun parseSources(body: String): List<ServiceSource> = runCatching {
        val arr = JSONArray(body)
        val out = ArrayList<ServiceSource>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id")
            if (id.isBlank()) continue
            out += ServiceSource(
                id = id,
                label = obj.optString("label").ifBlank { id },
                short = obj.optString("short").ifBlank { id },
                default = obj.optBoolean("default")
            )
        }
        out
    }.getOrDefault(emptyList())

    /**
     * 当前启用的服务音源：默认把 /api/sources 返回的**全部**音源都加载进来。
     *
     * 桌面工程的 SUPPORTED_SOURCES 只有四个平台（咪咕 / 网易云 / 酷我 / QQ 音乐），
     * 但只把咪咕标了 default=True；APP 这里四个全开，/api/search 才会带上四路 sources
     * 并发返回，搜索结果和 /api/lyric/<token> 的歌词都覆盖全部音源。
     * 用户之后可自行关闭某一路（迁移只做一次，不会把选择强行加回来）。
     */
    fun selectedSourceIds(): List<String> {
        val available = sources()
        if (available.isEmpty()) return emptyList()
        val ids = available.map { it.id }
        if (!prefs.getBoolean(KEY_SERVICE_SOURCES_ALL, false)) {
            prefs.edit()
                .putString(KEY_SERVICE_SOURCES, ids.joinToString(","))
                .putBoolean(KEY_SERVICE_SOURCES_ALL, true)
                .apply()
            return ids
        }
        val valid = ids.toSet()
        val saved = prefs.getString(KEY_SERVICE_SOURCES, null)
            ?.split(',')?.map { it.trim() }?.filter { it in valid }
        val chosen = if (saved == null) ids else saved
        return chosen.ifEmpty { listOf(ids.first()) }
    }

    fun setSelectedSourceIds(ids: List<String>) {
        val available = sources().map { it.id }.toSet()
        val chosen = ids.filter { it in available }.distinct()
        if (chosen.isEmpty()) return
        prefs.edit().putString(KEY_SERVICE_SOURCES, chosen.joinToString(",")).apply()
    }

    /**
     * 阻塞式读取 /api/search 的 SSE 流：每收到一条 result 就回调一次（曲目级渐进），
     * 与 Web 前端 EventSource 的 addRow 行为一致。调用方应在 IO 线程执行。
     *
     * 不引入 okhttp-sse 依赖，直接按 SSE 行协议解析，保证离线构建可用。
     */
    fun search(
        keyword: String,
        sourceIds: List<String>,
        onTrack: (ServiceTrack) -> Unit
    ) {
        if (sourceIds.isEmpty()) return
        // 重复搜索先掐掉上一次未结束的 SSE：服务端每源最长跑 35s，
        // 旧连接不断开就会和新搜索叠在一起抢同一台服务的并发，表现为「再搜一次明显变慢」。
        cancelSearch()
        val url = "$baseUrl/api/search?q=" + URLEncoder.encode(keyword, "UTF-8") +
            "&sources=" + sourceIds.joinToString(",") { URLEncoder.encode(it, "UTF-8") }
        val request = Request.Builder().url(url).build()
        val call = client.newCall(request)
        activeSearchCall = call
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) return
                val source = resp.body?.source() ?: return
                var event = ""
                // 取消后立即退出读取循环，避免旧的渐进结果继续回调到新搜索的 UI。
                while (!call.isCanceled()) {
                    val line = source.readUtf8Line() ?: break
                    when {
                        line.startsWith("event:") -> event = line.removePrefix("event:").trim()
                        line.startsWith("data:") -> {
                            if (event != "result") continue
                            val data = line.removePrefix("data:").trim()
                            runCatching { onTrack(parseTrack(JSONObject(data))) }
                        }
                        line.isBlank() -> event = ""
                    }
                }
            }
        } finally {
            if (activeSearchCall === call) activeSearchCall = null
        }
    }

    private fun parseTrack(o: JSONObject): ServiceTrack = ServiceTrack(
        token = o.optString("token"),
        source = o.optString("source"),
        sourceLabel = o.optString("source_label"),
        songName = o.optString("song_name").ifBlank { "未知曲目" },
        singers = o.optString("singers").ifBlank { "未知艺人" },
        album = o.optString("album").takeUnless { it.equals("NULL", true) }.orEmpty(),
        ext = o.optString("ext").ifBlank { "mp3" },
        fileSize = o.optString("file_size"),
        duration = o.optString("duration"),
        coverUrl = o.optString("cover_url"),
        hasLyric = o.optBoolean("has_lyric"),
        lossless = o.optBoolean("lossless")
    )

    private companion object {
        const val KEY_BASE_URL = "musicdl_base_url"
        const val KEY_SERVICE_SOURCES = "musicdl_service_sources"
        const val KEY_SERVICE_SOURCES_ALL = "musicdl_service_sources_all_v384"
        const val SOURCES_TTL_MS = 5 * 60 * 1000L
        const val DEFAULT_BASE_URL = "http://127.0.0.1:5000"
        // 标准 Android 模拟器把 10.0.2.2 映射到主机 127.0.0.1；10.0.3.2 是 Genymotion。
        // 服务端口 5000 与所有 API 路径保持原样，只换主机别名。
        val CANDIDATE_URLS = listOf(
            "http://10.0.2.2:5000",
            DEFAULT_BASE_URL,
            "http://10.0.3.2:5000"
        )
    }
}
