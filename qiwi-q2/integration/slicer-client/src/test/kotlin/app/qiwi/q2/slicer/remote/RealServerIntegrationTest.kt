package app.qiwi.q2.slicer.remote

import app.qiwi.q2.domain.gcode.GCodePreflight
import app.qiwi.q2.domain.gcode.GCodeProvenance
import app.qiwi.q2.domain.gcode.GCodeToolpathParser
import app.qiwi.q2.domain.slicing.SliceFeature
import app.qiwi.q2.domain.slicing.SliceProgress
import app.qiwi.q2.domain.slicing.SliceRequest
import app.qiwi.q2.model.TargetPrinterProfile
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Integração REAL: app (cliente Kotlin) ↔ slice-api ↔ OrcaSlicer. Ignorado sem as variáveis:
 * QIWI_SLICER_URL, QIWI_SLICER_CODE (código de pareamento), QIWI_SLICER_MODELS (pasta com .stl/.3mf).
 */
class RealServerIntegrationTest {
    @Test fun `pair, slice real models, verify hash, preflight and toolpath`() = runBlocking<Unit> {
        val url = System.getenv("QIWI_SLICER_URL"); val code = System.getenv("QIWI_SLICER_CODE")
        val models = System.getenv("QIWI_SLICER_MODELS")?.let(::File)
        assumeTrue(url != null && code != null && models != null && models.isDirectory, "servidor real não configurado")
        val token = QiwiSlicerClient(url!!, null).exchangePairingCode(code!!)
        val client = QiwiSlicerClient(url, token)
        val caps = client.capabilities()
        println("REAL capabilities: engine=${caps.engine.id} ${caps.engine.version} mock=${caps.engine.isMock} profiles=${caps.profiles.map { it.id + (if (it.usable) "(ok)" else "(problemas: ${it.problems})") }} quality=${caps.profiles.firstOrNull()?.qualityPresets} validated=${caps.validatedProfiles}")
        val out = Files.createTempDirectory("real-slice").toFile()
        val engine = RemoteSliceEngine(client, out, pollIntervalMs = 500)
        val ecaps = engine.capabilities()
        assertTrue(ecaps.available, ecaps.unavailableReason)
        val files = models!!.listFiles().orEmpty().filter { it.extension.lowercase() in setOf("stl", "3mf") }.sortedBy { it.name }
        assumeTrue(files.isNotEmpty())
        for ((i, f) in files.withIndex()) {
            val started = System.currentTimeMillis()
            val events = engine.slice(SliceRequest("real-$i-${System.nanoTime()}", "x", "qidi-q2",
                setOf(if (f.extension.lowercase() == "3mf") SliceFeature.THREE_MF else SliceFeature.STL),
                emptyList(), "balanced", f.path, f.name, consent = true)).toList()
            val last = events.last()
            if (last is SliceProgress.Failed) println("REAL ${f.name}: FALHOU — ${last.reason}")
            val done = assertIs<SliceProgress.Done>(last, "${f.name}: $last")
            for (p in done.plates) {
                val g = File(p.gcodePath)
                val report = g.inputStream().use { GCodePreflight(TargetPrinterProfile.QIDI_Q2).analyze(it, GCodeProvenance(done.engineId, done.engineVersion, true)) }
                val tp = g.inputStream().use { GCodeToolpathParser.parse(it) }
                println("REAL ${f.name} placa ${p.plateId}: ${System.currentTimeMillis() - started} ms, ${g.length()} bytes, sha=${p.sha256.take(12)}…, " +
                    "tempo=${p.estimatedTimeSec}s filamento=${p.filamentGrams}g camadas=${p.layerCount}/${tp.layers.size}, " +
                    "modelo=${report.manifest.declaredPrinterModel} bico=${report.manifest.maxNozzleTempC} mesa=${report.manifest.maxBedTempC}, " +
                    "pré-voo=${if (report.passed) "APROVADO" else "BLOQUEADO " + report.blocking.map { it.code }} experimental=${done.experimental}")
                assertEquals(p.sha256, app.qiwi.q2.domain.gcode.sha256Of(g))
                assertTrue(report.passed, "${f.name}: ${report.blocking}")
                assertTrue(tp.layers.isNotEmpty() && tp.maxX <= 270.5 && tp.maxY <= 270.5)
            }
        }
    }
}
