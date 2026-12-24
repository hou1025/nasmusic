package com.nasmusic.player.core

import android.net.Uri
import android.os.Environment
import java.io.File

/**
 * 搜索 / 网络音源下载文件夹设置。
 *
 * 统一表达为公共「音乐」目录下的相对子路径，默认 NasMusic（与旧版本行为一致）。
 * MediaStore.Audio.Media 的 RELATIVE_PATH 必须落在 Music/ 下，因此不允许绝对路径，
 * 也不允许 .. 目录穿越；支持用 / 分隔多级子目录，例如「NasMusic/在线音乐」。
 */
object DownloadFolder {
    const val DEFAULT = "NasMusic"

    private val ILLEGAL = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")
    private const val MAX_SEGMENT = 40
    private const val MAX_SEGMENTS = 4

    /** 清洗用户输入：非法字符转空格、去掉首尾分隔符与点、剔除穿越段、限制层级与长度。 */
    fun sanitize(raw: String): String {
        val segments = raw.trim()
            .split('/', '\\')
            .map { it.replace(ILLEGAL, " ").trim().trim('.', ' ') }
            .filter { it.isNotBlank() && it != "." && it != ".." }
            .take(MAX_SEGMENTS)
            .map { it.take(MAX_SEGMENT) }
        return segments.joinToString("/").ifBlank { DEFAULT }
    }

    /** MediaStore.Audio.Media.RELATIVE_PATH 使用值。 */
    fun relativePath(folder: String): String = "${Environment.DIRECTORY_MUSIC}/${sanitize(folder)}"

    /** 供设置页展示的完整相对路径文本。 */
    fun displayPath(folder: String): String = relativePath(folder)

    /**
     * SAF 目录树 Uri 的可读路径，例如
     * content://com.android.externalstorage.documents/tree/primary%3AMusic
     * → 「内部存储/Music」。用于在设置页明确告诉用户选中的是哪个文件夹。
     */
    fun readableTreePath(treeUri: String): String {
        val decoded = runCatching { Uri.decode(treeUri) }.getOrDefault(treeUri)
        val docId = decoded.substringAfter("/tree/", "").substringBefore('/')
        if (docId.isBlank()) return "已选文件夹"
        val parts = docId.split(':', limit = 2)
        val volume = parts.getOrElse(0) { "" }
        val path = parts.getOrElse(1) { "" }.trim('/')
        val label = when {
            volume.equals("primary", true) -> "内部存储"
            volume.equals("home", true) -> "主目录"
            volume.isBlank() -> "已选文件夹"
            else -> "存储 $volume"
        }
        return if (path.isBlank()) label else "$label/$path"
    }

    /** 当前真正生效的下载位置（可读全路径），与 DownloadSink.open 的写入口径一致。 */
    fun effectivePath(folder: String, treeUri: String): String {
        if (treeUri.isBlank()) return "内部存储/${relativePath(folder)}"
        val base = readableTreePath(treeUri)
        val sub = sanitize(folder)
        // openSaf 把默认 NasMusic 视为「直接存到所选文件夹」，不额外套一层子目录
        return if (sub == DEFAULT) base else "$base/$sub"
    }

    /** Android 9 及以下用 DATA 列落盘时的目录。 */
    @Suppress("DEPRECATION")
    fun legacyDir(folder: String): File =
        File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
            sanitize(folder)
        )
}
