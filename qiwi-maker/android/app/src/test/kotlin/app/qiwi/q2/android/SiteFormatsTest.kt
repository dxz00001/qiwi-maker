package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.ArchivePicker
import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.DownloadValidator
import app.qiwi.q2.android.catalog.DownloadVerdict
import app.qiwi.q2.android.catalog.FileSniffer
import app.qiwi.q2.android.catalog.SniffKind
import app.qiwi.q2.android.catalog.ZipEntryInfo
import app.qiwi.q2.android.catalog.feed.ButtonCandidate
import app.qiwi.q2.android.catalog.feed.DownloadButtons
import app.qiwi.q2.android.catalog.feed.DownloadChoice
import app.qiwi.q2.android.catalog.feed.DownloadKind
import app.qiwi.q2.android.catalog.feed.SiteTestReport
import app.qiwi.q2.android.catalog.feed.SiteTestRow
import app.qiwi.q2.android.catalog.feed.SiteTestStatus
import app.qiwi.q2.android.slicer.QualityKey
import app.qiwi.q2.android.ui.prepare.EngineWarnings
import app.qiwi.q2.android.ui.prepare.ProjectFilament
import app.qiwi.q2.android.ui.prepare.ProjectHints
import app.qiwi.q2.android.ui.prepare.ProjectHintsParser
import app.qiwi.q2.android.ui.prepare.StageText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Escolha do arquivo por site (HTML de exemplo plausível), OBJ, sugestões do projeto e relatório do teste. */
class SiteFormatsTest {

