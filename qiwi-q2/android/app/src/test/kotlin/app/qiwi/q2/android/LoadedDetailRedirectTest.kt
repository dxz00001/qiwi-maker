package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.feed.CatalogExtraction
import app.qiwi.q2.android.catalog.feed.HtmlRaw
import app.qiwi.q2.android.catalog.feed.CatalogModelData
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class LoadedDetailRedirectTest {
    private val source = CatalogSource.MAKERWORLD
    private val requested = "https://makerworld.com/en/models/123-fixture"

    @Test fun aCompletedLoginRedirectIsNotMisreportedAsATimeout() {
        val raw = HtmlRaw.toRaw("<title>Sign in</title><input type=\"password\">", "https://makerworld.com/en/login")
        assertTrue(CatalogExtraction.normalizeLoadedDetail(source, raw, requested, true) is CatalogExtraction.DetailResult.Login)
        assertNull(CatalogExtraction.normalizeLoadedDetail(source, raw, requested, false))
    }

    @Test fun aCompletedChallengeRedirectIsReportedWithoutAModelId() {
        val raw = HtmlRaw.toRaw("<title>Verify you are human</title>", "https://makerworld.com/en/verify")
        assertTrue(CatalogExtraction.normalizeLoadedDetail(source, raw, requested, true) is CatalogExtraction.DetailResult.Challenge)
        assertNull(CatalogExtraction.normalizeLoadedDetail(source, raw, requested, false))
    }

    @Test fun printablesAccountRedirectBelongsToTheSameSource() {
        val raw = HtmlRaw.toRaw("<title>Sign in</title>", "https://account.prusa3d.com/login/")
        assertTrue(CatalogExtraction.normalizeLoadedDetail(CatalogSource.PRINTABLES, raw,
            "https://www.printables.com/model/123-fixture", true) is CatalogExtraction.DetailResult.Login)
    }

    @Test fun anOldModelOrAnotherSourcesChallengeCannotBecomeThisDetail() {
        val previous = HtmlRaw.toRaw("<title>Another model</title>", "https://makerworld.com/en/models/999-old")
        assertNull(CatalogExtraction.normalizeLoadedDetail(source, previous, requested, true))
        val foreign = HtmlRaw.toRaw("<title>Verify you are human</title>", "https://printables.com/verify")
        assertNull(CatalogExtraction.normalizeLoadedDetail(source, foreign, requested, true))
    }

    @Test fun embeddedStateForTheWantedModelDoesNotValidateAnotherModelsPage() {
        val state = """{"props":{"pageProps":{"design":{"id":123,"title":"Wanted model","coverUrl":"https://makerworld.bblmw.com/wanted.jpg"}}}}"""
        assertTrue(CatalogModelData.extract(source, "123", listOf(state)).matched)
        val raw = buildJsonObject {
            put("url", "https://makerworld.com/en/models/999-old")
            put("title", "Another model")
            put("embedded", buildJsonArray { add(state) })
        }.toString()
        assertNull(CatalogExtraction.normalizeLoadedDetail(source, raw, requested, true))
    }

    @Test fun theRequestedModelIsAvailableBeforeTheDocumentFinishes() {
        val raw = HtmlRaw.toRaw("<title>Wanted model</title>", requested)
        val result = CatalogExtraction.normalizeLoadedDetail(source, raw, requested, false)
        assertTrue(result is CatalogExtraction.DetailResult.Ok)
        assertEquals("123", (result as CatalogExtraction.DetailResult.Ok).detail.id)
    }
}
