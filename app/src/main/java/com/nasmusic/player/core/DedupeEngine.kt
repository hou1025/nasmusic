package com.nasmusic.player.core

/**
 * 音乐去重 —— 判定引擎。
 *
 * 方法论移植自独立的 music-dedupe 项目（Python + ffmpeg 色度声学指纹），按本 APP 的
 * 现实约束重写「判定层」：Android 端没有 ffmpeg/numpy，且曲库混合了本地、SMB、WebDAV、
 * 飞牛与 Subsonic 在线音源 —— 网络音源根本没有可解码的本地文件字节，无法做声学指纹。
 *
 * 因此保留原项目的骨架，改用曲库已有的元数据做分层判定：
 *
 * | 原项目                         | 本 APP                                              |
 * |------------------------------|----------------------------------------------------|
 * | 文件 MD5                      | uri 相同 / 文件大小 + 时长 + 文件名一致            |
 * | 解码后 PCM MD5                | 文件大小 + 时长一致 / 编码参数一致且标题相近        |
 * | 色度声学指纹 + BER            | 规范化标题/歌手的 bigram 相似度 + 时长窗口          |
 * | 相似率 max(0, 1 - 2×BER)      | 相同口径的 0~1 置信度（无关歌曲不显示）            |
 * | 分级配对（时长窗 → 粗筛 → 细筛）| 时长排序 + 滑动窗口 + 分层判定                     |
 * | UnionFind 分组                | UnionFind 分组                                     |
 * | keeper：无损>码率>体积>时长>路径| 同款排序（mimeType/bitrate/sizeBytes/duration/uri）|
 *
 * 另外完整保留：配对按更宽的 ceiling 存储、调相似率下限只重新分组不重新分析；
 * 边分析边出结果；可随时停止；删除需人工确认（本 APP 只做「移出曲库」，不删文件）。
 */

/** 命中层级，从严格到宽松。 */
enum class DedupeLevel(val label: String) {
    /** 同一个文件：路径相同，或大小+时长+文件名完全一致。 */
    EXACT("完全相同的文件"),

    /** 同一音频流：只是标签/容器/来源不同。 */
    SAME_AUDIO("同一音频流"),

    /** 同一录音的不同版本：不同压制、不同码率、不同音源收录。 */
    SAME_RECORDING("同一录音")
}

/** 可调参数。threshold 即时生效（只重新分组），其余影响分析。 */
data class DedupeSettings(
    /** 相似率下限：低于它不显示。默认 56%，与原项目默认值一致。 */
    val threshold: Float = 0.56f,
    /** 配对存储下限：存得更宽，调 threshold 时无需重新分析。 */
    val ceiling: Float = 0.35f,
    /** 时长容差（比例）。 */
    val durationTolerance: Float = 0.06f,
    /** 时长容差（毫秒下限），短曲子不会被比例卡死。 */
    val durationFloorMs: Long = 6_000L
)

/** 一条待确认的重复关系；a/b 是 songs 列表下标。 */
data class DedupePair(
    val a: Int,
    val b: Int,
    val similarity: Float,
    val level: DedupeLevel,
    val reason: String
)

/** 组内的一首歌。 */
data class DuplicateItem(
    val song: Song,
    /** 0~1，相对保留项（或组内最相近成员）的相似率。 */
    val similarity: Float,
    val level: DedupeLevel,
    val reason: String,
    val isKeeper: Boolean,
    /** 与保留项是否有直接配对（false = 通过组内其它歌串起来的）。 */
    val direct: Boolean
)

/** 一个重复分组，items[0] 恒为推荐保留项。 */
data class DuplicateGroup(
    val id: String,
    val items: List<DuplicateItem>,
    /** 清理掉非保留项可释放的字节数。 */
    val wastedBytes: Long
)

data class DedupeProgress(
    val running: Boolean = false,
    /** idle / analyzing / matching / done / cancelled / error */
    val phase: String = "idle",
    val done: Int = 0,
    val total: Int = 0,
    val message: String = "",
    val pairsFound: Int = 0
)

object DedupeEngine {

    private val LOSSLESS_TOKENS = listOf(
        "flac", "wav", "ape", "alac", "aiff", "aif", "dsf", "dff", "wv", "pcm", "dsd", "tta"
    )

    /** 音质分：数值越大音质越好。无损格式权重最高，其次码率（缺失时用体积/时长估算），再叠加采样率。 */
    fun qualityScore(song: Song): Float {
        val kbps = when {
            song.bitrate > 0 -> song.bitrate / 1000f
            song.sizeBytes > 0 && song.durationMs > 0 ->
                (song.sizeBytes * 8f / 1000f) / (song.durationMs / 1000f)
            else -> 0f
        }
        return (if (isLossless(song)) 1000f else 0f) + kbps + song.sampleRate / 1000f * 0.1f
    }

