package com.nasmusic.player.core

/**
 * 八大在线音乐源模型。
 *
 * 数据契约参考 MIT 项目 HRuiCcc/RuiC-MusicDock，但这里是 Android 原生实现：
 * 不依赖 Python 服务，不携带账号 Cookie，不绕过付费墙，只访问公开可访问的接口。
 */

enum class WebSourceKey(val key: String, val displayName: String, val shortName: String) {
    NETEASE("netease", "网易云音乐", "网易云"),
    KUWO("kuwo", "酷我音乐", "酷我"),
    FIVESING("5sing", "5sing 原创音乐", "5sing"),
    AUDIUS("audius", "Audius", "Audius"),
    CCMIXTER("ccmixter", "ccMixter", "ccMixter"),
    WIKIMEDIA("wikimedia", "维基共享资源", "Wikimedia"),
    QQ("qq", "QQ 音乐", "QQ"),
    KUGOU("kugou", "酷狗音乐", "酷狗");

    companion object {
        fun from(key: String): WebSourceKey? = entries.firstOrNull { it.key.equals(key, true) }
    }
}

data class WebSourceInfo(
    val key: WebSourceKey,
    val defaultEnabled: Boolean,
    val supportsLossless: Boolean,
    val note: String
)

val WEB_MUSIC_SOURCES: List<WebSourceInfo> = listOf(
    WebSourceInfo(WebSourceKey.NETEASE, true, true, "公开镜像 FLAC / 官方 320K"),
    WebSourceInfo(WebSourceKey.KUWO, true, false, "移动端公开接口，最高 320K"),
    WebSourceInfo(WebSourceKey.FIVESING, true, false, "原创 / 翻唱 / 伴奏"),
    WebSourceInfo(WebSourceKey.KUGOU, true, true, "搜索可用，最高无损"),
    WebSourceInfo(WebSourceKey.QQ, true, true, "搜索可用，未登录直链受限"),
    WebSourceInfo(WebSourceKey.AUDIUS, false, false, "免费独立音乐，公开 API"),
    WebSourceInfo(WebSourceKey.CCMIXTER, false, true, "CC 授权，含 FLAC 直链"),
    WebSourceInfo(WebSourceKey.WIKIMEDIA, false, true, "公有领域 / CC，含 FLAC/OGG")
)

val DEFAULT_WEB_SOURCE_KEYS: List<String> =
    WEB_MUSIC_SOURCES.filter { it.defaultEnabled }.map { it.key.key }

/** ccMixter 等音源搜索时即可拿到的直链文件。 */
data class OnlineAudioFile(
    val url: String,
    val ext: String,
    val sizeBytes: Long = 0L,
    val durationSec: Int = 0
)

/**
 * 解析直链所需的音源私有参数。只在内存里保存，不写入数据库、不回传第三方。
 */
data class OnlineTrackExtra(
    val songId: String = "",
    val songType: String = "",
    val hash: String = "",
    val sqHash: String = "",
    val hqHash: String = "",
    val albumMid: String = "",
    val directUrl: String = "",
    val ext: String = "",
    val bitrate: Int = 0,
    val files: List<OnlineAudioFile> = emptyList()
)

/** 统一后的在线搜索结果。uid 在一次搜索会话内唯一。 */
data class OnlineTrack(
    val uid: String,
    val source: WebSourceKey,
    val sourceId: String,
    val title: String,
    val artists: List<String>,
    val album: String = "",
    val durationSec: Int = 0,
    val coverUrl: String = "",
    val qualities: List<String> = listOf("unknown"),
    val extra: OnlineTrackExtra = OnlineTrackExtra()
) {
    val artistText: String get() = artists.joinToString(" / ").ifBlank { "未知艺术家" }
    val lossless: Boolean get() = qualities.any { it.equals("flac", true) }
    val maxQuality: String get() = qualities.maxByOrNull { qualityRank(it) } ?: "unknown"
    val maxQualityLabel: String get() = qualityLabel(maxQuality)
    /** 播放列表里使用的稳定 ID。 */
    val songId: String get() = "web:$uid"
}

