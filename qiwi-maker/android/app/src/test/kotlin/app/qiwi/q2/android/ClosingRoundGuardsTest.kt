package app.qiwi.q2.android

import app.qiwi.q2.android.ui.components.DomainIcons
import app.qiwi.q2.android.ui.devices.printerPageTabs
import app.qiwi.q2.model.AppText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Guardas da rodada de fechamento: fluxo único de impressão, WebView sem modo escuro forçado e conjunto de ícones. */
class ClosingRoundGuardsTest {
    private val roots = listOfNotNull(System.getenv("QIWI_REPO"), "../../..", "../..", ".")
    private fun file(rel: String): File? = roots.map { File(it, rel) }.firstOrNull { it.exists() }
    private val main = "android/app/src/main/kotlin/app/qiwi/q2/android"
    private fun text(rel: String): String? = file(rel)?.takeIf { it.isFile }?.readText()

    @Test
    fun thereIsNoPrepareScreenOrRouteAnymore() {
        val nav = text("$main/ui/navigation/QiwiNavHost.kt")
        assumeTrue(nav != null)
        assertFalse(nav!!.contains("PrepareScreen"))
        assertFalse(nav.contains("\"prepare"))
        assertFalse(nav.contains("Routes.prepare"))
        assertTrue(file("$main/ui/prepare/PrepareScreen.kt") == null)
        // Todo ponto que abria a tela Preparar abre a folha.
        assertTrue(nav.contains("onPrepare = { container.intake.requestQuickPrint(it) }"))
        assertTrue(nav.contains("onPrepareAgain = { container.intake.requestQuickPrint(it) }"))
    }

    @Test
    fun thePrintWorkspaceKeepsItsDestinationAndAdvancedOptions() {
        val sheet = text("$main/ui/prepare/QuickPrintSheet.kt")
        assumeTrue(sheet != null)
        assertTrue(sheet!!.contains("MatchFilamentSection("))
        assertTrue(sheet.contains("PrintToggles("))
        assertTrue(sheet.contains("PrepareMoreOptions("))
        assertTrue(sheet.contains("PrepareDestination("))
        assertTrue(sheet.contains("print_start_button"))
        assertFalse("o botão Mudar opções some", sheet.contains("Mudar opções"))
        val opts = text("$main/ui/prepare/PrepareOptions.kt")!!
        assertTrue(opts.contains("more_options") && opts.contains("Preparar em") && opts.contains("Arquivo pronto"))
        val destination = text("$main/ui/prepare/PrintWorkspace.kt")!!
        assertTrue(destination.contains("Tipo de mesa") && destination.contains("QidiProductImage("))
        // A nozzle selector without a matching engine/hardware profile gave a false promise.
        assertFalse(opts.contains("Bico"))
        // Suportes são automáticos (projeto ou análise da peça), sem interruptor manual.
        assertFalse(opts.contains("supports_switch"))
    }

    /** Causa provada da "tela preta": tema escuro do app + FORCE_DARK_AUTO do WebView; agora fundo branco e sem escurecimento. */
    @Test
    fun catalogWebViewsNeverInheritTheDarkTheme() {
        val app = text("$main/catalog/WebAppearance.kt")
        assumeTrue(app != null)
        assertTrue(app!!.contains("FORCE_DARK_OFF") && app.contains("setBackgroundColor(BACKGROUND)") && app.contains("Color.WHITE"))
        assertTrue(text("$main/catalog/CatalogBrowserScreen.kt")!!.contains("WebAppearance.apply(wv)"))
        assertTrue(text("$main/catalog/feed/HiddenPageLoader.kt")!!.contains("WebAppearance.apply(wv)"))
        for (f in listOf("values", "values-night")) {
            val t = text("android/app/src/main/res/$f/themes.xml")!!
            assertTrue(t.contains("android:Theme.Material.NoActionBar")) // tema escuro: a origem do escurecimento automático
            assertFalse(t.contains("android:forceDarkAllowed")) // API 26 must not reference API 29 attributes.
            val modern = text("android/app/src/main/res/$f-v29/themes.xml")!!
            assertTrue(modern.contains("<item name=\"android:forceDarkAllowed\">false</item>"))
        }
    }

