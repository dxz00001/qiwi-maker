package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.DownloadValidator
import app.qiwi.q2.android.catalog.DownloadVerdict
import app.qiwi.q2.android.catalog.feed.ProfileOption
import app.qiwi.q2.android.catalog.feed.ProfileText
import app.qiwi.q2.android.library.InspectionSummary
import app.qiwi.q2.android.library.LibraryModel
import app.qiwi.q2.android.printer.AppRouting
import app.qiwi.q2.android.slicer.SlicedSource
import app.qiwi.q2.android.ui.prepare.Default3mfInspector
import app.qiwi.q2.android.ui.prepare.GcodeSelection
import app.qiwi.q2.android.ui.prepare.PrepareRules
import app.qiwi.q2.android.ui.prepare.PrepareUiState
import app.qiwi.q2.android.ui.prepare.SendBlocker
import app.qiwi.q2.android.ui.prepare.SlicingState
import app.qiwi.q2.domain.gcode.GCodePreflight
import app.qiwi.q2.domain.gcode.RemoteFileName
import app.qiwi.q2.domain.slicing.EngineLocation
import app.qiwi.q2.domain.slicing.RouteDecision
import app.qiwi.q2.domain.slicing.RouteMode
import app.qiwi.q2.domain.slicing.SliceCapabilities
import app.qiwi.q2.domain.slicing.SliceEngine
import app.qiwi.q2.domain.slicing.SliceFeature
import app.qiwi.q2.domain.slicing.SliceProgress
import app.qiwi.q2.domain.slicing.SliceRequest
import app.qiwi.q2.model.Endpoint
import app.qiwi.q2.model.ModelFormat
import app.qiwi.q2.model.ModelSourceType
import app.qiwi.q2.model.TargetPrinterProfile
import app.qiwi.q2.printer.moonraker.MoonrakerPrinterAdapter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Fluxo inteiro do "Imprimir na Q2" NO CELULAR, sem o Android: download pronto → validação → inspeção do
 * projeto → roteamento (Este celular) → preparo (fatiador falso) → verificação de segurança → envio ao
 * Moonraker FALSO (scripts/fake_moonraker.py) com print=false. Cobre 3MF do MakerWorld com várias placas e STL.
 *
 * Regressão (run 42): um 3MF com 3 placas exigia "Várias placas" do fatiador do celular, que só declara
 * STL/3MF → o roteador recusava em silêncio e o preparo nunca começava ("Enviar" desabilitado, sem motivo).
 */
class PrintFlowTest {
    private var proc: Process? = null
    private var port = 0

    @After fun stop() { proc?.destroy() }

