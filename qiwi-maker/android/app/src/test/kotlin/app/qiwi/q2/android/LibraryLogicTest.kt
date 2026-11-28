package app.qiwi.q2.android

import app.qiwi.q2.android.data.db.ModelEntity
import app.qiwi.q2.android.data.export.ExportBuilder
import app.qiwi.q2.android.data.db.PrinterEntity
import app.qiwi.q2.android.library.InspectionJson
import app.qiwi.q2.android.library.InspectionSummary
import app.qiwi.q2.android.library.LibraryFilter
import app.qiwi.q2.android.library.LibraryQuery
import app.qiwi.q2.android.library.ModelMapper
import app.qiwi.q2.android.library.SourceFilter
import app.qiwi.q2.model.ModelFormat
import app.qiwi.q2.model.ModelSourceType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryLogicTest {

    private fun entity(
        id: String,
        title: String,
        source: ModelSourceType = ModelSourceType.LOCAL,
        author: String? = null,
        demo: Boolean = false,
        format: ModelFormat = ModelFormat.STL,
        localPath: String? = "/data/models/$id.stl",
    ) = ModelEntity(
        id = id, title = title, sourceType = source.name, canonicalUrl = null, externalId = null, profileId = null,
        author = author, license = null, format = format.name, localPath = localPath, sha256 = "ab$id", sizeBytes = 10,
        inspectionJson = null, isDemo = demo, notes = "", createdAt = 1, lastAccessedAt = 2,
    )

    private val models = listOf(
        entity("1", "Engrenagem helicoidal", author = "João"),
        entity("2", "Suporte de câmera", source = ModelSourceType.MAKERWORLD, format = ModelFormat.LINK_ONLY, localPath = null),
        entity("3", "Vaso", source = ModelSourceType.CREALITY, author = "Maria Ávila"),
        entity("4", "[Demo] Exemplo", source = ModelSourceType.DEMO, demo = true, localPath = null),
    ).map(ModelMapper::toDomain)

    @Test
    fun searchIsAccentAndCaseInsensitive() {
        val r = LibraryFilter.apply(models, emptySet(), LibraryQuery(text = "CAMERA"))
        assertEquals(listOf("2"), r.map { it.id })
        val byAuthor = LibraryFilter.apply(models, emptySet(), LibraryQuery(text = "avila"))
        assertEquals(listOf("3"), byAuthor.map { it.id })
        val bySource = LibraryFilter.apply(models, emptySet(), LibraryQuery(text = "makerworld"))
        assertEquals(listOf("2"), bySource.map { it.id })
    }

    @Test
    fun sourceFavoritesAndDemoFilters() {
        assertEquals(listOf("3"), LibraryFilter.apply(models, emptySet(), LibraryQuery(source = SourceFilter.CREALITY)).map { it.id })
        assertEquals(listOf("1", "3"), LibraryFilter.apply(models, setOf("1", "3"), LibraryQuery(favoritesOnly = true)).map { it.id })
        assertEquals(3, LibraryFilter.apply(models, emptySet(), LibraryQuery(showDemo = false)).size)
        assertEquals(3, LibraryFilter.apply(models, emptySet(), LibraryQuery()).size) // demonstração nunca aparece por padrão
    }

    @Test
    fun searchHistoryDedupesAndCaps() {
        var h = emptyList<String>()
        h = LibraryFilter.pushHistory(h, "vaso")
        h = LibraryFilter.pushHistory(h, "engrenagem")
        h = LibraryFilter.pushHistory(h, "VASO")
        h = LibraryFilter.pushHistory(h, "x") // curto demais
        assertEquals(listOf("VASO", "engrenagem"), h)
        repeat(20) { h = LibraryFilter.pushHistory(h, "termo$it") }
        assertEquals(8, h.size)
    }

    @Test
    fun mapperRoundTripAndFlags() {
        val e = entity("9", "Peça", source = ModelSourceType.PRINTABLES)
        val d = ModelMapper.toDomain(e)
        assertTrue(d.hasGeometry)
        assertFalse(d.isLinkOnly)
        assertEquals(e, ModelMapper.toEntity(d))
        val link = ModelMapper.toDomain(entity("10", "L", format = ModelFormat.LINK_ONLY, localPath = null))
        assertTrue(link.isLinkOnly)
        assertFalse(link.hasGeometry)
    }

    @Test
    fun mapperFallsBackOnUnknownEnums() {
        val e = entity("11", "X").copy(sourceType = "FUTURO", format = "XYZ")
        val d = ModelMapper.toDomain(e)
        assertEquals(ModelSourceType.GENERIC, d.source)
        assertEquals(ModelFormat.UNKNOWN, d.format)
    }

    @Test
    fun inspectionJsonRoundTrip() {
        val s = InspectionSummary(
            kind = "3mf", targetProfileId = "qidi-q2", plateIds = listOf(1, 2), objectCount = 3, application = "BambuStudio-01.09",
            sourcePrinterModel = "Bambu Lab X1 Carbon", sourceNozzleMm = 0.4, isForeignPrinter = true, embeddedGcodePlates = listOf(1),
            parametersToReplace = listOf("Máquina"), filamentColors = listOf("#FF0000", "#00FF00"), warnings = listOf("aviso"),
            inspectedAtMillis = 123L,
        )
        assertEquals(s, InspectionJson.decode(InspectionJson.encode(s)))
        assertEquals(2, s.distinctColorCount)
        assertNull(InspectionJson.decode("{não é json"))
        assertNull(InspectionJson.decode(null))
    }

    @Test
    fun legacyDemoModelsNeverShowInTheLibrary() {
        // O app não semeia mais demonstração; restos de versões antigas ficam fora das listas até a limpeza.
        val models = listOf(entity("real", "Real", demo = false), entity("old-demo", "[Demo] Velho", demo = true)).map { ModelMapper.toDomain(it) }
        val shown = LibraryFilter.apply(models, emptySet(), LibraryQuery())
        assertEquals(listOf("real"), shown.map { it.id })
    }

    @Test
    fun exportHasSchemaAndNoSecrets() {
        val printer = PrinterEntity(
            id = "p1", name = "Q2", host = "192.168.0.50", port = 7125, fingerprint = "moonraker:q2", firmware = null,
            lastSeenAt = null, lastProbeJson = null, hasApiKey = true, isSimulated = false, createdAt = 1,
        )
        val json = ExportBuilder.build(
            models = listOf(entity("1", "Peça")), collections = emptyList(), crossRefs = emptyList(), favorites = emptyList(),
            printers = listOf(printer), history = emptyList(), appVersion = "0.1.0", nowMillis = 5,
        )
        val root = Json.parseToJsonElement(json).jsonObject
        assertEquals("1", root["schemaVersion"]!!.jsonPrimitive.content)
        assertNotNull(root["dataSha256"])
        val data = root["data"]!!.jsonObject
        val m = data["models"]!!.jsonArray[0].jsonObject
        assertNull("caminho local não é exportado", m["localPath"])
        assertEquals("true", m["hasLocalFile"]!!.jsonPrimitive.content)
        val p = data["printers"]!!.jsonArray[0].jsonObject
        assertEquals("true", p["hasApiKey"]!!.jsonPrimitive.content)
        assertFalse(json.contains("apiKey\":\"") || json.lowercase().contains("x-api-key"))
    }
}
