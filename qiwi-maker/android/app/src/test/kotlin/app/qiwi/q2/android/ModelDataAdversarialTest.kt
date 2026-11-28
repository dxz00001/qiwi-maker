package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.feed.CatalogModelData
import org.junit.Assert.*
import org.junit.Test

/** A bootstrap key cannot lend its requested identity to a contradictory group object. */
class ModelDataAdversarialTest {
    @Test fun aMakerWorldProfileCannotClaimAnotherDesignInsideTheCurrentDesign() {
        val document = """{"props":{"pageProps":{"design":{
            "id":123,"coverUrl":"https://makerworld.bblmw.com/fixture-current.jpg","instances":[
                {"id":"other-profile","title":"Other profile","designId":999},
                {"id":"current-profile","title":"Current profile","designId":123}
            ]
        }}}}"""
        val model = CatalogModelData.extract(CatalogSource.MAKERWORLD, "123", listOf(document))
        assertTrue(model.matched)
        assertEquals(listOf("current-profile"), model.variants.map { it.id })
    }

    @Test fun aMatchingCrealityBootstrapKeyDoesNotValidateAnotherGroupsPhotos() {
        val document = """{"data":{"model-info_target-123":{"result":{"groupItem":{
            "id":"other-999","urlAlias":"other-alias","covers":["https://img.creality.com/fixture-other.jpg"],
            "model3mfList":[{"id":"wrong-profile","name":"Other profile","modelGroupId":"other-999"}]
        }}}}}"""
        val model = CatalogModelData.extract(CatalogSource.CREALITY, "target-123", listOf(document))
        assertFalse(model.matched)
        assertTrue(model.images.isEmpty())
        assertTrue(model.variants.isEmpty())
    }

    @Test fun aMatchingAliasStillAllowsTheSitesDifferentInternalGroupId() {
        val document = """{"data":{"model-info_target-123":{"result":{"groupItem":{
            "id":"internal-456","urlAlias":"target-123","covers":["https://img.creality.com/fixture-current.jpg"],
            "model3mfList":[{"id":"current-profile","name":"Current profile","modelGroupId":"internal-456"}]
        }}}}}"""
        val model = CatalogModelData.extract(CatalogSource.CREALITY, "target-123", listOf(document))
        assertTrue(model.matched)
        assertEquals(listOf("https://img.creality.com/fixture-current.jpg"), model.images)
        assertEquals(listOf("current-profile"), model.variants.map { it.id })
    }
}
