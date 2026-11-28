package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.feed.CatalogDetail
import app.qiwi.q2.android.catalog.feed.CatalogDetailCache
import app.qiwi.q2.android.catalog.feed.CatalogModelData
import app.qiwi.q2.android.catalog.feed.MakerWorldProfileEstimates
import app.qiwi.q2.android.catalog.feed.sites.MakerWorldDownload
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class ProfileEstimateTest {
    private fun read(s: String) = MakerWorldProfileEstimates.read(Json.parseToJsonElement(s).jsonObject)

    @Test fun sourceTotalsUseSecondsAndGramsAndAreNotAddedToTheirPlates() {
        val e = read("""{"prediction":14760,"weight":181,"plateEstimates":[{"prediction":3600,"weight":50},{"prediction":11160,"weight":131}]}""")
        assertEquals(14760L, e.seconds)
        assertEquals(181.0, e.grams!!, 0.0)
    }
    @Test fun completePlateMetadataCanSupplyMissingTotalsIncludingMultipleFilaments() {
        val e = read("""{"extention":{"modelInfo":{"plates":[
          {"prediction":"3600","filaments":[{"usedG":"12.5"},{"usedG":"0"},{"usedG":"2.5"}]},
          {"prediction":1800,"weight":5}
        ]}}}""")
        assertEquals(5400L, e.seconds)
        assertEquals(20.0, e.grams!!, 0.0)
    }
    @Test fun incompletePlatesDoNotProduceMisleadingPartialTotals() {
        val e = read("""{"plateEstimates":[{"prediction":3600,"weight":10},{"prediction":1800}]}""")
        assertEquals(5400L, e.seconds)
        assertNull(e.grams)
        assertNull(read("""{"plateEstimates":[{"prediction":3600},{"weight":10}]}""").seconds)
    }
    @Test fun invalidUnknownAndExtremeValuesAreNotDisplayableEstimates() {
        for (v in listOf("null", "true", "0", "-1", "\"NaN\"", "\"Infinity\"", "1e300", "\"4h\"")) {
            val e = read("""{"prediction":$v,"weight":$v}""")
            assertNull(v, e.seconds)
            assertNull(v, e.grams)
        }
        assertNull(read("""{"plateEstimates":[{"filaments":[{"usedG":5},{}]}]}""").grams)
    }
    @Test fun modelOwnerAndProfileSelectionKeepTheirOwnEstimatesThroughCache() {
        val raw = """{"props":{"pageProps":{"design":{"id":123,"instances":[
          {"id":1,"designId":999,"title":"Other model","prediction":1,"weight":1},
          {"id":2,"designId":123,"title":"Chosen","prediction":14760,"weight":181},
          {"id":3,"designId":123,"title":"Another profile","prediction":3600,"weight":50}
        ]}}}}"""
        val variants = CatalogModelData.extract(CatalogSource.MAKERWORLD, "123", listOf(raw)).variants
        assertEquals(listOf("2", "3"), variants.map { it.id })
        assertEquals(14760L, variants[0].estimatedTimeSec)
        assertEquals(181.0, variants[0].filamentGrams!!, 0.0)
        assertEquals(3600L, variants[1].estimatedTimeSec)
        val detail = CatalogDetail(CatalogSource.MAKERWORLD, "123", "https://makerworld.com/en/models/123", "Fixture", variants = variants)
        assertEquals(variants, CatalogDetailCache.decode(CatalogDetailCache.encode(detail, 1000), 1001)!!.second.variants)
    }
    @Test fun olderCachedProfilesRemainReadableWithoutInventingMetrics() {
        val raw = """{"at":1000,"detail":{"source":"MAKERWORLD","id":"123","url":"https://makerworld.com/en/models/123","title":"Fixture","variants":[{"id":"2","title":"Old profile"}]}}"""
        val profile = CatalogDetailCache.decode(raw, 1001)!!.second.variants.single()
        assertNull(profile.estimatedTimeSec)
        assertNull(profile.filamentGrams)
    }
    @Test fun downloadProfileOptionsKeepTheSameNumericMetadata() {
        val listing = MakerWorldDownload.parseListing(Json.parseToJsonElement("""{"designId":"123","instances":[{"id":"2","title":"Fixture","prediction":14760,"weight":181}]}""").jsonObject)!!
        val option = MakerWorldDownload.profileOptions(listing, MakerWorldDownload.targets(listing)).single()
        assertEquals(14760L, option.estimatedTimeSec)
        assertEquals(181.0, option.filamentGrams!!, 0.0)
    }
}
