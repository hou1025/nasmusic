package com.nasmusic.player.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import com.nasmusic.player.core.DownloadFolder
import com.nasmusic.player.core.SettingsStore
import java.io.File
import java.io.IOException
import java.io.OutputStream

/**
 * 下载写入目标的统一入口，在线搜索下载与网络音源下载共用：
 *
 * - 设置了「系统文件夹选择器」选中的目录树 URI → 用 SAF 在该目录（含设置里的子目录链）下创建文件；
 * - 否则 → MediaStore 公共 Music/&lt;设置子目录&gt;，即原有行为。
 *
 * 选择器的目录权限失效时自动回落到 MediaStore，不让下载整体失败。
 */
class DownloadSink(private val context: Context, private val settings: SettingsStore) {

    class Target(
        private val context: Context,
        val uri: Uri,
        private val saf: Boolean
    ) {
        fun output(): OutputStream = context.contentResolver.openOutputStream(uri)
            ?: throw IOException("无法写入下载文件")

        /** 让文件对其它应用可见：MediaStore 清 IS_PENDING，SAF 通知变更。 */
        fun publish() {
            if (!saf && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
                context.contentResolver.update(uri, values, null, null)
            } else {
                @Suppress("DEPRECATION")
                context.contentResolver.notifyChange(uri, null)
            }
        }

        /** 失败时删除半成品，不留下无法播放的残文件。 */
        fun discard() {
            if (saf) {
                runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
            } else {
                runCatching { context.contentResolver.delete(uri, null, null) }
            }
        }
    }

    suspend fun open(
        fileName: String,
        mime: String,
        title: String,
        artist: String,
        album: String,
        durationMs: Long
    ): Target {
        val state = settings.snapshot()
        val tree = state.downloadTreeUri
        if (tree.isNotBlank()) {
            val uri = runCatching { openSaf(tree, state.downloadFolder, fileName, mime) }.getOrNull()
            if (uri != null) return Target(context, uri, saf = true)
        }
        return Target(
            context,
            openMediaStore(state.downloadFolder, fileName, mime, title, artist, album, durationMs),
            saf = false
        )
    }

    /** 在选中的目录树下按设置里的相对路径逐级建子目录，再创建音频文件。 */
    private fun openSaf(treeUri: String, folder: String, fileName: String, mime: String): Uri {
        val root = DocumentFile.fromTreeUri(context, Uri.parse(treeUri))
            ?: throw IOException("选中的文件夹不可用")
        if (!root.canWrite()) throw IOException("选中的文件夹不可写")
        var dir = root
        // 默认 NasMusic 视为「直接存到所选文件夹」；只有用户另填子目录名才逐级创建。
        val sub = DownloadFolder.sanitize(folder)
        if (sub != DownloadFolder.DEFAULT) {
            for (seg in sub.split('/').filter { it.isNotBlank() }) {
                val existing = dir.findFile(seg)
                dir = if (existing != null && existing.isDirectory) {
                    existing
                } else {
                    dir.createDirectory(seg) ?: throw IOException("无法创建子目录 $seg")
                }
            }
        }
        // SAF 会依据 mime 自动补扩展名，displayName 传不含扩展名的主名避免重复后缀。
        val base = fileName.substringBeforeLast('.', fileName).ifBlank { fileName }
        return (dir.createFile(mime, base) ?: throw IOException("无法在选中文件夹创建文件")).uri
    }

    private fun openMediaStore(
        folder: String,
        fileName: String,
        mime: String,
        title: String,
        artist: String,
        album: String,
        durationMs: Long
    ): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Audio.Media.MIME_TYPE, mime)
            put(MediaStore.Audio.Media.TITLE, title)
            put(MediaStore.Audio.Media.ARTIST, artist)
            put(MediaStore.Audio.Media.ALBUM, album)
            if (durationMs > 0) put(MediaStore.Audio.Media.DURATION, durationMs)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Audio.Media.RELATIVE_PATH, DownloadFolder.relativePath(folder))
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            } else {
                @Suppress("DEPRECATION")
                put(MediaStore.Audio.Media.DATA, legacyFilePath(fileName, folder))
            }
        }
        return context.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("无法在音乐目录创建文件")
    }

    private fun legacyFilePath(fileName: String, folder: String): String {
        val root = DownloadFolder.legacyDir(folder)
        if (!root.exists()) root.mkdirs()
        return File(root, fileName).absolutePath
    }
}
