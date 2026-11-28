package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.feed.CatalogItem
import app.qiwi.q2.android.printer.AppRouting
import app.qiwi.q2.android.ui.components.AvatarMath
import app.qiwi.q2.android.ui.devices.PrinterUiMath
import app.qiwi.q2.android.ui.me.WherePrepareSummary
import app.qiwi.q2.android.ui.models.ExploreLayout
import app.qiwi.q2.android.ui.models.Greeting
import app.qiwi.q2.android.ui.prepare.PrepareUiState
import app.qiwi.q2.android.ui.prepare.PrepareWhereRules
import app.qiwi.q2.android.ui.prepare.WhereStatus
import app.qiwi.q2.domain.slicing.EngineLocation
import app.qiwi.q2.domain.slicing.RouteDecision
import app.qiwi.q2.domain.slicing.RouteMode
import app.qiwi.q2.domain.slicing.SliceCapabilities
import app.qiwi.q2.domain.slicing.SliceFeature
import app.qiwi.q2.model.DataOrigin
import app.qiwi.q2.model.PrinterSnapshot
import app.qiwi.q2.model.PrinterState
import app.qiwi.q2.model.Temperature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lógica pura do redesenho "Kiwi Graphite Premium". */
class DesignV3LogicTest {

    // ------------------------------------------------------------ foto de perfil

    @Test
    fun centerSquareCropsTheMiddle() {
        assertEquals(AvatarMath.Square(500, 0, 3000), AvatarMath.centerSquare(4000, 3000))
        assertEquals(AvatarMath.Square(0, 500, 3000), AvatarMath.centerSquare(3000, 4000))
        assertEquals(AvatarMath.Square(0, 0, 512), AvatarMath.centerSquare(512, 512))
        assertEquals(AvatarMath.Square(0, 3, 1), AvatarMath.centerSquare(1, 7))
    }

    @Test
    fun sampleSizeKeepsAtLeastTargetPixels() {
        assertEquals(4, AvatarMath.sampleSize(4000, 3000))      // 3000/4 = 750 ≥ 512; /8 = 375 < 512
        assertEquals(1, AvatarMath.sampleSize(800, 600))
        assertEquals(1, AvatarMath.sampleSize(0, 600))
        assertTrue(minOf(4000, 3000) / AvatarMath.sampleSize(4000, 3000) >= AvatarMath.MAX_SIDE)
    }

    @Test
    fun outputNeverUpscalesAndCapsAt512() {
        assertEquals(512, AvatarMath.outputSide(3000))
        assertEquals(300, AvatarMath.outputSide(300))
        assertEquals(1, AvatarMath.outputSide(0))
    }

    @Test
    fun exifOrientationToRotation() {
        assertEquals(0, AvatarMath.exifRotation(1))
        assertEquals(90, AvatarMath.exifRotation(6))
        assertEquals(180, AvatarMath.exifRotation(3))
        assertEquals(270, AvatarMath.exifRotation(8))
        assertEquals(0, AvatarMath.exifRotation(0))
    }

    // ------------------------------------------------------------ Explorar

    @Test
    fun greetingByHourWithFirstName() {
        assertEquals("Bom dia, Ana", Greeting.of(8, "Ana Paula"))
        assertEquals("Boa tarde, Ana", Greeting.of(14, " Ana "))
        assertEquals("Boa noite", Greeting.of(23, ""))
        assertEquals("Boa noite, Rui", Greeting.of(3, "Rui"))
    }

    private fun item(s: CatalogSource, i: Int, img: Boolean = true) =
        CatalogItem(s, "$i", "Modelo $i", "https://x/$i", imageUrl = if (img) "https://img/$i" else null)

    @Test
    fun exploreLayoutHasNoRepeats() {
        val mw = (1..20).map { item(CatalogSource.MAKERWORLD, it) }
        val pr = (1..20).map { item(CatalogSource.PRINTABLES, it, img = it > 1) }
        val l = ExploreLayout.build(listOf(CatalogSource.MAKERWORLD to mw, CatalogSource.PRINTABLES to pr), withShelves = true)
        assertEquals(4, l.highlights.size)
        assertTrue(l.highlights.all { it.imageUrl != null })
        assertEquals(listOf(CatalogSource.MAKERWORLD, CatalogSource.PRINTABLES), l.shelves.map { it.source })
        assertEquals("Em alta no MakerWorld", l.shelves[0].title)
        val all = l.highlights + l.shelves.flatMap { it.items } + l.mosaic
        assertEquals(all.size, all.map { it.key }.toSet().size)
        assertEquals(40, all.size)
    }

    @Test
    fun singleSourceHasNoShelves() {
        val mw = (1..8).map { item(CatalogSource.MAKERWORLD, it) }
        val l = ExploreLayout.build(listOf(CatalogSource.MAKERWORLD to mw), withShelves = true)
        assertTrue(l.shelves.isEmpty())
        assertEquals(2, l.highlights.size)
        assertEquals(6, l.mosaic.size)
        assertTrue(ExploreLayout.build(emptyList(), true).mosaic.isEmpty())
    }

