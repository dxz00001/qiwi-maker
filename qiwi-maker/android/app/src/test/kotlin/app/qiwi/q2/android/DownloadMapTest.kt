package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.feed.DownloadMap
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Capturar mapa de download": nada pessoal sai, só estrutura. Entrada SINTÉTICA (capture-map.js na página sintética). */
class DownloadMapTest {
    private fun res(name: String) = requireNotNull(requireNotNull(javaClass.classLoader).getResource("sites/makerworld/$name")).readText()

    @Test
    fun syntheticCaptureKeepsStructureAndDropsPersonalData() {
        val out = requireNotNull(DownloadMap.render(res("capture-raw.synthetic.json")))
        // Estrutura útil continua.
        assertTrue(out.contains("Aberto em Bambu Handy"))
        assertTrue(out.contains("mw-btn-arrow"))
        assertTrue(out.contains("Baixar arquivos STL/CAD"))
        assertTrue(out.contains("\"designExtension\""))
        assertTrue(out.contains("qiwi.test/api/v1/design-service/instance/{id}/f3mf"))
        assertTrue(out.contains("\"ext\": \"stl\""))
        // Nada pessoal ou secreto.
        assertFalse(out.contains("fulano@example.com"))
        assertFalse(out.contains("autor-ficticio"))
        assertFalse(out.contains("SEGREDO"))
        assertFalse(out.contains("1700002"))
        assertTrue(out.contains("\"url\": \"https://qiwi.test/pt/models/{id}\""))
    }

    @Test
    fun scrubsTextPathsKeysAndSchema() {
        assertEquals("Baixar para <email>", DownloadMap.scrubText("Baixar   para fulano.silva@mail.com"))
        assertEquals("por @<nome>", DownloadMap.scrubText("por @joao_3d"))
        assertEquals("pedido <n>", DownloadMap.scrubText("pedido 12345678"))
        assertEquals("<token>", DownloadMap.scrubText("eyJhbGciOiJIUzI1NiJ9abcdefghijkl"))
        assertEquals("www.crealitycloud.com/api/cxy/v3/model/fileListPage", DownloadMap.scrubPath("www.crealitycloud.com/api/cxy/v3/model/fileListPage?x=1"))
        assertEquals("a.com/u/{id}/{id}/x", DownloadMap.scrubPath("https://a.com/u/6839d106d9bc4f366d12f49c/12345/x#frag"))
        assertNull(DownloadMap.scrubPath("bad host!/x"))
        assertEquals("3mf-list_<id>", DownloadMap.scrubKey("3mf-list_6839d106d9bc4f366d12f49c"))
        assertEquals("op-btn main", DownloadMap.scrubClass("op-btn main 12345678x"))
        // Valores no lugar de tipos são descartados.
        val schema = Json.parseToJsonElement("""{"user":{"email":"a@b.com","name":"string"},"list":[{"id":"number"}],"n":3}""")
        val clean = DownloadMap.scrubSchema(schema) as JsonObject
        assertEquals(JsonObject(mapOf("name" to JsonPrimitive("string"))), clean["user"])
        assertEquals(JsonArray(listOf(JsonObject(mapOf("id" to JsonPrimitive("number"))))), clean["list"])
        assertFalse("n" in clean)
    }

    @Test
    fun personalClassesHideTextAndBadInputIsNull() {
        val raw = """{"url":"https://x.com/m/1?token=a","clickables":[{"tag":"div","text":"Maria Souza","cls":"author-name"},
            {"tag":"button","text":"Download","cls":"btn"}],"fileLinks":[{"host":"cdn.x.com","ext":"exe"},{"host":"cdn.x.com","ext":"STL"}],
            "data":{},"endpoints":["api.x.com/v1/files?sig=abc"]}"""
        val o = requireNotNull(DownloadMap.sanitize(raw))
        val txt = o.toString()
        assertFalse(txt.contains("Maria"))
        assertFalse(txt.contains("token") || txt.contains("sig="))
        assertFalse(txt.contains("exe"))
        assertTrue(txt.contains("\"ext\":\"stl\""))
        assertEquals("https://x.com/m/1", (o["url"] as JsonPrimitive).content)
        assertNull(DownloadMap.sanitize("not json"))
        assertNull(DownloadMap.sanitize(null))
        assertTrue(Json.parseToJsonElement(DownloadMap.render(raw)!!).jsonObject.containsKey("qiwiDownloadMap"))
    }
}
