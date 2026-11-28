package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.ArchivePicker
import app.qiwi.q2.android.catalog.DownloadText
import app.qiwi.q2.android.catalog.DownloadValidator
import app.qiwi.q2.android.catalog.DownloadVerdict
import app.qiwi.q2.android.catalog.FallbackChain
import app.qiwi.q2.android.catalog.FileNames
import app.qiwi.q2.android.catalog.FileSniffer
import app.qiwi.q2.android.catalog.SafeZip
import app.qiwi.q2.android.catalog.SniffKind
import app.qiwi.q2.android.catalog.ThreeMfProbe
import app.qiwi.q2.android.catalog.UnsafeArchiveException
import app.qiwi.q2.android.catalog.ZipEntryInfo
import app.qiwi.q2.android.catalog.ZipLimits
import app.qiwi.q2.android.catalog.ZipNames
import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.feed.ButtonCandidate
import app.qiwi.q2.android.catalog.feed.CachedFeed
import app.qiwi.q2.android.catalog.feed.CatalogCacheCodec
import app.qiwi.q2.android.catalog.feed.CatalogItem
import app.qiwi.q2.android.catalog.feed.CatalogPage
import app.qiwi.q2.android.catalog.feed.DownloadButtons
import app.qiwi.q2.android.catalog.feed.DownloadChoice
import app.qiwi.q2.android.catalog.feed.DownloadKind
import app.qiwi.q2.android.catalog.feed.HiddenBlockRules
import app.qiwi.q2.android.catalog.feed.ReadinessPolicy
import app.qiwi.q2.android.util.Perf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Download certo (validação, ZIP seguro, plano B) e velocidade (extrair cedo, bloqueios, cache velho). */
class DownloadAndSpeedTest {

    // ------------------------------------------------------------ helpers

    private fun tmpDir(): File = java.nio.file.Files.createTempDirectory("qiwi-dl").toFile().also { it.deleteOnExit() }

    private fun stlBinary(triangles: Int = 12): ByteArray {
        val buf = ByteBuffer.allocate(84 + 50 * triangles).order(ByteOrder.LITTLE_ENDIAN)
        buf.position(80); buf.putInt(triangles)
        return buf.array()
    }

    private val MODEL_WITH_MESH = """<model><resources><object id="1"><mesh><vertices/><triangles/></mesh></object></resources></model>"""
    private val MODEL_NO_MESH = """<model><resources/><build/></model>"""

    private fun zipBytes(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> entries.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
        return out.toByteArray()
    }

    private fun threeMf(mesh: Boolean, gcode: Boolean = false): ByteArray = zipBytes(
        "[Content_Types].xml" to "<Types/>".toByteArray(),
        "3D/3dmodel.model" to (if (mesh) MODEL_WITH_MESH else MODEL_NO_MESH).toByteArray(),
        *(if (gcode) arrayOf("Metadata/plate_1.gcode" to "G1 X1".toByteArray()) else emptyArray()),
    )

    private fun file(dir: File, name: String, bytes: ByteArray) = File(dir, name).also { it.writeBytes(bytes) }

    // ------------------------------------------------------------ sniffing

    @Test
    fun sniffsContentNotExtension() {
        assertEquals(SniffKind.HTML, FileSniffer.sniff("<!DOCTYPE html><html><body>Erro</body></html>".toByteArray(), 40, "x.3mf"))
        assertEquals(SniffKind.HTML, FileSniffer.sniff("  <html>".toByteArray(), 8, "x.stl"))
        assertEquals(SniffKind.HTML, FileSniffer.sniff(ByteArray(100), 100, "x.3mf", "text/html; charset=utf-8"))
        assertEquals(SniffKind.THREE_MF_OR_ZIP, FileSniffer.sniff(threeMf(true), 500, "x.3mf"))
        val bin = stlBinary()
        assertEquals(SniffKind.STL_BINARY, FileSniffer.sniff(bin, bin.size.toLong(), "x.stl"))
        val ascii = "solid cubo\n facet normal 0 0 1\n  outer loop\n   vertex 0 0 0\n".toByteArray()
        assertEquals(SniffKind.STL_ASCII, FileSniffer.sniff(ascii, 4096, "x.stl"))
        assertEquals(SniffKind.EMPTY, FileSniffer.sniff(ByteArray(0), 0))
        assertEquals(SniffKind.GCODE, FileSniffer.sniff("; generated\nG1 X1 Y1\n".toByteArray(), 2000, "x.gcode"))
        assertEquals(SniffKind.UNKNOWN, FileSniffer.sniff("{\"error\":\"nope\"}".toByteArray(), 16, "x.stl"))
        assertTrue(FileSniffer.htmlLooksLikeLogin("<html><form>Sign in <input type=password></form>".toByteArray()))
        assertFalse(FileSniffer.htmlLooksLikeLogin("<html><body>404 not found</body></html>".toByteArray()))
    }

