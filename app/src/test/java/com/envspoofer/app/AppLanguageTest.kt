package com.envspoofer.app

import com.envspoofer.app.ui.util.AppLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLanguageTest {

    @Test
    fun selectsChineseByDefault() {
        assertFalse(AppLanguage.isEnglish("zh-CN"))
        assertEquals("中文", AppLanguage.choose("zh-CN", "中文", "English"))
    }

    @Test
    fun selectsEnglishWhenEnabled() {
        assertTrue(AppLanguage.isEnglish("en"))
        assertEquals("English", AppLanguage.choose("en", "中文", "English"))
    }

    @Test
    fun translatesStaticAndDynamicUiStrings() {
        assertEquals("Save", AppLanguage.translate("保存", "en"))
        assertEquals("主题和语言", AppLanguage.translate("主题和语言", "zh-CN"))
        val dynamic = AppLanguage.translate("已保存预设「demo」", "en")
        assertEquals("Saved preset \"demo\"", dynamic)
    }
}
