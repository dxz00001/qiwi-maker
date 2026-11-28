package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.CatalogImageUrls
import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.feed.*
import org.junit.Assert.*
import org.junit.Test

class ModelPresentationTest {
    @Test fun mobileNuxtProfilesAreReadFromTheTableForTheSameModelOnly() {
        val text = requireNotNull(requireNotNull(javaClass.classLoader).getResource("catalog/nuxt-model-mobile.synthetic.json")).readText()
        val model = CatalogModelData.extract(CatalogSource.CREALITY, "test-cup", listOf(text))
        assertEquals(listOf("variant-123"), model.variants.map { it.id })
        assertEquals(2, model.images.size)
        assertTrue(CatalogModelData.extract(CatalogSource.CREALITY, "other-cup", listOf(text)).variants.isEmpty())
    }
    @Test fun nuxtServerReferencesExposeTheGalleryAndVariantsWithoutWebView() {
        val text = requireNotNull(requireNotNull(javaClass.classLoader).getResource("catalog/nuxt-model.synthetic.json")).readText()
        val model = CatalogModelData.extract(CatalogSource.CREALITY, "test-cup", listOf(text))
        assertEquals(2, model.images.size)
        assertEquals("variant-123", model.variants.single().id)
        assertEquals("Creality Hi", model.variants.single().printer)
        assertTrue(model.images.first().endsWith("synthetic-other.webp"))
        assertTrue(model.images.last().endsWith("synthetic-cover.gif"))
        val html = """<title>Synthetic cup</title><script id="__NUXT_DATA__" type="application/json">$text</script>"""
        val d = (HtmlModelDetails.parse(CatalogSource.CREALITY, "https://www.crealitycloud.com/model-detail/test-cup", html) as CatalogExtraction.DetailResult.Ok).detail
        assertEquals(model.images, d.images)
        assertEquals(model.variants, d.variants)
        assertTrue(CatalogModelData.extract(CatalogSource.CREALITY, "other-cup", listOf(text)).images.isEmpty())
    }

    @Test fun cyclicOrUnknownNuxtReferencesCannotLoopOrCreateFakeModels() {
        val cyclic = """[{"data":0}]"""
        val unknown = """[["UnknownCode",1],{"data":0}]"""
        assertTrue(CatalogModelData.extract(CatalogSource.CREALITY, "test-cup", listOf(cyclic, unknown)).variants.isEmpty())
    }
    private val original = "https://makerworld.bblmw.com/makerworld/model/abc/design/a.jpg"
    private val bootstrap = """{"props":{"pageProps":{"design":{"id":123,"title":"Test model","coverUrl":"$original","designExtension":{"design_pictures":[{"url":"$original"},{"url":"https://makerworld.bblmw.com/b.jpg"}]},"instances":[{"id":456,"title":"Left handed","cover":"$original","extention":{"modelInfo":{"plates":[{}],"compatibility":{"devProductName":"A1"},"projectSettings":{"layerHeight":"0.2"}}}}]},"relateDesigns":[{"id":999,"designExtension":{"design_pictures":[{"url":"https://makerworld.bblmw.com/wrong.jpg"}]}}]}}}"""

    @Test fun galleryUsesTheCurrentModelsOriginalPhotosAndActualProfiles() {
        val model = CatalogModelData.extract(CatalogSource.MAKERWORLD, "123", listOf(bootstrap))
        assertEquals(listOf(original, "https://makerworld.bblmw.com/b.jpg"), model.images)
        assertEquals("456", model.variants.single().id)
        assertEquals("Left handed", model.variants.single().title)
        assertEquals(1, model.variants.single().plates)
        assertTrue(CatalogModelData.extract(CatalogSource.MAKERWORLD, "999", listOf(bootstrap)).images.isEmpty())
    }

    @Test fun printProfileIdsDoNotBecomeFakeModelsInTheFeed() {
        assertEquals(listOf("123"), CatalogExtraction.embeddedItems(CatalogSource.MAKERWORLD, bootstrap).map { it.id })
    }

    @Test fun aThumbnailBecomesAFullSizePhotoWithoutDuplicatesOrRemovingWatermarks() {
        val small = "$original?x-oss-process=image%2Fresize%2Cw_400%2Fformat%2Cwebp"
        assertTrue(CatalogImageUrls.sized(small, 1200).contains("w_1200"))
        assertTrue(CatalogImageUrls.sized(small, 1200).contains("h_1200"))
        assertEquals(listOf(original), CatalogImageUrls.gallery(listOf(original), small))
        val creality = "https://pic2-cdn.creality.com/crealityCloud/cover.gif"
        assertEquals(listOf(creality), CatalogImageUrls.gallery(listOf(creality), "$creality?x-oss-process=image/resize,h_600,w_800,m_fill/format,jpg/ignore-error,1"))
        val marked = "$original?x-oss-process=image/resize,w_400/watermark,text_abc"
        assertTrue(CatalogImageUrls.sized(marked, 2048).contains("watermark"))
        assertNotEquals(CatalogImageUrls.identity(marked), CatalogImageUrls.identity(original))
        val signed = "$small&Signature=private"
        assertEquals(signed, CatalogImageUrls.sized(signed, 1200))
        assertEquals("https://unrelated.example/a.jpg", CatalogImageUrls.sized("https://unrelated.example/a.jpg", 1200))
    }

    @Test fun serverHtmlProducesTheSameNativeModelWithoutRunningScripts() {
        val html = """<html><title>Test model</title><meta property="og:title" content="Test model"><meta property="og:image" content="$original"><script id="__NEXT_DATA__" type="application/json">$bootstrap</script></html>"""
        val d = (HtmlModelDetails.parse(CatalogSource.MAKERWORLD, "https://makerworld.com/en/models/123", html) as CatalogExtraction.DetailResult.Ok).detail
        assertEquals(2, d.images.size)
        assertEquals("456", d.variants.single().id)
        val cached = CatalogDetailCache.encode(d, 1000)
        assertEquals(d, CatalogDetailCache.decode(cached, 2000)?.second)
        assertNull(CatalogDetailCache.decode(cached, CatalogCacheCodec.STALE_MAX_MS + 2000))
        assertNull(CatalogDetailCache.decode("broken", 2000))
    }

    @Test fun crealityCoversAndProfilesComeFromOnlyTheRequestedModel() {
        val data = """{"data":{"model-info_soda-cup":{"result":{"groupItem":{"id":"internal-id","urlAlias":"soda-cup","covers":[{"url":"https://pic2-cdn.creality.com/a.webp"}],"model3mfList":[{"id":"profile-left","name":"Left","thumbnail":"https://pic2-cdn.creality.com/b.png","plateCount":2,"printerName":"Creality Hi"}]}}}}}"""
        val model = CatalogModelData.extract(CatalogSource.CREALITY, "soda-cup", listOf(data))
        assertEquals(1, model.images.size)
        assertEquals("profile-left", model.variants.single().id)
        assertEquals(2, model.variants.single().plates)
        assertTrue(CatalogModelData.extract(CatalogSource.CREALITY, "internal-id", listOf(data)).matched)
        assertTrue(CatalogModelData.extract(CatalogSource.CREALITY, "another-model", listOf(data)).variants.isEmpty())
    }
}