    /** 可读的音质标签：格式 + 无损 / 码率 + HiRes，供去重结果逐首展示与删除清单核对。 */
    fun qualityLabel(song: Song): String {
        val ext = song.uri.substringAfterLast('.', "").lowercase()
        val mime = song.mimeType.substringAfterLast('/', "").lowercase()
        val fmt = when {
            ext.isNotBlank() -> ext.uppercase()
            mime.isNotBlank() -> mime.uppercase()
            else -> "音频"
        }
        val kbps = when {
            song.bitrate > 0 -> song.bitrate / 1000
            song.sizeBytes > 0 && song.durationMs > 0 ->
                ((song.sizeBytes * 8f / 1000f) / (song.durationMs / 1000f)).toInt()
            else -> 0
        }
        return buildString {
            append(fmt)
            when {
                isLossless(song) -> append(" · 无损")
                kbps > 0 -> append(" · ${kbps}k")
            }
            when {
                song.sampleRate >= 96_000 -> append(" · HiRes")
                song.sampleRate >= 48_000 -> append(" · ${song.sampleRate / 1000}kHz")
            }
        }
    }

    /** 版本/音质噪音词：规范化时从标题里剔除，避免「同一首歌」被判成不同。 */
    private val NOISE_TOKENS = listOf(
        "remastered", "remaster", "live", "explicit", "clean", "version", "radio edit",
        "instrumental", "karaoke", "acoustic", "demo", "bonus", "deluxe", "mono", "stereo",
        "320k", "192k", "128k", "flac", "mp3", "无损", "母带", "发烧", "高清", "现场版",
        "伴奏", "原版", "remix", "cover", "edit", "mix", "hq", "sq", "hd"
    )

    private val EXT_RE = Regex(
        "\\.(mp3|flac|m4a|aac|wav|ogg|oga|opus|wma|ape|alac|aiff|aif|dsf|dff|wv|mp4)$"
    )
    private val PAREN_RE = Regex("\\([^)]*\\)|\\[[^]]*\\]|（[^）]*）|【[^】]*】|\\{[^}]*\\}")
    private val FEAT_RE = Regex("\\s*(feat\\.?|ft\\.?|featuring|with|&)\\s+.*$")
    private val TRACK_RE = Regex("^\\d{1,3}\\s*[-_.·]\\s*")

    private data class Norm(
        val title: String,
        val artist: String,
        val fileName: String
    )

