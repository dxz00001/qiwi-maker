package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.ThingiverseException
import app.qiwi.q2.android.catalog.ThingiverseJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThingiverseJsonTest {

    private val search = """
        {"total": 1234, "hits": [
          {"id": 4734271, "name": "Benchy remix", "public_url": "https://www.thingiverse.com/thing:4734271",
           "creator": {"id": 1, "name": "makerfulano", "first_name": "Fulano", "thumbnail": "https://cdn.thingiverse.com/u.jpg"},
           "thumbnail": "https://cdn.thingiverse.com/renders/aa/bb.jpg", "like_count": 10, "is_private": false, "extra": {"x": 1}},
          {"id": "77", "name": null, "creator": "texto", "thumbnail": "http://inseguro/x.jpg"},
          {"name": "sem id"},
          "lixo"
        ]}
    """.trimIndent()

    @Test
    fun parsesSearchDefensively() {
        val page = ThingiverseJson.parseSearch(search)
        assertEquals(1234, page.total)
        assertEquals(2, page.items.size)
        val a = page.items[0]
        assertEquals(4734271L, a.id)
        assertEquals("Benchy remix", a.name)
        assertEquals("makerfulano", a.creator)
        assertEquals("https://cdn.thingiverse.com/renders/aa/bb.jpg", a.thumbnailUrl)
        val b = page.items[1]
        assertEquals(77L, b.id)
        assertEquals("Thing 77", b.name)
        assertEquals("texto", b.creator)
        assertNull("miniatura http é descartada", b.thumbnailUrl)
    }

    @Test
    fun parsesSearchAsBareArray() {
        val page = ThingiverseJson.parseSearch("""[{"id": 1, "name": "A"}]""")
        assertNull(page.total)
        assertEquals(listOf(1L), page.items.map { it.id })
    }

    @Test
    fun parsesThingDetail() {
        val t = ThingiverseJson.parseThing(
            """{"id": 9, "name": "Suporte", "license": "Creative Commons - Attribution", "public_url": "https://www.thingiverse.com/thing:9",
               "creator": {"name": "ana"}, "description": "desc", "preview_image": "https://cdn.thingiverse.com/p.jpg", "new_field": [1,2]}""",
        )
        assertEquals(9L, t.id)
        assertEquals("Creative Commons - Attribution", t.license)
        assertEquals("ana", t.creator)
        assertEquals("https://cdn.thingiverse.com/p.jpg", t.thumbnailUrl)
    }

    @Test(expected = ThingiverseException::class)
    fun thingWithoutIdFails() {
        ThingiverseJson.parseThing("""{"name": "x"}""")
    }

    @Test(expected = ThingiverseException::class)
    fun malformedJsonFails() {
        ThingiverseJson.parseSearch("<html>erro</html>")
    }

    @Test
    fun parsesFilesAndSupportedFormats() {
        val files = ThingiverseJson.parseFiles(
            """[
              {"id": 1, "name": "parte_a.STL", "size": 123456, "download_url": "https://api.thingiverse.com/files/1/download",
               "default_image": {"url": "https://cdn.thingiverse.com/f1.jpg"}},
              {"id": 2, "name": "projeto.3mf", "size": "999", "direct_url": "https://cdn.thingiverse.com/assets/x.3mf"},
              {"id": 3, "name": "LEIAME.pdf", "download_url": "http://inseguro/3"},
              {"name": "sem id"}
            ]""",
        )
        assertEquals(listOf(1L, 2L, 3L), files.map { it.id })
        assertTrue(files[0].supported)
        assertEquals(123456L, files[0].sizeBytes)
        assertEquals("https://cdn.thingiverse.com/f1.jpg", files[0].thumbnailUrl)
        assertEquals(999L, files[1].sizeBytes)
        assertEquals("https://cdn.thingiverse.com/assets/x.3mf", files[1].downloadUrl)
        assertFalse(files[2].supported)
        assertNull("download http é descartado", files[2].downloadUrl)
        assertEquals(1, ThingiverseJson.parseFiles("""{"files": [{"id": 5, "name": "a.obj"}]}""").size)
    }

    @Test
    fun errorMessagesForAuthAndRateLimit() {
        assertTrue(ThingiverseJson.errorMessage(401).contains("Token do Thingiverse"))
        assertTrue(ThingiverseJson.errorMessage(429).contains("Limite"))
        assertTrue(ThingiverseJson.errorMessage(503).contains("503"))
    }
}