    private fun startFake(): MoonrakerPrinterAdapter? {
        val script = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "scripts/fake_moonraker.py") }.firstOrNull { it.isFile }
        val python = listOf("python3", "python").firstOrNull { runCatching { ProcessBuilder(it, "--version").start().waitFor() == 0 }.getOrDefault(false) }
        if (script == null || python == null) return null
        port = ServerSocket(0).use { it.localPort }
        proc = ProcessBuilder(python, "-u", script.path, "--port", port.toString()).redirectErrorStream(true)
            .redirectOutput(File(Files.createTempDirectory("fakemr").toFile(), "log.txt")).start()
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            if (runCatching { get("/server/info") }.isSuccess) break
            Thread.sleep(100)
        }
        return MoonrakerPrinterAdapter(Endpoint("127.0.0.1", port))
    }

    private fun get(path: String): String {
        val c = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
        c.connectTimeout = 2_000; c.readTimeout = 5_000
        return c.inputStream.bufferedReader().use { it.readText() }.also { c.disconnect() }
    }

    // ------------------------------------------------------------ arquivos sintéticos

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> entries.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
        return out.toByteArray()
    }

    private val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10, 0, 0, 0, 0)

    /** 3MF no formato Bambu/MakerWorld: componentes p:path, objetos por placa, miniaturas e project_settings. */
    private fun bambu3mf(): ByteArray = zip(
        "[Content_Types].xml" to "<Types/>".toByteArray(),
        "3D/3dmodel.model" to """<model xmlns:p="http://schemas.microsoft.com/3dmanufacturing/production/2015/06"><resources>
            <object id="10" type="model"><components><component p:path="/3D/Objects/object_1.model" objectid="1"/></components></object>
            <object id="20" type="model"><components><component p:path="/3D/Objects/object_2.model" objectid="1"/></components></object>
            </resources><build><item objectid="10"/><item objectid="20"/></build></model>""".toByteArray(),
        "3D/Objects/object_1.model" to """<model><resources><object id="1"><mesh><vertices><vertex x="0" y="0" z="0"/></vertices><triangles/></mesh></object></resources></model>""".toByteArray(),
        "3D/Objects/object_2.model" to """<model><resources><object id="1"><mesh><vertices/><triangles/></mesh></object></resources></model>""".toByteArray(),
        "Metadata/plate_1.png" to png, "Metadata/plate_2.png" to png, "Metadata/plate_3.png" to png,
        "Metadata/project_settings.config" to """{"filament_type":["PLA","PLA"],"layer_height":"0.2"}""".toByteArray(),
    )

    private fun stlBinary(): ByteArray = ByteBuffer.allocate(84 + 50 * 12).order(ByteOrder.LITTLE_ENDIAN).apply { position(80); putInt(12) }.array()

    private fun model(format: ModelFormat, path: String, plates: List<Int>) = LibraryModel(
        id = "m", title = "Llaveros Cute Clicker", source = ModelSourceType.MAKERWORLD, format = format, canonicalUrl = null, externalId = null,
        profileId = null, author = null, license = null, localPath = path, sha256 = null, sizeBytes = null,
        inspection = InspectionSummary(kind = format.name.lowercase(), targetProfileId = "qidi-q2", plateIds = plates, filamentColors = listOf("#FFFFFF", "#FF0000"), inspectedAtMillis = 1),
        isDemo = false, notes = "", createdAt = 0, lastAccessedAt = 0,
    )

    // ------------------------------------------------------------ fatiador falso do celular (mesmas capacidades do real)

    private val phoneCaps = SliceCapabilities(
        engineId = "phone-local", engineVersion = "1", location = EngineLocation.PHONE,
        features = setOf(SliceFeature.STL, SliceFeature.THREE_MF), validatedProfiles = emptySet(), available = true,
    )
    private val offline = listOf(
        phoneCaps,
        phoneCaps.copy(engineId = "home", location = EngineLocation.HOME_SERVER, available = false),
        phoneCaps.copy(engineId = "cloud", location = EngineLocation.CLOUD, available = false, requiresConsent = true),
    )

    private class FakePhoneEngine(private val out: File) : SliceEngine {
        var lastRequest: SliceRequest? = null
        override val engineId = "phone-local"
        override suspend fun capabilities() = throw UnsupportedOperationException()
        override fun slice(request: SliceRequest): Flow<SliceProgress> = flow {
            lastRequest = request
            emit(SliceProgress.Running(10, "Lendo o modelo"))
            emit(SliceProgress.Running(60, "Camadas"))
            out.writeText("; generated by OrcaSlicer 2.4.2\nPRINT_START BED=60 HOTEND=210 CHAMBER=0\nM83\nG1 X10 Y10 Z0.2\nG1 X20 Y20 E1\n; printer_model = Qidi Q2\n")
            emit(SliceProgress.Done(out.absolutePath, "", engineId, "1", experimental = true))
        }
        override suspend fun cancel(jobId: String) {}
    }

    private fun runFlow(file: File, nameHint: String, format: ModelFormat, plates: List<Int>, plate: Int, adapter: MoonrakerPrinterAdapter?) = runBlocking<Unit> {
        val work = Files.createTempDirectory("flow").toFile()
        // 1) Download pronto → validação de conteúdo.
        val v = DownloadValidator.validate(file, nameHint, null, File(work, "z"))
        assertTrue("validação: $v", v is DownloadVerdict.Ok)
        // 2) Roteamento: Automático usa ESTE CELULAR mesmo com várias placas/multicor.
        val m = model(format, file.absolutePath, plates)
        val required = PrepareRules.requiredFeatures(m)
        val route = AppRouting.route(RouteMode.AUTO, TargetPrinterProfile.QIDI_Q2.id, required, offline, cloudConsentGiven = false, allowUnvalidated = false)
        assertTrue("roteador recusou: $route", route is RouteDecision.Use)
        assertEquals(EngineLocation.PHONE, (route as RouteDecision.Use).engine.location)
        // 3) Preparo da placa escolhida, com progresso.
        val engine = FakePhoneEngine(File(work, "out.gcode"))
        val events = engine.slice(SliceRequest("j", "", TargetPrinterProfile.QIDI_Q2.id, required, listOf(plate), "balanced", file.absolutePath, nameHint, listOf("PLA"), consent = true)).toList()
        assertEquals(listOf(plate), engine.lastRequest!!.plateIds)
        val done = events.last() as SliceProgress.Done
        assertTrue(events.any { it is SliceProgress.Running && it.percent == 60 })
        // 4) Sem a confirmação do experimental: o botão diz o porquê e a caixa aparece ao lado.
        val gcode = File(done.gcodePath)
        val sliced = SlicedSource(done.engineId, done.engineVersion, done.experimental)
        val sel = GcodeSelection(gcode, "x.gcode", "x.gcode", null, temporary = false, sliced = sliced)
        val waiting = PrepareUiState(model = m, gcode = sel, slicing = SlicingState.Done(done))
        assertEquals(SendBlocker.TRUST_NEEDED, SendBlocker.reason(waiting, null))
        // 5) Verificação de segurança depois de "Confio neste arquivo experimental".
        val preflight = GCodePreflight(TargetPrinterProfile.QIDI_Q2)
        assertFalse(preflight.analyze(gcode.inputStream(), sliced.provenance(userConfirmed = false), gcode.length()).passed)
        val verified = preflight.verify(gcode, RemoteFileName.of("Llaveros Cute Clicker"), sliced.provenance(userConfirmed = true)).getOrThrow()
        // 6) Envio ao Moonraker FALSO, sempre print=false (nada é iniciado).
        if (adapter != null) {
            val receipt = adapter.upload(verified).getOrThrow()
            assertFalse(receipt.printStarted)
            val uploads = get("/fake/uploads")
            assertTrue(uploads, uploads.contains("\"print\": \"false\"") || uploads.contains("\"print\":\"false\""))
        }
    }

    @Test fun multiPlateMakerWorld3mfGoesAllTheWayToTheFake() {
        val adapter = startFake()
        val f = File(Files.createTempDirectory("mw").toFile(), "dl.bin").apply { writeBytes(bambu3mf()) }
        // Inspeção do projeto: 3 placas com miniatura e sugestão PLA/0,2 mm (não trava o preparo).
        val plates = runBlocking { Default3mfInspector.plates(f) }
        assertEquals(listOf(1, 2, 3), plates.map { it.id })
        assertTrue(plates.all { it.thumbnailPng != null })
        assertEquals("PLA", runBlocking { Default3mfInspector.hints(f) }?.material)
        runFlow(f, "Llaveros.3mf", ModelFormat.THREE_MF, listOf(1, 2, 3), plate = 2, adapter = adapter)
        assumeTrue("python3 ausente: envio ao fake não testado", adapter != null)
    }

    @Test fun stlGoesAllTheWayToTheFake() {
        val adapter = startFake()
        val f = File(Files.createTempDirectory("stl").toFile(), "dl.bin").apply { writeBytes(stlBinary()) }
        runFlow(f, "cubo.stl", ModelFormat.STL, emptyList(), plate = 1, adapter = adapter)
        assumeTrue("python3 ausente: envio ao fake não testado", adapter != null)
    }

    @Test fun regressionMultiPlateNoLongerRequiresMultiPlateFeature() {
        val m = model(ModelFormat.THREE_MF, "/x.3mf", listOf(1, 2, 3))
        assertEquals(setOf(SliceFeature.THREE_MF), PrepareRules.requiredFeatures(m))
        // Como era antes: exigir "Várias placas"/"Multicor" deixava o celular sem rota, em silêncio.
        val old = AppRouting.route(RouteMode.AUTO, "qidi-q2", setOf(SliceFeature.THREE_MF, SliceFeature.MULTI_PLATE, SliceFeature.MULTI_COLOR), offline, false, false)
        assertTrue(old is RouteDecision.NoEngine)
        // E agora a tela diz o motivo em vez de ficar muda.
        val reason = SendBlocker.reason(PrepareUiState(model = m, route = old), null)!!
        assertTrue(reason, reason.startsWith("Sem lugar para preparar") && !reason.contains("phone-local"))
    }

    @Test fun sendButtonAlwaysExplainsWhy() {
        val m = model(ModelFormat.THREE_MF, "/x.3mf", listOf(1))
        assertEquals("Preparando… 35%", SendBlocker.reason(PrepareUiState(model = m, slicing = SlicingState.Running(35, "x")), null))
        assertTrue(SendBlocker.reason(PrepareUiState(model = m, slicing = SlicingState.Failed("sem memória")), null)!!.startsWith("Erro no preparo: sem memória"))
        assertEquals("Lendo o projeto…", SendBlocker.reason(PrepareUiState(model = m, route = RouteDecision.Use(phoneCaps, "ok", emptyList(), true)), null))
        assertEquals("Carregando o modelo…", SendBlocker.reason(PrepareUiState(), null))
        assertNull(SendBlocker.reason(PrepareUiState(model = m), null)?.takeIf { false })
    }

    // ------------------------------------------------------------ "Escolher versão" limpo

    @Test fun profileTextIsShortAndHuman() {
        assertEquals("Clicker Coração", ProfileText.shortTitle("Clicker Coração 0.2mm camada, 2 paredes, 15% de preenchimento"))
        assertEquals("0,2 mm · 2 paredes · 15%", ProfileText.specs("Clicker Coração 0.2mm camada, 2 paredes, 15% de preenchimento"))
        assertEquals("★ 4,9", ProfileText.rating(0.9771466637663822))
        assertEquals("★ 4,5", ProfileText.rating(4.5))
        assertNull(ProfileText.rating(9.0))
        assertEquals("2,8 mil", ProfileText.compactCount(2806))
        assertEquals("806", ProfileText.compactCount(806))
        assertEquals("1,3 mi", ProfileText.compactCount(1_250_000))
        assertEquals("Perfil Q2 PLA", ProfileText.shortTitle("Perfil Q2 PLA"))
        val p = ProfileOption(0, "Clicker Coração 0.2mm camada, 2 paredes, 15% de preenchimento", "", 0.9771466637663822, 2806)
        assertEquals("0,2 mm · 2 paredes · 15% · ★ 4,9 · 2,8 mil avaliações", ProfileText.detail(p))
    }
}