    // ------------------------------------------------------------ ZIP seguro

    @Test
    fun zipSlipNamesAreRejected() {
        assertTrue(ZipNames.isSafe("modelos/cubo.stl"))
        assertFalse(ZipNames.isSafe("../evil.stl"))
        assertFalse(ZipNames.isSafe("a/../../evil.stl"))
        assertFalse(ZipNames.isSafe("/etc/passwd"))
        assertFalse(ZipNames.isSafe("C:/x.stl"))
        assertFalse(ZipNames.isSafe("a\\b.stl"))
        assertTrue(ZipNames.isJunk("__MACOSX/a.stl"))
        assertTrue(ZipNames.isJunk("pasta/._a.stl"))
    }

    @Test
    fun picksBestEntryInsideZip() {
        val e = listOf(
            ZipEntryInfo("leia-me.txt", 10, 10),
            ZipEntryInfo("__MACOSX/._peca.3mf", 100, 50),
            ZipEntryInfo("../fora.3mf", 100, 50),
            ZipEntryInfo("pecas/peca.stl", 500, 200),
            ZipEntryInfo("pecas/peca.gcode.3mf", 900, 300),
            ZipEntryInfo("pecas/peca-bambu.3mf", 800, 300),
            ZipEntryInfo("pecas/peca-qidi-q2.3mf", 800, 300),
            ZipEntryInfo("grande.3mf", ZipLimits().maxEntryBytes + 1, 1),
        )
        val ranked = ArchivePicker.rank(e).map { it.name }
        assertEquals("pecas/peca-qidi-q2.3mf", ranked.first()) // 3MF + perfil QIDI/Q2
        assertTrue(ranked.indexOf("pecas/peca.stl") > ranked.indexOf("pecas/peca-bambu.3mf"))
        assertTrue(ranked.indexOf("pecas/peca.gcode.3mf") > ranked.indexOf("pecas/peca-bambu.3mf"))
        assertFalse(ranked.any { it.contains("..") || it.contains("MACOSX") || it == "grande.3mf" || it.endsWith(".txt") })
        assertTrue(ArchivePicker.rank(listOf(ZipEntryInfo("a.txt", 1, 1))).isEmpty())
    }

