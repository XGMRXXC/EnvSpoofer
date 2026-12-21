package com.envspoofer.app.ui.util

import androidx.compose.runtime.compositionLocalOf

val LocalAppLanguage = compositionLocalOf { AppLanguage.ZH }

object AppLanguage {
    const val ZH = "zh-CN"
    const val EN = "en"

    private val phrasesByLength: List<Map.Entry<String, String>> by lazy {
        ENGLISH_PHRASES.entries.sortedByDescending { it.key.length }
    }

    fun isEnglish(language: String?): Boolean = language.equals(EN, ignoreCase = true)

    fun choose(language: String?, zh: String, en: String): String =
        if (isEnglish(language)) en else zh

    /**
     * Translates hard-coded Chinese UI text. Static strings use the exact table; dynamically
     * composed strings fall back to longest-first phrase replacement so the English locale also
     * covers labels assembled from runtime values.
     */
    fun translate(text: String, language: String?): String {
        if (!isEnglish(language) || text.isEmpty()) return text
        if (text.none { it in '\u4e00'..'\u9fff' }) return text
        ENGLISH_PHRASES[text]?.let { return it }
        var result = text
        for ((zh, en) in phrasesByLength) {
            if (zh.length >= 2 && result.contains(zh)) {
                result = result.replace(zh, en)
                if (result.none { it in '\u4e00'..'\u9fff' }) break
            }
        }
        // Dynamic labels may leave Chinese punctuation around interpolated values.
        return result
            .replace('：', ':')
            .replace('，', ',')
            .replace('。', '.')
            .replace('！', '!')
            .replace('？', '?')
            .replace('（', '(')
            .replace('）', ')')
            .replace('、', ',')
            .replace('；', ';')
            .replace('「', '"')
            .replace('」', '"')
    }
}