/** 某个音源的搜索结果或失败原因；单源失败不影响其它源。 */
data class OnlineSourceOutcome(
    val source: WebSourceKey,
    val tracks: List<OnlineTrack> = emptyList(),
    val count: Int = tracks.size,
    val elapsedMs: Long = 0L,
    val error: String? = null
)

data class OnlineSearchBundle(
    val keyword: String = "",
    val outcomes: List<OnlineSourceOutcome> = emptyList(),
    val total: Int = outcomes.sumOf { it.count }
) {
    val errorSummary: List<String>
        get() = outcomes.mapNotNull { outcome ->
            outcome.error?.let { "${outcome.source.shortName}：$it" }
        }
}

/** 解析出来的真实音频地址。headers 仅用于下载，播放走默认 ExoPlayer 数据源。 */
data class AudioTarget(
    val url: String,
    val ext: String = "mp3",
    val bitrateKbps: Int = 0,
    val quality: String = "unknown",
    val sizeBytes: Long = 0L,
    val provider: String = "",
    val headers: Map<String, String> = emptyMap()
) {
    val isLossless: Boolean
        get() = quality.equals("flac", true) ||
            ext.lowercase() in setOf("flac", "wav", "aiff", "aif", "ape", "alac", "dsf", "dff")
}

private val LOSSLESS_EXTS = setOf("flac", "wav", "aiff", "aif", "ape", "alac", "dsf", "dff")

private val QUALITY_RANK = mapOf("flac" to 4, "320k" to 3, "192k" to 2, "128k" to 1, "unknown" to 0)

private val QUALITY_LABEL = mapOf(
    "flac" to "无损", "320k" to "320K", "192k" to "192K", "128k" to "128K", "unknown" to "未知"
)

fun qualityRank(value: String): Int = QUALITY_RANK[normalizeQuality(value)] ?: 0

fun qualityLabel(value: String): String = QUALITY_LABEL[normalizeQuality(value)] ?: "未知"

fun normalizeQuality(value: Any?): String {
    if (value == null) return "unknown"
    val text = value.toString().trim().lowercase()
    if (text.isBlank()) return "unknown"
    if (text in LOSSLESS_EXTS || text.contains("flac") || text.contains("lossless") || text.contains("无损")) return "flac"
    if (text in QUALITY_RANK) return text
    val digits = Regex("[^0-9]").replace(text, "")
    if (digits.length >= 4) {
        val rate = digits.toLongOrNull() ?: 0L
        if (rate >= 900_000) return "flac"
        if (rate >= 256_000) return "320k"
        if (rate >= 160_000) return "192k"
        if (rate > 0) return "128k"
    }
    val kbps = text.toIntOrNull() ?: 0
    return when {
        kbps >= 256 -> "320k"
        kbps >= 160 -> "192k"
        kbps > 0 -> "128k"
        else -> "unknown"
    }
}

fun qualityFrom(ext: String?, bitrateKbps: Int): String {
    val normalized = normalizeExt(ext)
    if (normalized in LOSSLESS_EXTS) return "flac"
    return when {
        bitrateKbps >= 256 -> "320k"
        bitrateKbps >= 160 -> "192k"
        bitrateKbps > 0 -> "128k"
        else -> "unknown"
    }
}

fun normalizeExt(ext: String?): String {
    val value = ext?.trim()?.lowercase()?.removePrefix(".").orEmpty()
    return when (value) {
        "", "jpeg", "jpg", "png", "webp", "gif" -> "mp3"
        "oga" -> "ogg"
        else -> value
    }
}

fun extFromMime(mime: String?): String {
    val text = mime?.lowercase().orEmpty()
    return when {
        text.contains("flac") -> "flac"
        text.contains("wav") || text.contains("wave") -> "wav"
        text.contains("aiff") -> "aiff"
        text.contains("ogg") || text.contains("opus") -> "ogg"
        text.contains("m4a") || text.contains("mp4") -> "m4a"
        else -> "mp3"
    }
}

fun mimeForExt(ext: String): String = when (normalizeExt(ext)) {
    "flac" -> "audio/flac"
    "wav" -> "audio/wav"
    "ogg" -> "audio/ogg"
    "m4a", "mp4", "aac" -> "audio/mp4"
    "ape" -> "audio/x-ape"
    else -> "audio/mpeg"
}
