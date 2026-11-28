package app.qiwi.q2.android.i18n

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class MessageCatalogTest {
    @Test fun regionalLanguagesResolveToSupportedCatalogs() {
        assertEquals("en", MessageCatalog.catalogTag(Locale.forLanguageTag("en-GB")))
        assertEquals("pt-BR", MessageCatalog.catalogTag(Locale.forLanguageTag("pt-BR")))
        assertEquals("pt-PT", MessageCatalog.catalogTag(Locale.forLanguageTag("pt-PT")))
        assertEquals("pt-BR", MessageCatalog.catalogTag(Locale.forLanguageTag("ar-EG")))
    }

    @Test fun chineseScriptTakesPrecedenceOverRegion() {
        assertEquals("zh-Hant", MessageCatalog.catalogTag(Locale.forLanguageTag("zh-TW")))
        assertEquals("zh-Hant", MessageCatalog.catalogTag(Locale.forLanguageTag("zh-Hant-CN")))
        assertEquals("zh-Hans", MessageCatalog.catalogTag(Locale.forLanguageTag("zh-Hans-TW")))
        assertEquals("zh-Hans", MessageCatalog.catalogTag(Locale.forLanguageTag("zh-CN")))
    }
}
