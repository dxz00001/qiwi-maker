package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.BlockLog
import app.qiwi.q2.android.catalog.CatalogRules
import app.qiwi.q2.android.catalog.NavDecision
import app.qiwi.q2.android.catalog.ThingiverseJson
import app.qiwi.q2.android.data.db.MigrationSql
import app.qiwi.q2.android.data.db.ModelEntity
import app.qiwi.q2.android.data.db.SpoolEntity
import app.qiwi.q2.android.data.repo.HistoryDetails
import app.qiwi.q2.android.data.repo.HistoryFilter
import app.qiwi.q2.android.data.repo.SpoolRules
import app.qiwi.q2.android.data.settings.PrinterSpoolCodec
import app.qiwi.q2.android.library.FeedMode
import app.qiwi.q2.android.library.FeedRules
import app.qiwi.q2.android.library.LibraryFilter
import app.qiwi.q2.android.library.ModelMapper
import app.qiwi.q2.android.library.SortOrder
import app.qiwi.q2.android.library.ThreeMfImages
import app.qiwi.q2.android.printer.PrintTimes
import app.qiwi.q2.android.printer.TempText
import app.qiwi.q2.android.ui.components.DesignMath
import app.qiwi.q2.android.ui.components.KiwiSeeds
import app.qiwi.q2.android.ui.me.SpoolForm
import app.qiwi.q2.model.DataOrigin
import app.qiwi.q2.model.JobState
import app.qiwi.q2.model.ModelFormat
import app.qiwi.q2.model.PrinterSnapshot
import app.qiwi.q2.model.PrinterState
import app.qiwi.q2.model.Temperature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.ZoneOffset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class RedesignLogicTest {

    @Test
    fun migration2to3CreatesSpoolsExactlyLikeRoom() {
        val sql = MigrationSql.v2ToV3().single()
        assertTrue(sql.startsWith("CREATE TABLE IF NOT EXISTS `spools`"))
        listOf(
            "`id` TEXT NOT NULL", "`material` TEXT NOT NULL", "`brand` TEXT NOT NULL", "`colorHex` TEXT NOT NULL",
            "`initialGrams` REAL NOT NULL", "`remainingGrams` REAL NOT NULL", "`pricePerKg` REAL,", "`filamentPreset` TEXT,",
            "`notes` TEXT NOT NULL", "`createdAt` INTEGER NOT NULL", "`updatedAt` INTEGER NOT NULL", "PRIMARY KEY(`id`)",
        ).forEach { assertTrue(it, sql.contains(it)) }
        // Toda propriedade da entidade tem coluna.
        SpoolEntity::class.java.declaredFields.map { it.name }.filter { it != "Companion" && !it.startsWith("$") }.forEach {
            assertTrue("coluna $it", sql.contains("`$it`"))
        }
    }

    private fun spool(initial: Double = 1000.0, remaining: Double = 400.0) =
        SpoolEntity("s", "PLA", "QIDI", "#8BD320", initial, remaining, 120.0, null, "", 1, 1)

    @Test
    fun spoolRules() {
        assertEquals(350.0, SpoolRules.deduct(400.0, 50.0), 0.0)
        assertEquals(0.0, SpoolRules.deduct(30.0, 50.0), 0.0)
        assertEquals(400.0, SpoolRules.deduct(400.0, -10.0), 0.0)
        assertEquals(600.0, SpoolRules.usedGrams(spool()), 0.0)
        assertEquals(0.4f, SpoolRules.fraction(spool()), 0.001f)
        assertEquals(0f, SpoolRules.fraction(spool(initial = 0.0, remaining = 0.0)), 0f)
        assertEquals("1,2 kg", SpoolRules.grams(1200.0))
        assertEquals("350 g", SpoolRules.grams(350.4))
        assertNull(SpoolRules.validate("PLA", "#FFAA00", 1000.0, 1000.0, 99.9))
        assertTrue(SpoolRules.validate("PLA", "FFAA00", 1000.0, 10.0, null) != null)
        assertTrue(SpoolRules.validate("PLA", "#FFAA00", 1000.0, 1200.0, null) != null)
        assertTrue(SpoolRules.validate("", "#FFAA00", 1000.0, 10.0, null) != null)
        assertTrue(SpoolRules.validate("PLA", "#FFAA00", 1000.0, 10.0, -1.0) != null)
        assertEquals(99.9, SpoolForm.number("99,9")!!, 0.0001)
        assertNull(SpoolForm.number("abc"))
    }

    @Test
    fun printerSpoolCodec() {
        val m = mapOf("p-1" to "s-1", "p-2" to "s-2")
        assertEquals(m, PrinterSpoolCodec.decode(PrinterSpoolCodec.encode(m)))
        assertEquals(emptyMap<String, String>(), PrinterSpoolCodec.decode(null))
        assertEquals(mapOf("ok" to "v"), PrinterSpoolCodec.decode("ok=v;bad;x=y=z;;=v;a b=c"))
        assertEquals("", PrinterSpoolCodec.encode(mapOf("a;b" to "c")))
    }

    @Test
    fun designMath() {
        assertEquals("JS", DesignMath.initials("João Silva"))
        assertEquals("MA", DesignMath.initials("maria"))
        assertEquals("Q", DesignMath.initials("  "))
        assertEquals(0xFF8BD320, DesignMath.parseHex("#8bd320"))
        assertNull(DesignMath.parseHex("#12"))
        assertEquals("#8BD320", DesignMath.toHex(0xFF8BD320))
        assertTrue(DesignMath.hueOf("x") in 0f..359f)
        assertEquals(DesignMath.hueOf("abc"), DesignMath.hueOf("abc"), 0f)
        val seeds = KiwiSeeds.points(400f, 300f)
        assertEquals(4 * 18, seeds.size)
        assertTrue(KiwiSeeds.points(0f, 10f).isEmpty())
    }

    private fun model(id: String, created: Long, accessed: Long, size: Long?, path: String?, title: String) = ModelMapper.toDomain(
        ModelEntity(id, title, "LOCAL", null, null, null, null, null, "STL", path, "sha$id", size, null, false, "", created, accessed),
    )

    @Test
    fun sortSectionsAndFeed() {
        val a = model("a", created = 1, accessed = 30, size = 10, path = "/a", title = "Zebra")
        val b = model("b", created = 3, accessed = 10, size = 99, path = null, title = "Árvore")
        val c = model("c", created = 2, accessed = 20, size = null, path = "/c", title = "banco")
        val all = listOf(a, b, c)
        assertEquals(listOf("a", "c", "b"), LibraryFilter.sort(all, SortOrder.RECENT).map { it.id })
        assertEquals(listOf("b", "c", "a"), LibraryFilter.sort(all, SortOrder.NEWEST).map { it.id })
        assertEquals(listOf("b", "c", "a"), LibraryFilter.sort(all, SortOrder.NAME).map { it.id })
        assertEquals(listOf("b", "a", "c"), LibraryFilter.sort(all, SortOrder.SIZE).map { it.id })
        val sec = LibraryFilter.sections(all, setOf("c"), showDemo = true)
        assertEquals(listOf("c"), sec.favorites.map { it.id })
        assertEquals(listOf("c", "a"), sec.imported.map { it.id })
        assertEquals(listOf("c", "a", "b"), FeedRules.apply(FeedMode.FOR_YOU, all, setOf("c")).map { it.id })
        assertEquals(listOf("c"), FeedRules.apply(FeedMode.FAVORITES, all, setOf("c")).map { it.id })
        assertEquals(listOf("c", "a"), FeedRules.apply(FeedMode.IMPORTED, all, emptySet()).map { it.id })
        assertTrue(FeedRules.aspectFor("x") in setOf(1f, 0.8f, 1.25f))
        assertEquals(FeedRules.aspectFor("same"), FeedRules.aspectFor("same"), 0f)
    }

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> entries.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
        return out.toByteArray()
    }

    @Test
    fun threeMfPlateImages() {
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10, 0, 0)
        val data = zip(
            "Metadata/plate_2.png" to png,
            "Metadata/plate_1.png" to png,
            "Metadata/plate_3.png" to "não é png".toByteArray(),
            "Metadata/top_1.png" to png,
            "3D/3dmodel.model" to "<model/>".toByteArray(),
        )
        val imgs = ThreeMfImages.plateImages(ByteArrayInputStream(data))
        assertEquals(listOf(1, 2), imgs.keys.toList())
        assertEquals(1, ThreeMfImages.plateImages(ByteArrayInputStream(data), maxImages = 1).size)
        assertTrue(ThreeMfImages.plateImages(ByteArrayInputStream(data), maxBytesEach = 4).isEmpty())
        assertEquals("abc_3mf", ThreeMfImages.cacheKey("abc", ModelFormat.THREE_MF, 1, 2))
        assertTrue(ThreeMfImages.cacheKey("abc", ModelFormat.STL, 0x111, 0x222)!!.contains("111"))
        assertNull(ThreeMfImages.cacheKey("abc", ModelFormat.LINK_ONLY, 1, 2))
    }

    private fun snap(progress: Double?, elapsed: Double?) = PrinterSnapshot(
        PrinterState.PRINTING, null, null, null, null, null, progress, "a.gcode", elapsed, null, null, null, 0L, DataOrigin.LIVE,
    )

    @Test
    fun printTimesAndTemps() {
        assertEquals(3600L, PrintTimes.remainingSec(snap(0.5, 3600.0)))
        assertNull(PrintTimes.remainingSec(snap(null, 3600.0)))
        assertNull(PrintTimes.remainingSec(snap(0.0, 3600.0)))
        assertNull(PrintTimes.remainingSec(snap(1.0, 3600.0)))
        val noonUtc = 1_767_268_800_000L // 2026-01-01T12:00Z
        assertEquals("termina às 14:37", PrintTimes.finishLabel(noonUtc, 2 * 3600L + 37 * 60, ZoneOffset.UTC))
        assertEquals("termina amanhã às 02:00", PrintTimes.finishLabel(noonUtc, 14 * 3600L, ZoneOffset.UTC))
        assertEquals("–", TempText.current(null))
        assertEquals("sem sensor", TempText.target(null))
        assertEquals("215 °C", TempText.current(Temperature(214.6, 215.0)))
        assertEquals("alvo 215 °C", TempText.target(Temperature(214.6, 215.0)))
        assertEquals("desligado", TempText.target(Temperature(25.0, 0.0)))
    }

    @Test
    fun historyFiltersAndDetails() {
        assertTrue(HistoryFilter.SLICED.matches(JobState.PREVIEW_READY.name))
        assertTrue(HistoryFilter.SENT.matches(JobState.UPLOADED.name))
        assertFalse(HistoryFilter.SENT.matches(JobState.PREVIEW_READY.name))
        val d = HistoryDetails.parse("motor=orca-cli@pc 2.3; qualidade=balanced; experimental=true; lixo; =x")
        assertEquals(listOf("Motor" to "orca-cli@pc 2.3", "Qualidade" to "balanced", "Experimental" to "sim"), d)
    }

    @Test
    fun intentFallbackAndModelPages() {
        val ok = "intent://open?x=1#Intent;scheme=makerworld;package=com.bambulab;S.browser_fallback_url=https%3A%2F%2Fmakerworld.com%2Fpt%2Fmodels%2F123;end"
        assertEquals("https://makerworld.com/pt/models/123", CatalogRules.intentFallback(ok))
        assertEquals(NavDecision.Redirect("https://makerworld.com/pt/models/123"), CatalogRules.decide(ok))
        assertNull(CatalogRules.intentFallback("intent://x#Intent;S.browser_fallback_url=http%3A%2F%2Fx.com;end"))
        assertNull(CatalogRules.intentFallback("intent://x#Intent;S.browser_fallback_url=https%3A%2F%2F192.168.0.5%2F;end"))
        assertNull(CatalogRules.intentFallback("intent://x#Intent;package=a;end"))
        assertTrue(CatalogRules.decide("intent://x#Intent;package=a;end") is NavDecision.Block)
        assertTrue(CatalogRules.decide("market://details?id=x") is NavDecision.Block)
        assertTrue(CatalogRules.isModelPage("https://makerworld.com/pt/models/123456-suporte"))
        assertFalse(CatalogRules.isModelPage("https://makerworld.com/pt"))
        assertFalse(CatalogRules.isModelPage("https://exemplo.com/x"))
        assertFalse(CatalogRules.isModelPage(null))
    }

    @Test
    fun blockLogKeepsLast50WithoutQueries() {
        val log = BlockLog(capacity = 50)
        repeat(60) { log.add(BlockLog.Kind.BLOCKED_REQUEST, "http://192.168.0.$it/api?token=SEGREDO$it", "LAN", atMillis = it.toLong()) }
        val snap = log.snapshot()
        assertEquals(50, snap.size)
        assertEquals(59L, snap.first().atMillis)
        assertEquals(10L, snap.last().atMillis)
        assertFalse(snap.any { it.detail.contains("SEGREDO") })
        assertEquals("http://192.168.0.59/api?…", snap.first().detail)
        log.add(BlockLog.Kind.CONSOLE_ERROR, "Uncaught TypeError: x?.y is undefined")
        assertTrue(log.snapshot().first().detail.contains("x?.y"))
        log.clear()
        assertTrue(log.snapshot().isEmpty())
    }

    @Test
    fun thingiverseLikeCount() {
        val page = ThingiverseJson.parseSearch("""[{"id": 1, "name": "A", "like_count": 42}, {"id": 2, "name": "B", "like_count": "7"}, {"id": 3, "name": "C"}]""")
        assertEquals(listOf(42, 7, null), page.items.map { it.likeCount })
    }
}