    @Test
    fun noGenericOrChildishIconsRemainInTheDomainPlaces() {
        val banned = listOf("Icons.Rounded.Build", "Icons.Rounded.Album", "Icons.Rounded.Air", "Icons.Rounded.Computer", "Icons.Rounded.PhoneAndroid", "Icons.Rounded.Cloud", "Icons.Rounded.AutoAwesome", "Icons.Rounded.Create")
        val dir = file("$main/ui")
        assumeTrue(dir != null)
        val hits = dir!!.walkTopDown().filter { it.extension == "kt" }.flatMap { f -> banned.filter { f.readText().contains(it) }.map { "${f.name}: $it" } }.toList()
        assertTrue("ícones antigos ainda em uso: $hits", hits.isEmpty())
    }

    @Test
    fun domainIconsAreWellFormedStrokeVectors() {
        val required = listOf("Nozzle", "Bed", "Chamber", "Spool", "Box", "Print3D", "Layers", "Slice", "Cube", "Cloud", "Computer", "Phone", "Camera", "Fan", "Heat")
        assertEquals(required.toSet(), DomainIcons.PATHS.keys)
        val ok = Regex("^[MmLlHhVvCcSsQqTtAaZz0-9 .,\\-]+$")
        DomainIcons.PATHS.forEach { (n, ps) ->
            assertTrue("$n sem caminhos", ps.isNotEmpty())
            ps.forEach { assertTrue("$n: caminho inválido $it", ok.matches(it) && it.startsWith("M")) }
        }
        listOf(DomainIcons.Nozzle, DomainIcons.Bed, DomainIcons.Chamber, DomainIcons.Spool, DomainIcons.Box, DomainIcons.Layers, DomainIcons.Slice, DomainIcons.Cube,
            DomainIcons.Cloud, DomainIcons.Computer, DomainIcons.Phone, DomainIcons.Camera, DomainIcons.Fan, DomainIcons.Heat, DomainIcons.print3d(true), DomainIcons.print3d(false))
            .forEach { assertNotNull(it); assertEquals(24f, it.viewportWidth, 0f) }
    }

    @Test
    fun iconAuditDocListsEveryDomainIcon() {
        val doc = text("docs/product/icon-audit.md")
        assumeTrue(doc != null)
        DomainIcons.PATHS.keys.forEach { assertTrue("faltou $it no icon-audit.md", doc!!.contains(it)) }
    }

    /**
     * Causa do CI 51 (placa 2): a unificação deixou DOIS seletores de placa na folha; o de PrepareDecisions só trocava o número
     * (sem descartar o arquivo da placa 1 nem preparar), e os testes tocavam em "Placa 2" por descrição. Agora há um só,
     * e ele passa por vm.selectPlate (descarta o arquivo anterior e prepara).
     */
    @Test
    fun thereIsExactlyOnePlatePickerAndItDiscardsThePreviousFile() {
        val opts = text("$main/ui/prepare/PrepareOptions.kt")
        val sheet = text("$main/ui/prepare/QuickPrintSheet.kt")
        val vm = text("$main/ui/prepare/PrepareViewModel.kt")
        assumeTrue(opts != null && sheet != null && vm != null)
        assertFalse(opts!!.contains("PlatePicker("))
        assertEquals(1, Regex("PlatePicker\\(").findAll(sheet!!).count())
        assertTrue(sheet.contains("vm.selectPlate(id)"))
        val fn = vm!!.substringAfter("fun selectPlate(id: Int) {").substringBefore("\n    }\n")
        assertTrue(fn.indexOf("clearGcode()") in 0 until fn.indexOf("setPlate(id)"))
        assertTrue(fn.indexOf("setPlate(id)") < fn.indexOf("slice()"))
    }

    @Test
    fun printerTabLabelsAreShortAndChipStripShowsItScrolls() {
        val dev = text("$main/ui/devices/PrinterDetailScreen.kt")
        val feed = text("$main/ui/models/CatalogFeedUi.kt")
        assumeTrue(dev != null && feed != null)
        assertEquals(listOf("Status", "Bobina", "Mover", "Outros"), printerPageTabs)
        val previous = AppText.resolve
        try {
            AppText.resolve = { "translated:$it" }
            assertEquals(listOf("translated:Status", "translated:Bobina", "translated:Mover", "translated:Outros"), printerPageTabs)
        } finally { AppText.resolve = previous }
        assertTrue(feed!!.contains("canScrollForward"))
    }
}
