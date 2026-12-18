package com.nasmusic.player.core

/**
 * 在线搜索结果的统一展示口径。
 *
 * 放在 core 层是为了让「UI 展示」与「后台直链预热」使用完全相同的顺序：
 * 预热的就是用户首屏真正看到的那几条，避免预热了一堆排在末尾的结果。
 */
/**
 * 在线结果排序：音质是全局第一主键 —— 无损（FLAC）整体排在最前，
 * 其后依次 320K → 192K → 128K → 未知。
 *
 * 付费受限曲目已由 [OnlineTrack.restricted] 统一标成 128K、不再虚标无损，
 * 因此按音质降序不会再让下不了的条目霸占首屏，它们自然靠后但依旧保留、只做视觉弱化。
 * 每个音质档位内部再按固定音源顺序逐轮交错（防单一音源霸屏 / 渐进推送抖动），
 * 同一轮次内标题精确匹配优先，兼顾「无损优先」与「结果相关性」。
 */
fun arrangeOnlineResults(tracks: List<OnlineTrack>, keyword: String): List<OnlineTrack> {
    // 本机音源服务的结果由服务端 musicdl 按相关度排序，且每条都经过 AudioLinkTester
    // 验证过直链。只要服务有结果就只展示它：与 Web 端结果列表一模一样，不会出现
    // 自研音源的翻唱 / 虚标无损噪声，也不用等八路并发超时才出齐。
    // 服务不可用（0 条）时才回落到自研音源，保证不至于空白。
    val fromService = tracks.filter { it.source == WebSourceKey.MUSICDL }
    if (fromService.isNotEmpty()) return fromService
    return arrangeByQuality(tracks, keyword)
}

/** 自研音源：音质分档 + 档内音源交错。 */
private fun arrangeByQuality(tracks: List<OnlineTrack>, keyword: String): List<OnlineTrack> {
    val target = keyword.lowercase().filter { it.isLetterOrDigit() }
    // 先按最高音质分档：无损 → 320K → 192K → 128K → 未知。
    val tiers = LinkedHashMap<Int, MutableList<OnlineTrack>>()
    for (track in tracks) {
        tiers.getOrPut(qualityRank(track.maxQuality)) { mutableListOf() }.add(track)
    }
    val out = ArrayList<OnlineTrack>(tracks.size)
    for (tier in tiers.entries.sortedByDescending { it.key }.map { it.value }) {
        // 档位内按固定音源顺序分组：渐进推送时 outcomes 到达顺序不稳定，固定后不抖动。
        val bySource = LinkedHashMap<String, List<OnlineTrack>>()
        for (info in WEB_MUSIC_SOURCES) {
            val list = tier.filter { it.source.key == info.key.key }
            if (list.isNotEmpty()) bySource[info.key.key] = list
        }
        // 兜底：模型里未登记的源同样保留。
        tier.filter { it.source.key !in bySource }.groupBy { it.source.key }
            .forEach { (key, list) -> bySource[key] = list }
        if (bySource.isEmpty()) continue

        val max = bySource.values.maxOf { it.size }
        for (round in 0 until max) {
            // 每轮取各音源同名次的一条，档位内各音源都能露面。
            val row = bySource.values.mapNotNull { it.getOrNull(round) }
            out += row.sortedWith(
                compareByDescending<OnlineTrack> {
                    if (it.title.lowercase().filter { c -> c.isLetterOrDigit() } == target) 1 else 0
                }
            )
        }
    }
    return out
}
