package com.example.hoverlet.i18n

import org.junit.Assert.assertEquals
import org.junit.Test

class AppLanguageTest {
    @Test
    fun serializationRoundTrip() {
        AppLanguage.values().forEach { language ->
            assertEquals(language, AppLanguage.fromSerialized(language.serialized))
        }
    }

    @Test
    fun legacyAndUnknownValuesFallBackSafely() {
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromSerialized("System"))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromSerialized("English"))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromSerialized("not-a-language"))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromSerialized(null))
    }

    @Test
    fun localeTagsAreMappedFromTheSharedRegistry() {
        assertEquals(null, AppLanguage.SYSTEM.localeTag)
        assertEquals("en", AppLanguage.ENGLISH.localeTag)
        assertEquals("zh-CN", AppLanguage.SIMPLIFIED_CHINESE.localeTag)
        assertEquals("zh-TW", AppLanguage.TRADITIONAL_CHINESE.localeTag)
    }

    @Test
    fun legacyLocaleCopiesUsePlatformThenDataStoreThenSynchronousCache() {
        assertEquals(
            AppLanguage.TRADITIONAL_CHINESE,
            AppLanguageMigrationPolicy.select("zh-TW", AppLanguage.ENGLISH, "zh-CN"),
        )
        assertEquals(
            AppLanguage.SIMPLIFIED_CHINESE,
            AppLanguageMigrationPolicy.select(null, AppLanguage.ENGLISH, "zh-CN"),
        )
        assertEquals(AppLanguage.ENGLISH, AppLanguageMigrationPolicy.select(null, AppLanguage.ENGLISH, null))
        assertEquals(AppLanguage.SYSTEM, AppLanguageMigrationPolicy.select(null, null, null))
    }
}
