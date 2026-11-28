package app.qiwi.q2.android.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class AppLanguageTest {
    @Test fun systemIsDefaultAndFirstFollowedByEnglishAndBrazilianPortuguese() {
        assertEquals(listOf(AppLanguage.SYSTEM, AppLanguage.ENGLISH, AppLanguage.BRAZILIAN_PORTUGUESE),
            AppLanguage.entries.take(3))
        assertEquals("", AppLanguage.SYSTEM.tag)
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromTag(null))
    }

    @Test fun allStoredChoicesRoundTrip() {
        assertEquals(20, AppLanguage.entries.size)
        assertEquals(20, AppLanguage.entries.map { it.tag }.toSet().size)
        AppLanguage.entries.forEach { assertEquals(it, AppLanguage.fromTag(it.tag)) }
    }

    @Test fun invalidSavedChoiceReturnsToSystem() {
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromTag("invalid-tag"))
    }

    @Test fun regionalChoicesRemainDistinct() {
        assertNotEquals(AppLanguage.fromTag("pt-BR"), AppLanguage.fromTag("pt-PT"))
        assertNotEquals(AppLanguage.fromTag("zh-Hans"), AppLanguage.fromTag("zh-Hant"))
    }
}