    @Test
    fun libraryShelfShowsLibraryImmediatelyAndHidesWhenEmpty() {
        assertEquals(listOf("r1", "s1", "g1", "g2"), ExploreLayout.libraryShelf(false, listOf("r1"), listOf("s1", "r1"), listOf("g1", "g2")))
        assertEquals(listOf("g1"), ExploreLayout.libraryShelf(true, listOf("r1"), emptyList(), listOf("g1")))
        assertTrue(ExploreLayout.libraryShelf(false, emptyList<String>(), emptyList(), emptyList()).isEmpty())
        assertEquals(ExploreLayout.LIBRARY_SHELF, ExploreLayout.libraryShelf(false, emptyList(), emptyList(), (1..40).map { "m$it" }).size)
    }

    // ------------------------------------------------------------ Impressora

    @Test
    fun printerUiMath() {
        assertEquals(0.5f, PrinterUiMath.heatFraction(Temperature(100.0, 200.0))!!, 0.001f)
        assertNull(PrinterUiMath.heatFraction(Temperature(25.0, 0.0)))
        assertEquals(1f, PrinterUiMath.heatFraction(Temperature(230.0, 220.0))!!, 0.001f)
        assertEquals("215°", PrinterUiMath.shortTemp(Temperature(214.6, 220.0)))
        assertEquals("–", PrinterUiMath.shortTemp(null))
        assertEquals(37, PrinterUiMath.percent(0.374))
        assertEquals("Camada 12/200", PrinterUiMath.layer(12, 200))
        assertEquals("Camada 3", PrinterUiMath.layer(3, null))
        assertNull(PrinterUiMath.layer(null, 10))
        val snap = PrinterSnapshot(PrinterState.PRINTING, "ready", null, null, null, null, 0.3, "a.gcode", 10.0, null, null, null, 1, DataOrigin.LIVE)
        assertTrue(PrinterUiMath.isJobActive(PrinterState.PRINTING, snap))
        assertFalse(PrinterUiMath.isJobActive(PrinterState.READY, snap))
    }

    // ------------------------------------------------------------ fatiar no celular

    @Test
    fun wherePrepareSummaryShowsPhone() {
        assertEquals("Este celular disponível", WherePrepareSummary.of(true, false, false))
        assertEquals("Este celular disponível", WherePrepareSummary.of(true, true, false))
        assertEquals("Meu PC", WherePrepareSummary.of(false, true, false))
        assertEquals("Configurar", WherePrepareSummary.of(false, false, false))
    }

    @Test
    fun pickerStatuses() {
        val s = PrepareUiState(phoneEngine = true, enginesAvailable = setOf(EngineLocation.PHONE))
        assertEquals(WhereStatus.AVAILABLE, PrepareWhereRules.status(RouteMode.PHONE, s))
        assertEquals(WhereStatus.NOT_CONFIGURED, PrepareWhereRules.status(RouteMode.HOME_SERVER, s))
        assertEquals(WhereStatus.NOT_CONFIGURED, PrepareWhereRules.status(RouteMode.CLOUD, s))
        assertEquals(WhereStatus.AVAILABLE, PrepareWhereRules.status(RouteMode.AUTO, s))
        assertEquals(WhereStatus.OFFLINE, PrepareWhereRules.status(RouteMode.HOME_SERVER, s.copy(serverUrl = "http://pc:7300")))
        assertEquals("Preparando neste celular", PrepareWhereRules.runningTitle(EngineLocation.PHONE))
    }

    private fun caps(loc: EngineLocation, available: Boolean) = SliceCapabilities(
        engineId = "e-$loc", engineVersion = "1", location = loc,
        features = setOf(SliceFeature.STL, SliceFeature.THREE_MF), validatedProfiles = emptySet(),
        available = available, requiresConsent = loc == EngineLocation.CLOUD,
    )

    @Test
    fun autoUsesPhoneWithoutAskingWhenNoPcNorCloud() {
        val req = setOf(SliceFeature.STL)
        val onlyPhone = listOf(caps(EngineLocation.PHONE, true), caps(EngineLocation.HOME_SERVER, false), caps(EngineLocation.CLOUD, false))
        val d = AppRouting.route(RouteMode.AUTO, "qidi-q2", req, onlyPhone, cloudConsentGiven = false, allowUnvalidated = false)
        assertTrue(d is RouteDecision.Use)
        d as RouteDecision.Use
        assertEquals(EngineLocation.PHONE, d.engine.location)
        assertTrue("continua experimental (início bloqueado)", d.experimental)
        // Desligado explicitamente: volta à regra estrita do core.
        assertTrue(AppRouting.route(RouteMode.AUTO, "qidi-q2", req, onlyPhone, false, false, phoneFallback = false) is RouteDecision.NoEngine)
        // Com PC disponível (não validado) e sem modo experimental: nada muda (allowlist do core).
        val withPc = listOf(caps(EngineLocation.PHONE, true), caps(EngineLocation.HOME_SERVER, true))
        assertTrue(AppRouting.route(RouteMode.AUTO, "qidi-q2", req, withPc, false, false) is RouteDecision.NoEngine)
        // Escolha manual de "Este celular" no seletor também usa o motor do aparelho (experimental).
        val manual = AppRouting.route(RouteMode.PHONE, "qidi-q2", req, withPc, false, false) as RouteDecision.Use
        assertEquals(EngineLocation.PHONE, manual.engine.location)
        assertTrue(manual.experimental)
        // Celular indisponível: nada para usar.
        val none = listOf(caps(EngineLocation.PHONE, false), caps(EngineLocation.HOME_SERVER, false))
        assertTrue(AppRouting.route(RouteMode.AUTO, "qidi-q2", req, none, false, false) is RouteDecision.NoEngine)
    }
}
