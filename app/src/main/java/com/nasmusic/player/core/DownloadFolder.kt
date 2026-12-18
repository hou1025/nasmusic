package com.nasmusic.player.core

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

    /** Android 9 及以下用 DATA 列落盘时的目录。 */
    @Suppress("DEPRECATION")
    fun legacyDir(folder: String): File =
        File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
            sanitize(folder)
        )
}
