package com.nasmusic.player.data

import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import com.nasmusic.player.core.LibraryFilterState
import com.nasmusic.player.core.Pinyin
import com.nasmusic.player.core.SettingsStore
import com.nasmusic.player.core.Song
import com.nasmusic.player.core.SourceType
import com.nasmusic.player.core.isAllowedBy
import com.nasmusic.player.core.isAudioFile
import com.nasmusic.player.core.isExcludedFolder
import com.nasmusic.player.core.libraryFilter
import com.nasmusic.player.core.mimeForName
import com.nasmusic.player.data.db.SongDao
import com.nasmusic.player.data.db.SongEntity
import com.nasmusic.player.data.db.toEntity
import com.nasmusic.player.data.db.toSong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * 本地音乐库：MediaStore 查询 + Room 缓存。
 * 所有对外 Flow 统一叠加「时长阈值 + 排除文件夹」过滤，扫描时同步下推，保证库内数据即时一致。
 */
class MusicRepository(
    private val context: Context,
    private val dao: SongDao,
    private val settings: SettingsStore
) {

    private val resolver get() = context.contentResolver

    /**
     * 在线搜索结果的临时曲目表：解析出的直链只存在于内存，不写数据库。
     * 播放控制器按 mediaId 回查歌曲时，这里作为数据库之外的补充来源。
     */
    private val ephemeralSongs = java.util.concurrent.ConcurrentHashMap<String, Song>()

    /**
     * 最近由「下载完成」直接登记的曲目：id -> 登记时间。
     * MediaStore 把新文件标记为 IS_MUSIC 有短暂延迟，这段时间里 scanLocal()
     * 的 deleteStaleLocalMedia 会把刚登记的条目误判成「已删除」清掉，
     * 表现就是列表闪一下又消失、必须再手动刷新一次。这里给它们一个保护窗口。
     */
    private val recentDownloads = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun rememberEphemeral(song: Song) {
        ephemeralSongs[song.id] = song
        if (ephemeralSongs.size > 200) {
            ephemeralSongs.keys.take(ephemeralSongs.size - 200).forEach { ephemeralSongs.remove(it) }
        }
    }

    private val filterFlow: Flow<LibraryFilterState> = settings.settings
        .map { it.libraryFilter() }
        .distinctUntilChanged()

    // 时长阈值由 SQL 的 allFiltered 承担；文件夹排除规则仍需归一化后在内存判定。
    // filterFlow 变化时用 flatMapLatest 换掉旧的查询流，避免残留旧条件的发射。
    private val rowsFlow: Flow<List<SongEntity>> =
        filterFlow.map { it.minDurationSec.coerceAtLeast(0) * 1000L }
            .distinctUntilChanged()
            .flatMapLatest { dao.allFiltered(it) }

    val allSongs: Flow<List<Song>> = combine(rowsFlow, filterFlow) { rows, filter ->
        rows.map { it.toSong() }.filter { it.isAllowedBy(filter) }
    }

    val favorites: Flow<List<Song>> = allSongs.map { list -> list.filter { it.isFavorite } }
    val albums: Flow<List<String>> = allSongs.map { list ->
        list.map { it.album }.filter { it.isNotBlank() }.distinct().sortedBy { it.lowercase(Locale.ROOT) }
    }
    val artists: Flow<List<String>> = allSongs.map { list ->
        list.map { it.artist }.filter { it.isNotBlank() }.distinct().sortedBy { it.lowercase(Locale.ROOT) }
    }
    val folders: Flow<List<String>> = allSongs.map { list ->
        list.map { it.folder }.filter { it.isNotBlank() }.distinct().sortedBy { it.lowercase(Locale.ROOT) }
    }
    val count: Flow<Int> = allSongs.map { it.size }

    fun search(query: String): Flow<List<Song>> = allSongs.map { list ->
        val q = query.trim()
        if (q.isBlank()) emptyList()
        else {
            // 字母查询走拼音匹配：全拼 / 首字母都能命中中文歌名与歌手。
            // query 含中文时仍走原文匹配，Pinyin.matches 内部会跳过非拉丁输入。
            val lq = q.lowercase(java.util.Locale.ROOT).replace(" ", "")
            val isLatin = lq.all { it in 'a'..'z' || it in '0'..'9' }
            list.filter { s ->
                s.title.contains(q, true) || s.artist.contains(q, true) ||
                    s.album.contains(q, true) || s.folder.contains(q, true) ||
                    s.uri.contains(q, true) ||
                    (isLatin && (
                        Pinyin.matches(s.title, lq) || Pinyin.matches(s.artist, lq) ||
                            Pinyin.matches(s.album, lq)
                        ))
            }
        }
    }

    fun bySource(type: SourceType): Flow<List<Song>> =
        allSongs.map { list -> list.filter { it.sourceType == type } }

    fun byAlbum(album: String): Flow<List<Song>> = allSongs.map { list -> list.filter { it.album == album } }
    fun byArtist(artist: String): Flow<List<Song>> = allSongs.map { list -> list.filter { it.artist == artist } }
    fun byFolder(folder: String): Flow<List<Song>> = allSongs.map { list -> list.filter { it.folder == folder } }

    suspend fun getById(id: String): Song? = withContext(Dispatchers.IO) {
        val row = dao.byId(id)
        if (row != null) {
            return@withContext row.toSong().takeIf { it.isAllowedBy(settings.snapshot().libraryFilter()) }
        }
        // 在线搜索结果不在数据库里；播放时按内存登记项回查，保证通知栏/播放页有标题封面。
        ephemeralSongs[id]
    }

    suspend fun getByIds(ids: List<String>): List<Song> = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext emptyList()
        val filter = settings.snapshot().libraryFilter()
        // 分批查询：一次性把上千个 id 塞进 IN (:ids) 会超过 SQLite 变量上限
        // （旧设备为 999），导致播放记忆恢复整段失败。按 500 一批后合并再按原顺序映射。
        val map = HashMap<String, SongEntity>()
        for (batch in ids.chunked(500)) {
            dao.byIds(batch).forEach { map[it.id] = it }
        }
        ids.mapNotNull { map[it]?.toSong()?.takeIf { song -> song.isAllowedBy(filter) } }
    }

    suspend fun setFavorite(id: String, favorite: Boolean) =
        withContext(Dispatchers.IO) { dao.setFavorite(id, favorite) }

    /**
     * 原子取反收藏，返回取反后的状态。
     *
     * 以数据库当前值为基准，而不是 UI 传进来的 Song 快照：列表/播放页里的 Song 可能是
     * 几秒前读出来的旧对象，连续点两次会算成同一个目标值（收藏→收藏），表现就是"点了没反应"。
     */
    suspend fun toggleFavorite(id: String): Boolean = withContext(Dispatchers.IO) {
        val next = !(dao.byId(id)?.isFavorite ?: false)
        dao.setFavorite(id, next)
        next
    }

    suspend fun updateTags(id: String, title: String, artist: String, album: String) =
        withContext(Dispatchers.IO) { dao.updateTags(id, title, artist, album) }

    suspend fun setLyricsUri(id: String, uri: String?) =
        withContext(Dispatchers.IO) { dao.setLyricsUri(id, uri) }

    suspend fun setArtworkUri(id: String, uri: String?) =
        withContext(Dispatchers.IO) { dao.setArtworkUri(id, uri) }

    suspend fun clearDownloadedLyrics() =
        withContext(Dispatchers.IO) { dao.clearDownloadedLyrics() }

    suspend fun saveSongs(songs: List<Song>) =
        withContext(Dispatchers.IO) { dao.upsert(songs.map { it.toEntity() }) }

    /**
     * 下载完成后立刻把文件登记进曲库，让音乐列表在下载的同一瞬间刷新。
     *
     * 以前只调用 scanLocal()，而 MediaStore 对新写入文件的 IS_MUSIC 标记有延迟，
     * 经常要用户再点一次「重新扫描」才出现；用 SAF 选中的自定义目录更是完全
     * 不进 MediaStore。这里直接拿下载器返回的真实 URI 建索引：
     * - MediaStore 音频 URI → id 与 scanLocal() 完全一致（local:<mediaId>），后续扫描幂等覆盖；
     * - SAF document URI → doc:<uri>，与 scanFolder() 的口径一致。
     * 元数据用下载时已知的信息填好，随后的延迟扫描只负责补齐系统读出的时长/专辑封面。
     */
    suspend fun registerDownload(
        uri: Uri,
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
        mimeType: String,
        folder: String
    ): Song = withContext(Dispatchers.IO) {
        val text = uri.toString()
        val isMediaStore = text.startsWith(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI.toString())
        val id = if (isMediaStore) "local:${ContentUris.parseId(uri)}" else "doc:$text"
        var resolvedFolder = folder
        var artwork: String? = null
        var size = 0L
        var systemDuration = 0L
        if (isMediaStore) {
            val projection = mutableListOf(
                MediaStore.Audio.Media.SIZE,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.ALBUM_ID
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                projection += MediaStore.Audio.Media.RELATIVE_PATH
            }
            runCatching {
                resolver.query(uri, projection.toTypedArray(), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        size = c.lng(MediaStore.Audio.Media.SIZE)
                        systemDuration = c.lng(MediaStore.Audio.Media.DURATION)
                        val albumId = c.lng(MediaStore.Audio.Media.ALBUM_ID)
                        if (albumId > 0) {
                            artwork = ContentUris.withAppendedId(
                                Uri.parse("content://media/external/audio/albumart"), albumId
                            ).toString()
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            c.str(MediaStore.Audio.Media.RELATIVE_PATH)
                                .takeIf { it.isNotBlank() }?.let { resolvedFolder = it.trimEnd('/') }
                        }
                    }
                }
            }
        } else {
            size = runCatching {
                resolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) c.lng(android.provider.OpenableColumns.SIZE) else 0L }
            }.getOrDefault(0L) ?: 0L
        }
        val entity = SongEntity(
            id = id,
            title = title,
            uri = text,
            artist = artist,
            album = album,
            durationMs = if (systemDuration > 0) systemDuration else durationMs,
            sourceType = SourceType.LOCAL.name,
            folder = resolvedFolder,
            artworkUri = artwork,
            sizeBytes = size,
            lastModified = System.currentTimeMillis(),
            mimeType = mimeType
        )
        dao.upsert(listOf(entity))
        recentDownloads[id] = System.currentTimeMillis()
        entity.toSong()
    }

    /** 保护窗口内的下载条目：既不被 stale 清理误删，也不会无限期保留失效记录。 */
    private fun protectedIds(): List<String> {
        val now = System.currentTimeMillis()
        val iterator = recentDownloads.entries.iterator()
        while (iterator.hasNext()) {
            if (now - iterator.next().value > RECENT_DOWNLOAD_KEEP_MS) iterator.remove()
        }
        return recentDownloads.keys.toList()
    }

    /** 按当前规则立即清库（只删本应用索引，不动磁盘文件），返回移除数量。 */
    suspend fun purgeFiltered(): Int = withContext(Dispatchers.IO) {
        val filter = settings.snapshot().libraryFilter()
        val ids = dao.allEntities().filterNot { it.toSong().isAllowedBy(filter) }.map { it.id }
        // SQLite 变量上限在旧设备仅 999，整库 id 必须分批删除
        ids.chunked(500).forEach { dao.deleteByIds(it) }
        ids.size
    }

    /**
     * 删除本地歌曲：先从 MediaStore 删除真实文件，再从本应用索引移除。
     * 仅接受本地 content:// 音频 URI；网络曲目与 SAF 授权目录不在此列。
     * @return 是否成功删除了磁盘文件
     */
    suspend fun deleteLocalSong(song: Song): Boolean = withContext(Dispatchers.IO) {
        if (song.sourceType != com.nasmusic.player.core.SourceType.LOCAL) return@withContext false
        val uri = runCatching { android.net.Uri.parse(song.uri) }.getOrNull()
            ?: return@withContext false
        if (uri.scheme != "content" ||
            !uri.toString().startsWith(android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI.toString())
        ) return@withContext false
        // Android 10+ 系统可能把文件移入回收站，deleted 仍 > 0，属正常
        val deleted = runCatching { resolver.delete(uri, null, null) }.getOrDefault(0)
        if (deleted > 0) dao.deleteByIds(listOf(song.id))
        deleted > 0
    }

    /** 仅从本应用索引移除（系统已删除真实文件时用）。 */
    suspend fun removeFromIndex(songId: String) = withContext(Dispatchers.IO) {
        dao.deleteByIds(listOf(songId))
    }

    /** 排除某个文件夹时，把该文件夹（含子目录）下的歌曲从索引中删除。 */
    suspend fun deleteFolder(folder: String): Int = withContext(Dispatchers.IO) {
        val filter = settings.snapshot().libraryFilter()
        val rules = setOf(folder)
        val ids = dao.allEntities()
            .filter { isExcludedFolder(it.folder, rules, filter.matchMode) }
            .map { it.id }
        ids.chunked(500).forEach { dao.deleteByIds(it) }
        ids.size
    }

    /**
     * 合并「同一物理文件」产生的重复曲库记录。
     *
     * 下载到 SAF 目录的文件会被登记成 doc:<saf uri>，系统 MediaStore 又可能把同一个文件
     * 索引成 local:<mediaId>，于是列表里出现两首同名歌（一条有封面、一条没有）。
     * 按「标题 + 文件夹」（size 都有效时还须相等）判定同源，保留信息最全的一条，
     * 并把另一条的封面/歌词/收藏位合过来，再删除重复 id。仅作用于本地曲目。
     *
     * @return 合并掉的记录数
     */
    suspend fun mergeDuplicateLocalFiles(): Int = withContext(Dispatchers.IO) {
        val locals = dao.allEntities().filter { it.sourceType == SourceType.LOCAL.name }
        val groups = LinkedHashMap<String, MutableList<SongEntity>>()
        for (e in locals) {
            val key = com.nasmusic.player.core.LocalSongIdentity.key(e.title, e.folder)
            val bucket = groups.getOrPut(key) { ArrayList() }
            // 组内再按 size 过滤：两边 size 都有效且不等时视为不同文件，另立一组。
            val conflicting = bucket.firstOrNull { other ->
                e.sizeBytes > 0 && other.sizeBytes > 0 && e.sizeBytes != other.sizeBytes
            }
            if (conflicting == null) bucket += e
        }
        var removed = 0
        for (bucket in groups.values) {
            if (bucket.size < 2) continue
            // 选信息最全的一条作为保留项
            val keeper = bucket.maxWithOrNull(
                compareBy<SongEntity> { it.artworkUri.isNullOrBlank().not() }
                    .thenBy { it.durationMs > 0 }
                    .thenBy { it.isFavorite }
                    .thenBy { it.lyricsUri.isNullOrBlank().not() }
            ) ?: continue
            var merged = keeper
            val toDelete = ArrayList<String>()
            for (other in bucket) {
                if (other.id == keeper.id) continue
                merged = merged.copy(
                    artworkUri = merged.artworkUri ?: other.artworkUri,
                    lyricsUri = merged.lyricsUri ?: other.lyricsUri,
                    durationMs = if (merged.durationMs > 0) merged.durationMs else other.durationMs,
                    sizeBytes = if (merged.sizeBytes > 0) merged.sizeBytes else other.sizeBytes,
                    isFavorite = merged.isFavorite || other.isFavorite
                )
                toDelete += other.id
            }
            dao.upsert(listOf(merged))
            toDelete.chunked(500).forEach { dao.deleteByIds(it) }
            removed += toDelete.size
        }
        removed
    }

    /** 通过 MediaStore 全量刷新本地索引；不直接遍历 /storage/emulated/0。 */
    suspend fun scanLocal(): Int = withContext(Dispatchers.IO) {
        val filter = settings.snapshot().libraryFilter()
        val thresholdMs = filter.minDurationSec.coerceAtLeast(0) * 1000L
        val projection = mutableListOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DATE_MODIFIED
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            projection += MediaStore.Audio.Media.RELATIVE_PATH
        } else {
            @Suppress("DEPRECATION")
            projection += MediaStore.Audio.Media.DATA
        }

        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"
        val found = mutableListOf<SongEntity>()
        resolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection.toTypedArray(),
            selection,
            null,
            null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.str(MediaStore.Audio.Media.DISPLAY_NAME)
                val mime = cursor.str(MediaStore.Audio.Media.MIME_TYPE)
                if (!isAudioFile(name) && !mime.startsWith("audio/")) continue

                val duration = cursor.lng(MediaStore.Audio.Media.DURATION)
                val relative = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.str(MediaStore.Audio.Media.RELATIVE_PATH)
                } else {
                    @Suppress("DEPRECATION")
                    cursor.str(MediaStore.Audio.Media.DATA).substringBeforeLast('/', "")
                }
                if (thresholdMs > 0 && duration > 0 && duration < thresholdMs) continue
                if (isExcludedFolder(relative, filter.excludedFolders, filter.matchMode)) continue

                val mediaId = cursor.lng(MediaStore.Audio.Media._ID)
                val albumId = cursor.lng(MediaStore.Audio.Media.ALBUM_ID)
                val art = if (albumId > 0) {
                    ContentUris.withAppendedId(
                        Uri.parse("content://media/external/audio/albumart"), albumId
                    ).toString()
                } else null

                found += SongEntity(
                    id = "local:$mediaId",
                    title = cursor.str(MediaStore.Audio.Media.TITLE)
                        .ifBlank { name.substringBeforeLast('.', name) },
                    uri = ContentUris.withAppendedId(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, mediaId
                    ).toString(),
                    artist = cursor.str(MediaStore.Audio.Media.ARTIST).cleanUnknown(),
                    album = cursor.str(MediaStore.Audio.Media.ALBUM).cleanUnknown(),
                    durationMs = duration,
                    sourceType = SourceType.LOCAL.name,
                    folder = relative.trimEnd('/'),
                    artworkUri = art,
                    sizeBytes = cursor.lng(MediaStore.Audio.Media.SIZE),
                    lastModified = cursor.lng(MediaStore.Audio.Media.DATE_MODIFIED) * 1000L,
                    mimeType = mime.ifBlank { mimeForName(name) }
                )
            }
        }

        // 无结果时（例如权限被拒绝）保留已有索引，避免误清空音乐库
        if (found.isNotEmpty()) {
            // 未变化的曲目不重写 Room：几千首歌全量 REPLACE 会让「刷新」卡顿
            val existing = dao.allEntities().associateBy { it.id }
            val changed = found.filter { new ->
                val old = existing[new.id]
                old == null || old.lastModified != new.lastModified ||
                    old.sizeBytes != new.sizeBytes || old.title != new.title ||
                    old.artist != new.artist || old.album != new.album
            }
            if (changed.isNotEmpty()) dao.upsert(changed)
            // 仅清理由 MediaStore 建立、但设备上已删除的记录；不影响手动添加的文件夹曲目。
            // 注意：deleteStaleLocalMedia 的 SQL 是 id NOT IN(:ids)，传进去的是「要保留的集合」。
            // 必须先把保留集算完整、再按 id IN 删除过期项，绝不能把保留集分批——
            // 分批会让每一批都把其它批的曲目当成 NOT IN 而删掉（>500 首时曲库被清空）。
            val keep = (found.map { it.id } + protectedIds()).toHashSet()
            val stale = existing.keys.filter { it !in keep && it.startsWith("content://media/external/audio/media/") }
            stale.chunked(500).forEach { dao.deleteByIds(it) }
        }
        purgeFiltered()
        found.size
    }

    /** 用户手动添加的音乐文件夹（SAF 目录树），兼容分区存储。 */
    suspend fun scanFolder(treeUri: Uri): Int = withContext(Dispatchers.IO) {
        val filter = settings.snapshot().libraryFilter()
        val thresholdMs = filter.minDurationSec.coerceAtLeast(0) * 1000L
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return@withContext 0
        val folderName = root.name ?: "手动添加的文件夹"
        val found = mutableListOf<SongEntity>()

        fun walk(dir: DocumentFile) {
            for (file in dir.listFiles()) {
                if (file.isDirectory) {
                    walk(file)
                } else {
                    val name = file.name ?: continue
                    if (!isAudioFile(name) || isExcludedFolder(folderName, filter.excludedFolders, filter.matchMode)) continue
                    val uri = file.uri.toString()
                    val durationMs = if (thresholdMs > 0) {
                        runCatching {
                            val reader = ContentRandomReader(context, file.uri)
                            try { TagReader.read(reader).durationMs } finally { reader.close() }
                        }.getOrDefault(0L)
                    } else 0L
                    if (thresholdMs > 0 && durationMs > 0 && durationMs < thresholdMs) continue
                    found += SongEntity(
                        id = "doc:$uri",
                        title = name.substringBeforeLast('.', name),
                        uri = uri,
                        artist = "未知歌手",
                        album = folderName,
                        durationMs = durationMs,
                        sourceType = SourceType.LOCAL.name,
                        folder = folderName,
                        sizeBytes = file.length(),
                        lastModified = file.lastModified(),
                        mimeType = file.type?.takeIf { it.startsWith("audio/") } ?: mimeForName(name)
                    )
                }
            }
        }
        walk(root)
        if (found.isNotEmpty()) {
            dao.upsert(found)
            // 按文件夹限定清理范围：只删除当前文件夹内已失效的条目，
            // 否则添加第二个文件夹会把第一个文件夹导入的歌曲一起删掉。
            // 同 scanLocal：先算完整保留集再按 id IN 分批删除，切勿分批传 NOT IN。
            val keep = (found.map { it.id } + protectedIds()).toHashSet()
            val existingInFolder = dao.allEntities().filter {
                it.sourceType == SourceType.LOCAL.name && it.folder == folderName
            }
            val stale = existingInFolder.map { it.id }.filter { it !in keep && it.startsWith("doc:") }
            stale.chunked(500).forEach { dao.deleteByIds(it) }
        }
        purgeFiltered()
        found.size
    }

    private fun Cursor.str(column: String, default: String = ""): String {
        val i = getColumnIndex(column)
        return if (i >= 0 && !isNull(i)) getString(i) ?: default else default
    }

    private fun Cursor.lng(column: String, default: Long = 0L): Long {
        val i = getColumnIndex(column)
        return if (i >= 0 && !isNull(i)) getLong(i) else default
    }

    private fun String.cleanUnknown(): String =
        if (isBlank() || this == "<unknown>" || equals("unknown", true)) "" else this

    private companion object {
        /** 下载条目的保护窗口，覆盖 MediaStore 索引延迟即可，不宜过长。 */
        const val RECENT_DOWNLOAD_KEEP_MS = 2 * 60 * 1000L
    }
}