    /** 全角转半角 + 小写 + 去括号/版本词/音质标记/标点，只保留文字与数字。 */
    private fun plain(raw: String, dropNoise: Boolean): String {
        var s = raw.trim().lowercase()
        if (dropNoise) {
            s = EXT_RE.replace(s, "")
            s = PAREN_RE.replace(s, " ")
            s = FEAT_RE.replace(s, "")
            s = TRACK_RE.replace(s, "")
            for (w in NOISE_TOKENS) s = s.replace(w, " ")
        }
        val sb = StringBuilder(s.length)
        for (c in s) {
            when {
                c == '\u3000' -> sb.append(' ')
                c.code in 0xFF01..0xFF5E -> sb.append((c.code - 0xFEE0).toChar())
                c.isLetterOrDigit() -> sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun normalize(song: Song): Norm = Norm(
        title = plain(song.title, true),
        artist = plain(song.artist, false),
        fileName = plain(song.uri.substringAfterLast('/').substringAfterLast('\\'), true)
    )

    private fun isLossless(song: Song): Boolean {
        val s = "${song.mimeType} ${song.uri.substringAfterLast('.')}".lowercase()
        return LOSSLESS_TOKENS.any { s.contains(it) }
    }

    /** 中文/英文通用的 bigram Dice 系数，短标题也能给出稳定相似度。 */
    private fun bigrams(s: String): Set<String> {
        if (s.length < 2) return if (s.isEmpty()) emptySet() else setOf(s)
        val out = HashSet<String>(s.length)
        for (i in 0 until s.length - 1) out.add(s.substring(i, i + 2))
        return out
    }

    private fun dice(a: String, b: String): Float {
        if (a == b) return 1f
        if (a.length < 2 || b.length < 2) return 0f
        val ga = bigrams(a)
        val gb = bigrams(b)
        var inter = 0
        for (g in ga) if (g in gb) inter++
        return 2f * inter / (ga.size + gb.size)
    }

    /** 歌手一致：任一为空时宽容放过（很多曲库缺歌手标签）。 */
    private fun artistCompatible(a: Norm, b: Norm, minSim: Float): Boolean {
        if (a.artist.isEmpty() || b.artist.isEmpty()) return true
        if (a.artist == b.artist || a.artist.contains(b.artist) || b.artist.contains(a.artist)) return true
        return dice(a.artist, b.artist) >= minSim
    }

    private data class Match(val level: DedupeLevel, val similarity: Float, val reason: String)

    /**
     * 跨来源同曲判定（本地 vs 网络音源）。
     *
     * 本地文件与飞牛/WebDAV/在线源上的同一首歌，体积、码率、容器往往不同
     * （本地 FLAC vs 云端 MP3），走不到 sizeSame / bitrateSame 那两层；
     * 时长也可能因版本差异超出窗口。因此单独按「规范化标题 + 歌手」判定，
     * 只要标题高度一致就认定为同一录音，让本地与网络副本进同一组统一处理。
     */
    private fun matchCrossSource(a: Song, b: Song, na: Norm, nb: Norm): Match? {
        if (a.sourceType == b.sourceType) return null
        if (na.title.length < 2 || nb.title.length < 2) return null
        val sim = dice(na.title, nb.title)
        // 标题完全一致，或高度相似（如「晴天 (Live)」与「晴天」规范化后一致）
        if (sim >= 0.85f && artistCompatible(na, nb, 0.5f)) {
            return Match(
                DedupeLevel.SAME_RECORDING,
                0.86f,
                "本地与网络音源的同名歌曲（${a.sourceLabel} / ${b.sourceLabel}）"
            )
        }
        return null
    }

    private fun match(a: Song, b: Song, na: Norm, nb: Norm, cfg: DedupeSettings): Match? {
        // 跨来源先走专用判定：标题一致即配对，不受体积/码率/时长差异影响
        matchCrossSource(a, b, na, nb)?.let { return it }

        // ---- 第 1 层：完全相同的文件 ----
        if (a.uri == b.uri) {
            return Match(DedupeLevel.EXACT, 1f, "曲库中同一路径被重复收录")
        }
        val sizeSame = a.sizeBytes > 0 && a.sizeBytes == b.sizeBytes
        val durKnown = a.durationMs > 0 && b.durationMs > 0
        val durSame = durKnown && kotlin.math.abs(a.durationMs - b.durationMs) <= 1_500L
        if (sizeSame && durSame && na.fileName.isNotEmpty() && na.fileName == nb.fileName) {
            return Match(DedupeLevel.EXACT, 1f, "文件大小、时长与文件名完全一致")
        }

        // ---- 第 2 层：同一音频流，只是标签/容器/来源不同 ----
        if (sizeSame && durSame) {
            return Match(DedupeLevel.SAME_AUDIO, 0.97f, "文件大小与时长一致，疑似同一音频流")
        }
        if (durSame && a.mimeType.isNotBlank() && a.mimeType == b.mimeType &&
            a.bitrate > 0 && a.bitrate == b.bitrate &&
            na.title.length >= 2 && dice(na.title, nb.title) >= 0.90f
        ) {
            return Match(DedupeLevel.SAME_AUDIO, 0.95f, "编码参数一致，仅标签不同")
        }

        // ---- 第 3 层：同一录音的不同版本 ----
        // 时长都未知时不做宽松判定，只认标题+歌手几乎完全一致，避免误报。
        if (!durKnown) {
            if (na.title.length >= 4 && nb.title.length >= 4 &&
                dice(na.title, nb.title) >= 0.94f && artistCompatible(na, nb, 0.90f)
            ) {
                return Match(DedupeLevel.SAME_RECORDING, 0.60f, "标题与歌手一致（时长未知）")
            }
            return null
        }
        val tol = maxOf(cfg.durationFloorMs, (maxOf(a.durationMs, b.durationMs) * cfg.durationTolerance).toLong())
        if (kotlin.math.abs(a.durationMs - b.durationMs) > tol) return null

        val titleSim = if (na.title.length >= 2 && nb.title.length >= 2) dice(na.title, nb.title) else 0f
        if (titleSim < 0.62f || !artistCompatible(na, nb, 0.55f)) return null

        // 沿用原项目口径：真实重复落在 56%~94%，无关歌曲不进入候选。
        val durPenalty = (kotlin.math.abs(a.durationMs - b.durationMs).toFloat() /
            maxOf(1L, maxOf(a.durationMs, b.durationMs)) * 0.12f).coerceAtMost(0.06f)
        val sim = (0.56f + 0.38f * titleSim - durPenalty).coerceIn(0.5f, 0.94f)
        return Match(DedupeLevel.SAME_RECORDING, sim, "标题/歌手相近且时长接近，疑似同一录音的不同版本")
    }

    /** 时长排序键：未知时长的排在末尾，仍能互相比较。 */
    private fun durKey(ms: Long): Long = if (ms > 0) ms else Long.MAX_VALUE / 4

    /** 有序数组里第一个 > value 的下标。 */
    private fun upperBound(sorted: LongArray, value: Long): Int {
        var lo = 0
        var hi = sorted.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (sorted[mid] <= value) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /**
     * 分析曲库，产出所有 similarity >= ceiling 的配对。
     * 分级流水线：按时长排序 → 滑动窗口 → 分层判定，避免全库两两比对。
     * onPairs 会分批把新配对交出去，供 UI 边算边显示；shouldStop 可随时中断。
     */
    fun analyze(
        songs: List<Song>,
        cfg: DedupeSettings,
        onProgress: (done: Int, total: Int, found: Int) -> Unit = { _, _, _ -> },
        onPairs: (List<DedupePair>) -> Unit = {},
        shouldStop: () -> Boolean = { false }
    ): List<DedupePair> {
        val n = songs.size
        if (n < 2) return emptyList()
        val norms = songs.map { normalize(it) }
        val order = (0 until n).sortedBy { durKey(songs[it].durationMs) }
        val sortedDur = LongArray(n) { durKey(songs[order[it]].durationMs) }

        val out = ArrayList<DedupePair>()
        var flushed = 0
        for (pos in 0 until n - 1) {
            if (shouldStop()) break
            val i = order[pos]
            val base = sortedDur[pos]
            val limit = base + maxOf(
                cfg.durationFloorMs,
                (base * cfg.durationTolerance).toLong()
            )
            val end = upperBound(sortedDur, limit)
            if (end <= pos + 1) {
                if (pos % 200 == 0) onProgress(pos, n, out.size)
                continue
            }
            for (k in pos + 1 until end) {
                val j = order[k]
                val m = match(songs[i], songs[j], norms[i], norms[j], cfg) ?: continue
                if (m.similarity >= cfg.ceiling) {
                    out.add(DedupePair(i, j, m.similarity, m.level, m.reason))
                }
            }
            if (pos % 200 == 0) {
                onProgress(pos, n, out.size)
                if (out.size > flushed) {
                    onPairs(out.subList(flushed, out.size).toList())
                    flushed = out.size
                }
            }
        }
        // 标题索引通道：时长滑窗按毫秒排序，本地与网络副本时长差几秒就落不到同一窗口，
        // 导致「本地一首 + 云上一首」永远配不上对。这里按规范化标题再补一轮，
        // 只看标题/歌手，让跨来源同曲进入同一组；同来源的标题碰撞由时长窗那条路把关，
        // 避免「同一首歌的不同 live 版本」被误并。
        val byTitle = HashMap<String, MutableList<Int>>()
        for (i in 0 until n) {
            val t = norms[i].title
            if (t.length >= 2) byTitle.getOrPut(t) { ArrayList() }.add(i)
        }
        val existing = HashSet<Long>()
        for (p in out) existing.add(pairKey(p.a, p.b))
        for ((_, idxs) in byTitle) {
            if (shouldStop()) break
            for (x in idxs.indices) {
                for (y in x + 1 until idxs.size) {
                    val i = idxs[x]
                    val j = idxs[y]
                    if (songs[i].sourceType == songs[j].sourceType) continue
                    val key = pairKey(i, j)
                    if (!existing.add(key)) continue
                    val m = matchCrossSource(songs[i], songs[j], norms[i], norms[j]) ?: continue
                    if (m.similarity >= cfg.ceiling) {
                        out.add(DedupePair(i, j, m.similarity, m.level, m.reason))
                    }
                }
            }
        }
        onProgress(n, n, out.size)
        if (out.size > flushed) onPairs(out.subList(flushed, out.size).toList())
        return out
    }

    /** 配对去重键：小下标放高位，避免 (a,b)/(b,a) 重复入组。 */
    private fun pairKey(a: Int, b: Int): Long {
        val lo = minOf(a, b)
        val hi = maxOf(a, b)
        return (lo.toLong() shl 32) or (hi.toLong() and 0xffffffffL)
    }

    private class UnionFind(n: Int) {
        private val parent = IntArray(n) { it }

        fun find(x: Int): Int {
            var r = x
            while (parent[r] != r) r = parent[r]
            var c = x
            while (parent[c] != r) {
                val next = parent[c]
                parent[c] = r
                c = next
            }
            return r
        }

        fun union(a: Int, b: Int) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) parent[ra] = rb
        }
    }

    /**
     * keeper 排序：先按音质分（无损 > 高码率 > 高采样率），其次体积 / 时长 / 路径。
     * 与 UI 的「按音质选差」按钮使用同一口径，保证「保留音质最好的一首」判断一致。
     */
    private fun keeperComparator(songs: List<Song>) = Comparator<Int> { x, y ->
        val a = songs[x]
        val b = songs[y]
        val q = qualityScore(b).compareTo(qualityScore(a))
        if (q != 0) return@Comparator q
        val sr = b.sizeBytes.compareTo(a.sizeBytes)
        if (sr != 0) return@Comparator sr
        val dr = b.durationMs.compareTo(a.durationMs)
        if (dr != 0) return@Comparator dr
        val pr = a.uri.length.compareTo(b.uri.length)
        if (pr != 0) return@Comparator pr
        a.uri.compareTo(b.uri)
    }

    /**
     * 按阈值把配对连成组。只做查询时过滤，不重新分析 —— 拖动相似率滑块是即时的。
     */
    fun buildGroups(songs: List<Song>, pairs: List<DedupePair>, threshold: Float): List<DuplicateGroup> {
        val active = pairs.filter { it.similarity >= threshold }
        if (active.isEmpty() || songs.isEmpty()) return emptyList()

        val uf = UnionFind(songs.size)
        for (p in active) uf.union(p.a, p.b)

        // 每首歌与相邻成员的最小「不相似度」，用于给组内成员标相似率
        val adjacency = HashMap<Int, MutableMap<Int, Float>>()
        val best = HashMap<Int, Float>()
        for (p in active) {
            adjacency.getOrPut(p.a) { HashMap() }[p.b] =
                minOf(adjacency.getOrPut(p.a) { HashMap() }[p.b] ?: 2f, 1f - p.similarity)
            adjacency.getOrPut(p.b) { HashMap() }[p.a] =
                minOf(adjacency.getOrPut(p.b) { HashMap() }[p.a] ?: 2f, 1f - p.similarity)
            best[p.a] = minOf(best[p.a] ?: 2f, 1f - p.similarity)
            best[p.b] = minOf(best[p.b] ?: 2f, 1f - p.similarity)
        }
        val levelOf = HashMap<Int, DedupeLevel>()
        val reasonOf = HashMap<Int, String>()
        for (p in active) {
            // 组内统一采用最强命中层级的说明
            if (levelOf[p.a] == null || p.level.ordinal < levelOf[p.a]!!.ordinal) {
                levelOf[p.a] = p.level
                reasonOf[p.a] = p.reason
            }
            if (levelOf[p.b] == null || p.level.ordinal < levelOf[p.b]!!.ordinal) {
                levelOf[p.b] = p.level
                reasonOf[p.b] = p.reason
            }
        }

        val buckets = HashMap<Int, MutableList<Int>>()
        for (p in active) {
            buckets.getOrPut(uf.find(p.a)) { ArrayList() }.add(p.a)
            buckets.getOrPut(uf.find(p.b)) { ArrayList() }.add(p.b)
        }

        val cmp = keeperComparator(songs)
        val groups = ArrayList<DuplicateGroup>()
        for (raw in buckets.values) {
            val members = raw.distinct().sortedWith(cmp)
            if (members.size < 2) continue
            val keeper = members[0]
            val items = members.mapIndexed { idx, id ->
                val isKeeper = idx == 0
                val directDissim = if (isKeeper) 0f else adjacency[id]?.get(keeper)
                val dissim = if (isKeeper) 0f else (directDissim ?: best[id] ?: 1f)
                DuplicateItem(
                    song = songs[id],
                    similarity = (1f - dissim).coerceIn(0f, 1f),
                    level = if (isKeeper) DedupeLevel.EXACT else (levelOf[id] ?: DedupeLevel.SAME_RECORDING),
                    reason = if (isKeeper) "推荐保留" else (reasonOf[id] ?: "与组内其它歌曲相似"),
                    isKeeper = isKeeper,
                    direct = isKeeper || directDissim != null
                )
            }
            groups.add(
                DuplicateGroup(
                    id = songs[keeper].id,
                    items = items,
                    wastedBytes = items.drop(1).sumOf { it.song.sizeBytes }
                )
            )
        }
        return groups.sortedByDescending { it.wastedBytes }
    }
}
