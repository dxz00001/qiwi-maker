package app.qiwi.q2.printer.moonraker

import app.qiwi.q2.domain.PrinterAction
import app.qiwi.q2.domain.PrinterError
import app.qiwi.q2.domain.UserApproval
import app.qiwi.q2.domain.gcode.GCodePreflight
import app.qiwi.q2.domain.gcode.GCodeProvenance
import app.qiwi.q2.model.DataOrigin
import app.qiwi.q2.model.Endpoint
import app.qiwi.q2.model.PrinterState
import app.qiwi.q2.model.RemoteJobStatus
import app.qiwi.q2.model.TargetPrinterProfile
import kotlinx.coroutines.asCoroutineDispatcher
import okio.buffer
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import app.qiwi.q2.model.PrinterSnapshot
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MoonrakerPrinterAdapterTest {
    private lateinit var fake: FakeMoonraker
    private lateinit var adapter: MoonrakerPrinterAdapter
    private var now = 1_000_000L

    @BeforeTest fun setUp() {
        fake = FakeMoonraker().start()
        adapter = MoonrakerPrinterAdapter(Endpoint(fake.host, fake.port), clock = { now }, pollIntervalMs = 10, maxBackoffMs = 20)
    }

    @AfterTest fun tearDown() = fake.shutdown()

    @Test fun `probe is read-only and discovers capabilities`() = runBlocking<Unit> {
        val p = adapter.probe()
        assertTrue(p.reachable)
        assertEquals("v0.8.0-qidi", p.moonrakerVersion)
        assertEquals("1.4.0", p.apiVersion)
        assertEquals("qidi-q2-fake", p.hostname)
        assertEquals("moonraker:qidi-q2-fake", p.fingerprint)
        assertTrue(p.capabilities.hasFileManager && p.capabilities.hasHistory && p.capabilities.hasWebcamApi)
        assertTrue(p.capabilities.hasChamberSensor)
        assertNull(p.capabilities.qidiBoxDetected, "Box nunca é presumido sem indício")
        assertFalse(p.capabilities.authRequired)
        assertTrue(p.steps.all { it.supported }, p.steps.toString())
        // Somente GET + a consulta de objetos (POST sem efeito). Nenhum upload/start/pause/cancel.
        val writes = fake.requests.filter { it.method != "GET" }.map { it.requestUrl!!.encodedPath }
        assertEquals(listOf("/printer/objects/query"), writes)
    }

    @Test fun `unreachable printer yields structured probe failure`() = runBlocking<Unit> {
        fake.down = true
        val p = adapter.probe()
        assertFalse(p.reachable)
        assertEquals(1, p.steps.size)
        assertTrue(p.steps.single().note!!.contains("não foi encontrada na rede"))
    }

    @Test fun `server closing connection after each response does not break reads (regressao)`() = runBlocking<Unit> {
        fake.closeAfterEachResponse = true
        val p = adapter.probe()
        assertTrue(p.steps.all { it.supported }, p.steps.toString())
        assertTrue(adapter.snapshotOnce().isSuccess)
    }

    @Test fun `non moonraker http server is not reported as reachable printer`() = runBlocking<Unit> {
        fake.notMoonraker = true
        val p = adapter.probe()
        assertFalse(p.reachable)
        assertTrue(p.steps.single().note!!.contains("Moonraker"))
    }

    @Test fun `auth required is detected and api key goes only in header`() = runBlocking<Unit> {
        fake.requireApiKey = "segredo123"
        val noKey = adapter.probe()
        assertTrue(noKey.capabilities.authRequired)
        val withKey = MoonrakerPrinterAdapter(Endpoint(fake.host, fake.port), apiKey = "segredo123")
        assertTrue(withKey.snapshotOnce().isSuccess)
        assertTrue(fake.requests.none { it.requestUrl.toString().contains("segredo123") })
        assertIs<PrinterError.Unauthorized>(adapter.snapshotOnce().exceptionOrNull())
    }

    @Test fun `snapshot maps idle and printing states with real fields only`() = runBlocking<Unit> {
        val idle = adapter.snapshotOnce().getOrThrow()
        assertEquals(PrinterState.READY, idle.state)
        assertEquals(DataOrigin.LIVE, idle.origin)
        assertEquals(26.1, idle.extruder!!.current)
        assertNull(idle.filename); assertNull(idle.totalLayers)
        assertEquals(35.0, idle.chamber!!.current)

        fake.printState = "printing"
        val p = adapter.snapshotOnce().getOrThrow()
        assertEquals(PrinterState.PRINTING, p.state)
        assertEquals(0.15, p.progress) // display_status tem prioridade
        assertEquals(12, p.currentLayer); assertEquals(100, p.totalLayers)
        assertEquals("cubo.gcode", p.filename)

        assertEquals(0.8, p.fans[app.qiwi.q2.model.FanRole.PART])
        assertEquals(0.3, p.fans[app.qiwi.q2.model.FanRole.CHAMBER])
        assertNull(p.fans[app.qiwi.q2.model.FanRole.AUXILIARY], "objeto ausente na máquina ⇒ sem valor inventado")
        assertEquals(1.0, p.light)
        val q = fake.requests.last { it.requestUrl!!.encodedPath == "/printer/objects/query" }.body.readUtf8()
        assertTrue(q.contains("fan_generic cooling_fan") && !q.contains("auxiliary_cooling_fan"), q)

        fake.printState = "paused"; assertEquals(PrinterState.PAUSED, adapter.snapshotOnce().getOrThrow().state)
        fake.printState = "complete"; assertEquals(PrinterState.COMPLETED, adapter.snapshotOnce().getOrThrow().state)
        fake.printState = "cancelled"; assertEquals(PrinterState.CANCELLED, adapter.snapshotOnce().getOrThrow().state)
        fake.klippyState = "shutdown"; assertEquals(PrinterState.ERROR, adapter.snapshotOnce().getOrThrow().state)
    }

    @Test fun `query asks only for objects that exist`() = runBlocking<Unit> {
        fake.withChamber = false
        val s = adapter.snapshotOnce().getOrThrow()
        assertNull(s.chamber)
        val body = fake.requests.last { it.requestUrl!!.encodedPath == "/printer/objects/query" }.body.readUtf8()
        assertFalse(body.contains("heater_generic chamber"))
    }

    @Test fun `status flow goes offline with cached data instead of inventing state`() = runBlocking<Unit> {
        val first = adapter.status().take(1).toList().single()
        assertEquals(PrinterState.READY, first.state)
        fake.down = true
        val off = adapter.status().take(1).toList().single()
        assertEquals(PrinterState.OFFLINE, off.state)
        assertEquals(DataOrigin.CACHED, off.origin)
        assertEquals(first.receivedAtMillis, off.receivedAtMillis, "mantém horário da última leitura real")
        assertEquals(first.extruder, off.extruder)
    }

    @Test fun `one failed read is retried quickly and only the second in a row is offline`() = runBlocking<Unit> {
        adapter.snapshotOnce().getOrThrow()
        fake.down = true
        val before = fake.requests.size
        val off = withTimeout(10_000) { adapter.status().take(1).toList().single() }
        assertEquals(PrinterState.OFFLINE, off.state)
        assertTrue(fake.requests.size - before >= MoonrakerPrinterAdapter.OFFLINE_AFTER_FAILURES, "tentou de novo antes de declarar fora do ar")
    }

    @Test fun `offline then online again without user action`() = runBlocking<Unit> {
        fake.down = true
        val states = withTimeout(20_000) {
            adapter.status().transformWhile { s ->
                emit(s.state)
                if (s.state == PrinterState.OFFLINE) fake.down = false // a Q2 volta
                s.state != PrinterState.READY
            }.toList()
        }
        assertEquals(PrinterState.OFFLINE, states.first())
        assertEquals(PrinterState.READY, states.last(), "voltou sozinho, sem tocar em Reconectar")
    }

    @Test fun `klipper starting is reachable not offline, with the firmware state`() = runBlocking<Unit> {
        fake.klippyState = "startup"
        val s = adapter.snapshotOnce().getOrThrow()
        assertEquals(PrinterState.CONNECTING, s.state)
        assertEquals("startup", s.klippyState)
        assertEquals(DataOrigin.LIVE, s.origin)
        val first = withTimeout(5_000) { adapter.status().take(1).toList().single() }
        assertEquals(PrinterState.CONNECTING, first.state, "não emite OFFLINE com o Moonraker respondendo")
        fake.klippyState = "ready"
        assertEquals(PrinterState.READY, adapter.snapshotOnce().getOrThrow().state)
    }

    @Test fun `files and history`() = runBlocking<Unit> {
        val files = adapter.listFiles().getOrThrow()
        assertEquals("suporte.gcode", files.first().path) // mais recente primeiro
        val h = adapter.getHistory(10).getOrThrow()
        assertEquals(RemoteJobStatus.COMPLETED, h[0].status)
        assertEquals(RemoteJobStatus.KLIPPY_SHUTDOWN, h[1].status)
        assertNull(h[1].endEpochSec)
        assertEquals("10", fake.requests.last().requestUrl!!.queryParameter("limit"))
    }

    @Test fun `camera urls resolve relative to host port 80 and fallback is labeled`() = runBlocking<Unit> {
        val cams = adapter.cameras().getOrThrow()
        assertEquals("fallback", cams.single().service)
        assertEquals("http://${fake.host}/webcam/?action=snapshot", cams.single().snapshotUrl)

        fake.webcamsJson = """{"webcams": [{"name": "Q2", "enabled": true, "service": "mjpegstreamer", "stream_url": "/webcam/?action=stream", "snapshot_url": "http://user:pw@evil/x"},
            {"name": "off", "enabled": false, "stream_url": "/x", "snapshot_url": "/y"}]}"""
        val c = adapter.cameras().getOrThrow().single()
        assertEquals("http://${fake.host}/webcam/?action=stream", c.streamUrl)
        assertNull(c.snapshotUrl, "URL com credenciais é descartada")
    }

    private fun verifiedGcode(): app.qiwi.q2.domain.gcode.VerifiedGCode {
        val f = File(Files.createTempDirectory("up").toFile(), "c.gcode")
        f.writeText("PRINT_START BED=60 HOTEND=220 CHAMBER=0\nG90\nG1 X10 Y10 Z0.2\nG1 X20 Y20\n; printer_model = Q2\n")
        return GCodePreflight(TargetPrinterProfile.QIDI_Q2).verify(f, "cubo.gcode", GCodeProvenance("qidistudio", "x", true)).getOrThrow()
    }

    @Test fun `upload never starts printing and sends checksum`() = runBlocking<Unit> {
        val g = verifiedGcode()
        val receipt = adapter.upload(g).getOrThrow()
        assertFalse(receipt.printStarted)
        assertEquals(g.sha256, receipt.sha256)
        val req = fake.requests.single { it.requestUrl!!.encodedPath == "/server/files/upload" }
        val body = req.body.readUtf8()
        fun field(name: String) = Regex("name=\"$name\"\r\n(?:Content-Length: \\d+\r\n)?\r\n([^\r]*)").find(body)?.groupValues?.get(1)
        assertEquals("false", field("print"))
        assertEquals(g.sha256, field("checksum"))
        assertEquals("gcodes", field("root"))
        assertTrue(body.contains("filename=\"cubo.gcode\""))
    }

    @Test fun `upload detects tampering, checksum mismatch and unexpected auto start`() = runBlocking<Unit> {
        val g = verifiedGcode()
        g.file.appendText("G1 X999\n")
        assertIs<PrinterError.Blocked>(adapter.upload(g).exceptionOrNull())

        val g2 = verifiedGcode()
        fake.uploadStatus = 422
        assertTrue(adapter.upload(g2).exceptionOrNull()!!.message!!.contains("checksum"))

        fake.uploadStatus = 201; fake.printStartedOnUpload = true
        assertIs<PrinterError.UnknownOutcome>(adapter.upload(g2).exceptionOrNull())
    }

    @Test fun `commands require matching approval`() = runBlocking<Unit> {
        adapter.probe()
        val receipt = adapter.upload(verifiedGcode()).getOrThrow()
        val wrongAction = UserApproval.grant(PrinterAction.CANCEL, adapter.fingerprint(), receipt.sha256, now)
        assertIs<PrinterError.Blocked>(adapter.start(receipt, wrongAction).exceptionOrNull())
        val wrongPrinter = UserApproval.grant(PrinterAction.START, "moonraker:outra", receipt.sha256, now)
        assertIs<PrinterError.Blocked>(adapter.start(receipt, wrongPrinter).exceptionOrNull())
        val expired = UserApproval.grant(PrinterAction.PAUSE, adapter.fingerprint(), null, now - 120_000)
        assertIs<PrinterError.Blocked>(adapter.pause(expired).exceptionOrNull())
        assertTrue(fake.requests.none { it.requestUrl!!.encodedPath.startsWith("/printer/print/") }, "nada enviado sem aprovação válida")

        val ok = UserApproval.grant(PrinterAction.START, adapter.fingerprint(), receipt.sha256, now)
        assertEquals("cubo.gcode", adapter.start(receipt, ok).getOrThrow().filename)
        assertEquals("cubo.gcode", fake.requests.last().requestUrl!!.queryParameter("filename"))
    }

    @Test fun `start timeout is reported as unknown outcome, never retried`() = runBlocking<Unit> {
        adapter.probe()
        val receipt = adapter.upload(verifiedGcode()).getOrThrow()
        fake.dropStart = true
        val ok = UserApproval.grant(PrinterAction.START, adapter.fingerprint(), receipt.sha256, now)
        assertIs<PrinterError.UnknownOutcome>(adapter.start(receipt, ok).exceptionOrNull())
        assertEquals(1, fake.requests.count { it.requestUrl!!.encodedPath == "/printer/print/start" }, "exatamente uma tentativa")
    }

    @Test fun `503 with Retry-After is never retried for commands`() = runBlocking<Unit> {
        adapter.probe()
        fake.printState = "printing"
        fake.commandStatus = 503
        val ap = UserApproval.grant(PrinterAction.PAUSE, adapter.fingerprint(), null, now)
        assertTrue(adapter.pause(ap).isFailure)
        assertEquals(1, fake.requests.count { it.requestUrl!!.encodedPath == "/printer/print/pause" }, "exatamente uma tentativa")
    }

    @Test fun `identity check detects a different machine at the same address`() = runBlocking<Unit> {
        assertEquals("moonraker:qidi-q2-fake", adapter.verifyIdentity("moonraker:qidi-q2-fake").getOrThrow())
        fake.hostname = "outra-impressora"
        assertIs<PrinterError.Blocked>(adapter.verifyIdentity("moonraker:qidi-q2-fake").exceptionOrNull())
    }

    @Test fun `upload network failure is unknown outcome and last error is exposed`() = runBlocking<Unit> {
        val g = verifiedGcode()
        fake.down = true
        assertIs<PrinterError.UnknownOutcome>(adapter.upload(g).exceptionOrNull())
        fake.down = false
        fake.requireApiKey = "k"
        assertTrue(adapter.snapshotOnce().isFailure)
        assertIs<PrinterError.Unauthorized>(adapter.lastError)
        fake.requireApiKey = null
        assertTrue(adapter.snapshotOnce().isSuccess)
        assertNull(adapter.lastError)
    }

    @Test fun `network IO never runs on the calling thread`() = runBlocking<Unit> {
        // Simula a "main thread": um dispatcher de thread única marcada. A leitura HTTP deve ir para IO.
        val main = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "fake-main") }
        val threads = java.util.concurrent.CopyOnWriteArrayList<String>()
        // Registra a thread em que o CORPO da resposta é lido (é aí que o Android lança NetworkOnMainThread).
        val spyClient = okhttp3.OkHttpClient.Builder().addNetworkInterceptor { chain ->
            val resp = chain.proceed(chain.request())
            val delegate = resp.body!!
            val spied = object : okhttp3.ResponseBody() {
                override fun contentType() = delegate.contentType()
                override fun contentLength() = delegate.contentLength()
                private val src = object : okio.ForwardingSource(delegate.source()) {
                    override fun read(sink: okio.Buffer, byteCount: Long): Long {
                        threads += Thread.currentThread().name
                        return super.read(sink, byteCount)
                    }
                }.buffer()
                override fun source(): okio.BufferedSource = src
            }
            resp.newBuilder().body(spied).build()
        }.build()
        val a = MoonrakerPrinterAdapter(Endpoint(fake.host, fake.port), httpClient = spyClient)
        kotlinx.coroutines.withContext(main.asCoroutineDispatcher()) {
            assertTrue(a.snapshotOnce().isSuccess)
        }
        main.shutdown()
        assertTrue(threads.isNotEmpty() && threads.none { it.startsWith("fake-main") }, threads.toString())
    }

    @Test fun `poll interval adapts live and is clamped`() = runBlocking<Unit> {
        assertEquals(500L, PollTiming.clamp(10))
        assertEquals(60_000L, PollTiming.clamp(999_999))
        assertEquals(250L, PollTiming.nextSlice(0, 10_000))
        assertEquals(0L, PollTiming.nextSlice(1_000, 1_000))
        // Intervalo encurtado durante a espera: a fatia seguinte já respeita o novo valor.
        assertEquals(0L, PollTiming.nextSlice(1_250, 1_000))
        var interval = 60_000L
        adapter.intervalProvider = { interval }
        val got = mutableListOf<PrinterSnapshot>()
        val job = launch { adapter.status().take(2).toList(got) }
        delay(600)
        interval = 500L // tela da impressora aberta: deve ler de novo logo
        withTimeout(5_000) { job.join() }
        assertEquals(2, got.size)
    }
}



class SimulatedPrinterAdapterTest {
    @Test fun `simulator is always labeled mock and refuses commands`() = runBlocking<Unit> {
        val sim = SimulatedPrinterAdapter(clock = { 90_000L })
        val s = sim.snapshotOnce().getOrThrow()
        assertEquals(DataOrigin.MOCK, s.origin)
        assertEquals(PrinterState.HEATING, s.state)
        assertEquals(PrinterState.PRINTING, sim.snapshotAt(200_000L).state)
        assertEquals(PrinterState.READY, sim.snapshotAt(10_000L).state)
        val ap = UserApproval.grant(PrinterAction.PAUSE, "x", null, 0)
        assertIs<PrinterError.Blocked>(sim.pause(ap).exceptionOrNull())
    }

}