    @Test
    fun zipBombAndTooManyEntriesAreRefused() {
        val dir = tmpDir()
        val bomb = File(dir, "bomba.zip")
        ZipOutputStream(bomb.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("zeros.stl"))
            val chunk = ByteArray(1024 * 1024)
            repeat(60) { z.write(chunk) } // 60 MB de zeros comprimem para ~60 KB (taxa altíssima)
            z.closeEntry()
        }
        try { SafeZip.list(bomb); throw AssertionError("deveria recusar") } catch (e: UnsafeArchiveException) { assertTrue(e.message!!.contains("zip bomb")) }
        val many = file(dir, "muitos.zip", zipBytes(*(1..30).map { "f$it.stl" to ByteArray(8) }.toTypedArray()))
        try { SafeZip.list(many, ZipLimits(maxEntries = 10)); throw AssertionError("deveria recusar") } catch (e: UnsafeArchiveException) { assertTrue(e.message!!.contains("demais")) }
        assertEquals(30, SafeZip.list(many).size)
    }

    @Test
    fun extractNeverTrustsDeclaredSizeOrNames() {
        val dir = tmpDir()
        val z = file(dir, "a.zip", zipBytes("ok/cubo.stl" to stlBinary(), "../evil.stl" to stlBinary()))
        val out = SafeZip.extract(z, "ok/cubo.stl", File(dir, "out.stl"))
        assertEquals(stlBinary().size.toLong(), out.length())
        try { SafeZip.extract(z, "../evil.stl", File(dir, "evil.stl")); throw AssertionError("deveria recusar") } catch (e: UnsafeArchiveException) { }
        assertFalse(File(dir, "evil.stl").exists())
        try { SafeZip.extract(z, "ok/cubo.stl", File(dir, "o2.stl"), ZipLimits(maxEntryBytes = 100)); throw AssertionError("deveria recusar") } catch (e: UnsafeArchiveException) { }
        assertFalse(File(dir, "o2.stl").exists())
    }

    // ------------------------------------------------------------ 3MF e validação ponta a ponta

    @Test
    fun threeMfProbeFindsMeshAndGcodeOnly() {
        val dir = tmpDir()
        assertEquals(true, ThreeMfProbe.probe(file(dir, "ok.3mf", threeMf(true))).hasMesh)
        val gcodeOnly = ThreeMfProbe.probe(file(dir, "g.3mf", threeMf(false, gcode = true)))
        assertTrue(gcodeOnly.isThreeMf); assertFalse(gcodeOnly.hasMesh); assertTrue(gcodeOnly.hasPlateGcode)
        assertFalse(ThreeMfProbe.probe(file(dir, "z.zip", zipBytes("a.txt" to "x".toByteArray()))).isThreeMf)
    }

    @Test
    fun validatorAcceptsGoodAndRejectsBadDownloads() {
        val dir = tmpDir(); val work = File(dir, "work")
        // 3MF bom
        val ok = DownloadValidator.validate(file(dir, "1.bin", threeMf(true)), "peca.3mf", "application/octet-stream", work)
        assertTrue(ok is DownloadVerdict.Ok && ok.fileName.endsWith(".3mf"))
        // STL binário bom, mesmo com nome errado
        val stl = DownloadValidator.validate(file(dir, "2.bin", stlBinary()), "download", null, work)
        assertTrue(stl is DownloadVerdict.Ok && stl.fileName.endsWith(".stl"))
        // HTML de erro e de login
        val err = DownloadValidator.validate(file(dir, "3.bin", "<html><body>Not found</body></html>".toByteArray()), "x.3mf", "text/html", work)
        assertTrue(err is DownloadVerdict.Rejected && !err.needsLogin)
        val login = DownloadValidator.validate(file(dir, "4.bin", "<html><form>Entrar <input type=password></form></html>".toByteArray()), "x.3mf", "text/html", work)
        assertTrue(login is DownloadVerdict.Rejected && login.needsLogin)
        // vazio e minúsculo
        assertTrue(DownloadValidator.validate(file(dir, "5.bin", ByteArray(0)), "x.stl", null, work) is DownloadVerdict.Rejected)
        // 3MF só com G-code
        val gonly = DownloadValidator.validate(file(dir, "6.bin", threeMf(false, gcode = true)), "x.gcode.3mf", null, work)
        assertTrue(gonly is DownloadVerdict.Rejected && gonly.reason.contains("G-code"))
        // lixo
        assertTrue(DownloadValidator.validate(file(dir, "7.bin", "{\"erro\":1}".toByteArray()), "x.stl", null, work) is DownloadVerdict.Rejected)
    }

    @Test
    fun validatorOpensZipAndFallsThroughBadEntries() {
        val dir = tmpDir(); val work = File(dir, "work")
        val zip = file(dir, "pacote.zip", zipBytes(
            "A/modelo.3mf" to threeMf(false, gcode = true), // 3MF sem malha: pula
            "B/modelo.stl" to stlBinary(),
            "leia-me.txt" to "oi".toByteArray(),
            "../fora.stl" to stlBinary(),
        ))
        val v = DownloadValidator.validate(zip, "pacote.zip", "application/zip", work)
        assertTrue(v is DownloadVerdict.Ok)
        v as DownloadVerdict.Ok
        assertTrue(v.extractedFromZip && v.fileName.endsWith(".stl") && v.file.exists())
        assertFalse(File(dir, "fora.stl").exists())
        val empty = DownloadValidator.validate(file(dir, "vazio.zip", zipBytes("a.txt" to "x".toByteArray())), "v.zip", null, work)
        assertTrue(empty is DownloadVerdict.Rejected)
    }

    // ------------------------------------------------------------ plano B e nomes

    @Test
    fun fallbackChainGoesThreeMfThenStl() {
        assertEquals(DownloadKind.THREE_MF, FallbackChain.next(emptySet()))
        assertEquals(DownloadKind.STL, FallbackChain.next(setOf(DownloadKind.THREE_MF)))
        assertEquals(DownloadKind.OBJ, FallbackChain.next(setOf(DownloadKind.THREE_MF, DownloadKind.STL)))
        assertEquals(DownloadKind.ZIP, FallbackChain.next(setOf(DownloadKind.THREE_MF, DownloadKind.STL, DownloadKind.OBJ)))
        assertNull(FallbackChain.next(setOf(DownloadKind.THREE_MF, DownloadKind.STL, DownloadKind.OBJ, DownloadKind.ZIP, DownloadKind.GENERIC)))
        assertTrue(DownloadKind.SLICER_APP in FallbackChain.excluded(setOf(DownloadKind.THREE_MF)))
        assertEquals(DownloadKind.STL, FallbackChain.kindOfCapture("https://x/y/model.stl?sig=1", null, null))
        assertEquals(DownloadKind.THREE_MF, FallbackChain.kindOfCapture("https://x/dl?id=1", "application/octet-stream", "attachment; filename=\"a.3mf\""))
    }

    private fun btn(i: Int, label: String) = ButtonCandidate(i, label, null, false)

    @Test
    fun buttonChoiceSkipsFailedKinds() {
        val buttons = listOf(btn(0, "Download 3MF"), btn(1, "Download STL"))
        val first = DownloadButtons.choose(buttons) as DownloadChoice.Click
        assertEquals(0, first.button.candidate.index)
        val second = DownloadButtons.choose(buttons, excludeKinds = FallbackChain.excluded(setOf(DownloadKind.THREE_MF))) as DownloadChoice.Click
        assertEquals(1, second.button.candidate.index)
        assertTrue(DownloadButtons.choose(buttons, excludeKinds = setOf(DownloadKind.THREE_MF, DownloadKind.STL)) is DownloadChoice.None)
    }

    @Test
    fun fileNamesAreCleanAndSafe() {
        assertEquals("Suporte de fone.3mf", FileNames.forModel("Suporte de fone | Download Free 3D model | Printables", null, "3mf"))
        assertEquals("Caixa com acentuacao.stl", FileNames.forModel("Caixa com acentuação", null, "STL"))
        val weird = FileNames.forModel("../../etc/passwd:*?<>|\"", null, "stl")
        assertTrue(weird.endsWith(".stl") && !weird.contains("/") && !weird.contains("..") && !weird.contains(":"))
        assertTrue(FileNames.forModel("x".repeat(500), null, "3mf").length <= 84)
        assertEquals("modelo.stl", FileNames.forModel(null, null, "stl"))
        assertEquals("peca.3mf", FileNames.withExtension("peca.gcode.3mf", "3mf"))
        assertEquals("12,3 MB", DownloadText.megabytes(12_897_484))
    }

    // ------------------------------------------------------------ velocidade

    @Test
    fun readinessExtractsEarlyAndStable() {
        assertEquals(12, ReadinessPolicy.parseProbe("\"{\\\"n\\\":12,\\\"c\\\":true,\\\"e\\\":false}\"")!!.cards)
        assertEquals(3, ReadinessPolicy.parseProbe("{\"n\":3,\"c\":false,\"e\":true}")!!.cards)
        assertNull(ReadinessPolicy.parseProbe("null"))
        assertNull(ReadinessPolicy.parseProbe(null))
        // cedo demais
        assertFalse(ReadinessPolicy.shouldExtract(listOf(0, 0), 400, null))
        assertFalse(ReadinessPolicy.shouldExtract(listOf(2, 4, 8), 600, null))
        // cartões suficientes e estáveis
        assertTrue(ReadinessPolicy.shouldExtract(listOf(8, 10, 10, 10), 800, null))
        // lista cheia: não espera estabilizar
        assertTrue(ReadinessPolicy.shouldExtract(listOf(30), 300, null))
        // limite suave: devolve o parcial
        assertTrue(ReadinessPolicy.shouldExtract(listOf(2, 3, 4), 7_000, null))
        // documento completo e nada surgiu: tenta extrair (a falha vira "nada encontrado")
        assertTrue(ReadinessPolicy.shouldExtract(listOf(0, 0), 3_000, 1_000))
        // limite duro
        assertTrue(ReadinessPolicy.shouldExtract(listOf(0), 15_000, null))
        assertTrue(ReadinessPolicy.stable(listOf(5, 7, 7, 7)))
        assertFalse(ReadinessPolicy.stable(listOf(5, 7, 8, 8)))
    }

    @Test
    fun adaptiveScrollStopsWhenImagesStopGrowing() {
        assertTrue(ReadinessPolicy.shouldScrollMore(listOf(3), 10, 0))
        assertTrue(ReadinessPolicy.shouldScrollMore(listOf(3, 6), 10, 1))
        assertFalse(ReadinessPolicy.shouldScrollMore(listOf(10), 10, 1)) // todas com foto
        assertFalse(ReadinessPolicy.shouldScrollMore(listOf(4, 6, 6, 6), 10, 3)) // parou de crescer
        assertFalse(ReadinessPolicy.shouldScrollMore(listOf(1, 2, 3, 4), 10, ReadinessPolicy.MAX_IMAGE_SCROLLS))
        assertFalse(ReadinessPolicy.shouldScrollMore(emptyList(), 0, 0))
    }

    @Test
    fun hiddenLoaderSkipsHeavyAndTrackingRequests() {
        assertTrue(HiddenBlockRules.shouldBlock("https://www.googletagmanager.com/gtm.js?id=1"))
        assertTrue(HiddenBlockRules.shouldBlock("https://stats.g.doubleclick.net/x"))
        assertTrue(HiddenBlockRules.shouldBlock("https://static.hotjar.com/c/hotjar-1.js"))
        assertTrue(HiddenBlockRules.shouldBlock("https://cdn.example.com/video/intro.mp4?x=1"))
        assertTrue(HiddenBlockRules.shouldBlock("https://makerworld.com/fonts/inter.woff2"))
        // o que o site e a verificação anti-robô precisam continua livre
        assertFalse(HiddenBlockRules.shouldBlock("https://makerworld.com/api/v1/design-service/published"))
        assertFalse(HiddenBlockRules.shouldBlock("https://makerworld.com/_next/static/chunks/main.js"))
        assertFalse(HiddenBlockRules.shouldBlock("https://www.google.com/recaptcha/api.js"))
        assertFalse(HiddenBlockRules.shouldBlock("https://challenges.cloudflare.com/turnstile/v0/api.js"))
        assertFalse(HiddenBlockRules.shouldBlock("https://hcaptcha.com/1/api.js"))
    }

    private fun item(i: Int) = CatalogItem(CatalogSource.MAKERWORLD, "$i", "Modelo $i", "https://makerworld.com/models/$i", "https://img/$i")

    @Test
    fun staleFeedIsStillShownImmediately() {
        val page = CatalogPage((1..5).map(::item), 2)
        val at = 1_000_000_000L
        val text = CatalogCacheCodec.encode(page, at)
        // fresco (< 30 min)
        val fresh = CatalogCacheCodec.decodeAged(text, at + 60_000)!!
        assertTrue(fresh.fresh); assertEquals(5, fresh.page.items.size)
        // velho (2 h): não é "fresh", mas AINDA aparece na hora (stale-while-revalidate)
        val stale = CatalogCacheCodec.decodeAged(text, at + 2 * 3_600_000L)!!
        assertFalse(stale.fresh); assertEquals(2 * 3_600_000L, stale.ageMs)
        // decode antigo (30 min) continua recusando o velho
        assertNull(CatalogCacheCodec.decode(text, at + 2 * 3_600_000L))
        // muito velho (> 7 dias), relógio no futuro ou lixo: descartado
        assertNull(CatalogCacheCodec.decodeAged(text, at + 8L * 24 * 3_600_000L))
        assertNull(CatalogCacheCodec.decodeAged(text, at - 10 * 60_000L))
        assertNull(CatalogCacheCodec.decodeAged("lixo", at))
        assertNull(CatalogCacheCodec.decodeAged(CatalogCacheCodec.encode(CatalogPage(emptyList(), null), at), at + 1))
        assertEquals(CachedFeed(page, 5).fresh, true)
    }

    @Test
    fun perfLabels() {
        assertEquals("850 ms", Perf.label(850))
        assertEquals("2,3 s", Perf.label(2_340))
        assertEquals("–", Perf.label(null))
    }
}
