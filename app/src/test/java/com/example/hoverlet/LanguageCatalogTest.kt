package com.example.hoverlet

import com.example.hoverlet.i18n.LanguageCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class LanguageCatalogTest {
    @Test fun registrySeparatesCompletedInterfaceLocalesFromTranslationSupport() {
        assertEquals(setOf("en", "zh-Hans", "zh-Hant"), LanguageCatalog.interfaceLanguages().map { it.id }.toSet())
        assertTrue(LanguageCatalog.languagesForPicker().size > LanguageCatalog.interfaceLanguages().size)
        assertEquals("zh-CN", LanguageCatalog.byStableId("zh-Hans")?.bcp47Tag)
        assertEquals("zh-TW", LanguageCatalog.byStableId("zh-Hant")?.bcp47Tag)
        assertTrue(LanguageCatalog.byStableId("ar")?.isRtl == true)
        assertFalse(LanguageCatalog.byStableId("en")?.isRtl == true)
    }

    @Test fun pickerSearchesAllNamesAndCodeAndKeepsRecentLanguagesDistinct() {
        val names = mapOf("en" to "English", "ja" to "Japonais", "fr" to "Français")
        val byLocalizedName = LanguageCatalog.pickerGroups(names, Locale.FRENCH, query = "japon")
        assertEquals(listOf("ja"), (byLocalizedName.recent + byLocalizedName.remaining).map { it.id })
        val byCode = LanguageCatalog.pickerGroups(names, Locale.FRENCH, query = "ja")
        assertTrue((byCode.recent + byCode.remaining).any { it.id == "ja" })

        val groups = LanguageCatalog.pickerGroups(
            localizedNames = names,
            locale = Locale.FRENCH,
            recentIds = listOf("French", "ja", "ja", "de", "it", "fr"),
        )
        assertEquals(listOf("fr", "ja", "de"), groups.recent.map { it.id })
        assertEquals(groups.recent.size, groups.recent.map { it.id }.distinct().size)
        val recentIds = groups.recent.map { it.id }.toSet()
        assertTrue(groups.remaining.none { it.id in recentIds })
        assertEquals(3, groups.recent.size)
    }
}
