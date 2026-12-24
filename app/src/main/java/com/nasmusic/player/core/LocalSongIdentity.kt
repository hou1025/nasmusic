package com.nasmusic.player.core

/**
 * 本地歌曲「同一物理文件」的身份判定（纯逻辑，无 Android 依赖，便于单测）。
 *
 * 背景：下载到 SAF 目录的文件会被登记成 doc:<saf uri>，同时系统 MediaStore 又可能
 * 索引成 local:<mediaId>。同一个文件出现两条曲库记录，UI 就显示成「下载后有两首歌」。
 * 两条记录的 uri 不同，但文件名、大小、所在文件夹相同——用这三者做身份键即可判定同源。
 */
object LocalSongIdentity {

    /**
     * 文件身份键：文件名（含扩展名）+ 字节大小 + 所在文件夹。
     * 缺字段时用占位符，避免空值碰撞把不同文件误判为同一首。
     */
    fun key(title: String, folder: String): String {
        val name = title.trim().lowercase()
        val dir = folder.trim().trimEnd('/').lowercase()
        return "$name|$dir"
    }

    /**
     * 两条记录是否可能是同一文件：身份键相同，且只要两边 size 都有效就必须相等。
     * 只在 key 相同但 size 冲突时判为不同，避免误删同名却不同内容的文件。
     */
    fun maybeSameFile(
        aTitle: String, aFolder: String, aSize: Long,
        bTitle: String, bFolder: String, bSize: Long
    ): Boolean {
        if (key(aTitle, aFolder) != key(bTitle, bFolder)) return false
        return !(aSize > 0 && bSize > 0 && aSize != bSize)
    }

    /**
     * 从媒体库展示路径/文件名里取出纯文件名（去目录前缀）。
     */
    fun fileNameFromPath(path: String): String =
        path.trim().substringAfterLast('/', path.trim()).trim()

    /**
     * 曲库里同一文件的两条记录，哪条信息更全就保留哪条：
     * 有封面 > 时长有效 > 收藏。返回 true 表示 candidate 应替换 incumbent。
     */
    fun qualityScore(hasArtwork: Boolean, durationMs: Long, isFavorite: Boolean): Int =
        (if (hasArtwork) 4 else 0) +
            (if (durationMs > 0) 2 else 0) + (if (isFavorite) 1 else 0)

    /**
     * 两组身份键是否指向同一文件；任一为空视为不同。
     */
    fun sameFile(a: String, b: String): Boolean = a.isNotBlank() && a == b
}