    /** Simula o download.js: botões/links visíveis com rótulo (texto + aria-label) e href. */
    private fun buttonsFrom(html: String): List<ButtonCandidate> {
        val re = Regex("""<(button|a)\b([^>]*)>([\s\S]*?)</\1>""", RegexOption.IGNORE_CASE)
        return re.findAll(html).mapIndexed { i, m ->
            val attrs = m.groupValues[2]
            val aria = Regex("""aria-label="([^"]*)"""").find(attrs)?.groupValues?.get(1).orEmpty()
            val href = Regex("""href="([^"]*)"""").find(attrs)?.groupValues?.get(1)
            val text = m.groupValues[3].replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim()
            ButtonCandidate(i, "$aria $text".trim(), href, attrs.contains("disabled"))
        }.filter { b ->
            // mesmo filtro do download.js
            Regex("download|baixar|descargar|open in bambu studio|abrir no bambu studio|\\.3mf|\\.stl|\\.obj|\\.zip", RegexOption.IGNORE_CASE).containsMatchIn(b.label) ||
                Regex("\\.(3mf|stl|obj|zip)(\\?|$)", RegexOption.IGNORE_CASE).containsMatchIn(b.href.orEmpty())
        }.toList()
    }

    private fun clicked(choice: DownloadChoice): String = when (choice) {
        is DownloadChoice.Click -> choice.button.candidate.label
        is DownloadChoice.Direct -> choice.url
        is DownloadChoice.Ask -> "ASK:" + choice.options.size
        DownloadChoice.None -> "NONE"
    }

    @Test
    fun makerWorldPrefers3mfAndIgnoresOpenInBambuStudio() {
        val html = """
            <div class="split"><button>Open in Bambu Studio</button><button aria-label="mais opções" class="arrow"></button></div>
            <ul role="menu"><li><button>Baixar 3MF</button></li><li><button>Baixar arquivos STL/CAD</button></li></ul>
            <a href="/pt/models/123">Ver perfil</a><button>Comprar com pontos</button>""".trimIndent()
        assertEquals("Baixar 3MF", clicked(DownloadButtons.choose(buttonsFrom(html))))
        val noMf = """<button>Open in Bambu Studio</button><button>Baixar arquivos STL/CAD</button>"""
        assertEquals("Baixar arquivos STL/CAD", clicked(DownloadButtons.choose(buttonsFrom(noMf))))
        // Só "Abrir no Bambu Studio": é o último recurso (o app captura o link do arquivo).
        val only = DownloadButtons.choose(buttonsFrom("""<button>Open in Bambu Studio</button>"""))
        assertTrue(only is DownloadChoice.Click && only.button.kind == DownloadKind.SLICER_APP)
    }

    @Test
    fun printablesTakesModelFileThenZip() {
        val files = """
            <section class="files">
              <a href="https://files.printables.com/media/prints/55/stls/suporte_fone.stl">suporte_fone.stl</a>
              <a href="https://files.printables.com/media/prints/55/3mf/suporte_fone.3mf">suporte_fone.3mf</a>
              <button>Download all model files</button>
            </section>""".trimIndent()
        assertEquals("https://files.printables.com/media/prints/55/3mf/suporte_fone.3mf", clicked(DownloadButtons.choose(buttonsFrom(files))))
        val stlOnly = """<a href="https://files.printables.com/media/prints/55/stls/a.stl">a.stl</a><button>Download all model files</button>"""
        assertEquals("https://files.printables.com/media/prints/55/stls/a.stl", clicked(DownloadButtons.choose(buttonsFrom(stlOnly))))
        val zipOnly = DownloadButtons.choose(buttonsFrom("""<button>Download all model files</button>"""))
        assertTrue(zipOnly is DownloadChoice.Click && zipOnly.button.kind == DownloadKind.ZIP)
    }

    @Test
    fun crealityCloudDownloadsModelFile() {
        val html = """<button class="download-btn">Download</button><a href="https://file2-cdn.creality.com/model/cubo.stl?sig=x">cubo.stl</a>"""
        assertEquals("https://file2-cdn.creality.com/model/cubo.stl?sig=x", clicked(DownloadButtons.choose(buttonsFrom(html))))
        val generic = DownloadButtons.choose(buttonsFrom("""<button class="download-btn">Download</button>"""))
        assertTrue(generic is DownloadChoice.Click && generic.button.kind == DownloadKind.GENERIC)
        val mf = """<button>Download</button><button>Download 3MF</button>"""
        assertEquals("Download 3MF", clicked(DownloadButtons.choose(buttonsFrom(mf))))
    }

    @Test
    fun thingiverseUsesDownloadAllZipWithoutToken() {
        val html = """<a href="/thing:123/files">Files</a><button>Download All Files</button><a href="/thing:123/comments">Comments</a>"""
        val c = DownloadButtons.choose(buttonsFrom(html))
        assertTrue(c is DownloadChoice.Click && c.button.kind == DownloadKind.ZIP)
        // OBJ também entra (antes do ZIP)
        val obj = """<a href="https://cdn.thingiverse.com/assets/x/peca.obj">peca.obj</a><button>Download All Files</button>"""
        assertEquals("https://cdn.thingiverse.com/assets/x/peca.obj", clicked(DownloadButtons.choose(buttonsFrom(obj))))
    }

    @Test
    fun priorityOrderIsThreeMfStlObjZipGenericSlicer() {
        val order = listOf(DownloadKind.THREE_MF, DownloadKind.STL, DownloadKind.OBJ, DownloadKind.ZIP, DownloadKind.GENERIC, DownloadKind.SLICER_APP)
        assertEquals(order, order.sortedByDescending { it.priority })
        assertEquals(DownloadKind.OBJ, DownloadButtons.kindOf("modelo.obj", null))
        assertEquals(DownloadKind.ZIP, DownloadButtons.kindOf("Download all files (.zip)", null))
        assertEquals(DownloadKind.UNSUPPORTED, DownloadButtons.kindOf("Buy 3MF for $2", null))
    }

    // ------------------------------------------------------------ OBJ aceito

    @Test
    fun objIsAccepted() {
        val obj = "# exportado\nv 0 0 0\nv 1 0 0\nv 0 1 0\nf 1 2 3\n".toByteArray()
        assertEquals(SniffKind.OBJ, FileSniffer.sniff(obj, obj.size.toLong(), "peca.obj"))
        val dir = java.nio.file.Files.createTempDirectory("qiwi-obj").toFile()
        val f = File(dir, "x.bin").apply { writeBytes(obj) }
        val v = DownloadValidator.validate(f, "peca.obj", null, File(dir, "w"))
        assertTrue(v is DownloadVerdict.Ok && v.fileName.endsWith(".obj"))
        val ranked = ArchivePicker.rank(listOf(ZipEntryInfo("a.obj", 10, 5), ZipEntryInfo("a.stl", 10, 5), ZipEntryInfo("a.3mf", 10, 5))).map { it.name }
        assertEquals(listOf("a.3mf", "a.stl", "a.obj"), ranked)
    }

    // ------------------------------------------------------------ sugestões do projeto e avisos

    @Test
    fun projectHintsFromBambuSettings() {
        assertEquals(ProjectHints("PETG", 0.2, filaments = listOf(
            ProjectFilament(1, "PETG", null), ProjectFilament(2, "PETG", null),
        )), ProjectHintsParser.parse("""{"filament_type":["PETG","PETG"],"layer_height":"0.2"}"""))
        assertEquals(ProjectHints("PLA", 0.12, filaments = listOf(ProjectFilament(1, "PLA Basic", null))), ProjectHintsParser.parse("""{"filament_type":"PLA Basic","layer_height":0.12}"""))
        assertEquals(ProjectHints(null, 0.28, filaments = listOf(ProjectFilament(1, "Nylon", null))), ProjectHintsParser.parse("""{"filament_type":["Nylon"],"layer_height":"0,28"}"""))
        assertNull(ProjectHintsParser.parse("""{"outra":1}"""))
        assertNull(ProjectHintsParser.parse("lixo"))
        assertEquals(QualityKey.DETAILED, ProjectHintsParser.qualityFor(0.12))
        assertEquals(QualityKey.BALANCED, ProjectHintsParser.qualityFor(0.2))
        assertEquals(QualityKey.FAST, ProjectHintsParser.qualityFor(0.28))
        assertNull(ProjectHintsParser.qualityFor(null))
    }

    @Test
    fun engineWarningsBecomeShortChips() {
        val chips = EngineWarnings.chips(listOf(
            "O projeto é multicor; o celular imprime em uma cor.",
            "Volume negativo ignorado (modificador).",
            "A placa 2 não cabe na mesa da Q2.",
            "Observação muito comprida sobre o perfil de impressão escolhido pelo autor do modelo",
            "",
        ))
        assertEquals(listOf("Multicor → 1 cor", "Volume negativo ignorado", "Placa não cabe na mesa"), chips.take(3))
        assertTrue(chips[3].length <= 40 && chips[3].endsWith("…"))
    }

    // ------------------------------------------------------------ relatório do teste

    @Test
    fun reportHasNoLinksOrSecrets() {
        val rows = listOf(
            SiteTestRow(CatalogSource.MAKERWORLD, SiteTestStatus.OK, model = "Vaso | MakerWorld", format = "3MF", sizeBytes = 2_200_000, plates = 2, objects = 3, downloadMs = 4_200, prepareMs = 38_000, detail = "verificação OK, ~1h 2min"),
            SiteTestRow(CatalogSource.PRINTABLES, SiteTestStatus.LOGIN, model = "Suporte", detail = "precisa entrar em https://www.printables.com/login?token=abc"),
            SiteTestRow(CatalogSource.THINGIVERSE, SiteTestStatus.SKIPPED),
        )
        val text = SiteTestReport.format(rows, "0.1.0", "06/11/2026 10:00")
        assertTrue(text.contains("MakerWorld · Vaso · 3MF · 2,1 MB · 2 placa(s)/3 objeto(s) · download 4,2 s · preparo 38,0 s · OK"))
        assertTrue(text.contains("Printables") && text.contains("Precisa login") && text.contains("[link]"))
        assertFalse(text.contains("https://") || text.contains("token=") || text.contains("printables.com"))
        assertTrue(text.lines().first().startsWith("QIWI Maker 0.1.0"))
    }

    @Test
    fun stageTextHidesEngineNames() {
        assertEquals("Preparando…", StageText.friendly("Abrindo o motor (Kiri:Moto)"))
        assertEquals("Preparando…", StageText.friendly(null))
        assertEquals("Lendo o modelo…", StageText.friendly("Lendo o modelo"))
        assertEquals("Gerando as camadas…", StageText.friendly("Fatiando camadas"))
        assertEquals("Suportes", StageText.friendly("Suportes"))
    }
}
