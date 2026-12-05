package com.nasmusic.player.core

import android.icu.text.Transliterator
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * 中文转拼音（歌曲列表字母索引 + 搜索拼音匹配共用）。
 *
 * 用系统 ICU（minSdk 24 原生支持），不引入第三方库。
 * 结果做内存缓存：列表滚动/搜索会反复命中同一批歌名，避免每次都跑 ICU 转换。
 */
object Pinyin {
    private val transliterator: Transliterator? by lazy {
        runCatching { Transliterator.getInstance("Han-Latin") }.getOrNull()
    }
    private val cache = ConcurrentHashMap<String, String>()

    /**
     * 转小写无调拼音，词间保留空格。
     * 例：大城小爱 -> "da cheng xiao ai"；Celebrate -> "celebrate"。
     */
    fun romanize(text: String): String {
        if (text.isEmpty()) return ""
        cache[text]?.let { return it }
        val raw = transliterator?.transliterate(text) ?: text
        val stripped = Normalizer.normalize(raw, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}"), "")
            .lowercase(Locale.ROOT)
        val result = buildString {
            for (c in stripped) {
                when {
                    c in 'a'..'z' || c in '0'..'9' -> append(c)
                    c == ' ' -> append(' ')
                }
            }
        }.replace(Regex(" +"), " ").trim()
        cache[text] = result
        return result
    }

    /** 排序/索引首字母：A-Z；中文取拼音首字母，其它归 '#'。 */
    fun initialLetter(title: String): Char {
        val first = title.trim().firstOrNull() ?: return '#'
        if (first in 'a'..'z') return first.uppercaseChar()
        if (first in 'A'..'Z') return first
        val c = romanize(first.toString()).firstOrNull()
        return if (c != null && c in 'a'..'z') c.uppercaseChar() else '#'
    }

    /**
     * 拼音匹配：query 已是去空格小写。
     * 支持全拼（dacheng）与首字母（dcx）两种输入。
     */
    fun matches(text: String, query: String): Boolean {
        if (query.isBlank() || text.isBlank()) return false
        val rom = romanize(text)
        if (rom.isEmpty()) return false
        val full = rom.replace(" ", "")
        if (full.contains(query)) return true
        val initials = rom.split(' ')
            .filter { it.isNotEmpty() }
            .joinToString("") { it.first().toString() }
        return initials.contains(query)
    }
}
