package app.qiwi.q2.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.qiwi.q2.android.gcode.RemoteFileNames
import app.qiwi.q2.android.slicer.SlicedSource
import app.qiwi.q2.android.slicing.local.LocalSliceEngine
import app.qiwi.q2.domain.gcode.GCodePreflight
import app.qiwi.q2.domain.gcode.sha256Of
import app.qiwi.q2.domain.slicing.SliceProgress
import app.qiwi.q2.domain.slicing.SliceRequest
import app.qiwi.q2.model.Endpoint
import app.qiwi.q2.model.TargetPrinterProfile
import app.qiwi.q2.printer.moonraker.MoonrakerPrinterAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Ponta a ponta NO APARELHO, sem impressora: fatia um cubo com o motor do celular (Kiri:Moto),
 * passa no pré-voo (com a confirmação do experimental) e ENVIA ao Moonraker FALSO
 * (`scripts/fake_moonraker.py`, `-e fakeMoonraker 10.0.2.2:7125`). O fake confere o checksum e
 * registra o pedido; o teste exige print=false e o SHA-256 do arquivo verificado. Nada é iniciado.
 */
@RunWith(AndroidJUnit4::class)
class LocalSliceSendDeviceTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    private suspend fun fakeGet(base: String, path: String): JSONObject = withContext(Dispatchers.IO) {
        JSONObject(fixtureHttp("GET", "http://$base$path"))
    }

    @Test
    fun slicesCubeOnPhoneAndUploadsToFakeWithPrintFalseAndChecksum() = runBlocking<Unit> {
        val fake = InstrumentationRegistry.getArguments().getString("fakeMoonraker")
        assumeTrue("Moonraker falso não configurado", !fake.isNullOrBlank())
        val (host, port) = fake!!.split(":").let { it[0] to (it.getOrNull(1)?.toIntOrNull() ?: 7125) }

        val stl = File(ctx.cacheDir, "cubo20-send.stl").apply { writeBytes(cubeStl(20f)) }
        val engine = LocalSliceEngine(ctx)
        assumeTrue("motor local indisponível", engine.capabilities().available)
        val request = SliceRequest(
            jobId = "itest-local-send-1", modelSha256 = "", targetProfileId = TargetPrinterProfile.QIDI_Q2.id,
            requiredFeatures = emptySet(), plateIds = listOf(1), preset = "balanced",
            inputPath = stl.absolutePath, inputFileName = "cubo20.stl", filamentPresets = listOf("PLA"), consent = true,
        )
        val events = mutableListOf<SliceProgress>()
        withTimeout(180_000L) { engine.slice(request).collect { events += it } }
        val done = events.filterIsInstance<SliceProgress.Done>().firstOrNull()
            ?: throw AssertionError("fatiamento não concluiu: ${events.takeLast(5)}")

        val gcode = File(done.gcodePath)
        val remote = RemoteFileNames.sanitize("Cubo de calibração 20 mm (PLA) | teste 🧪.gcode")
        val verified = GCodePreflight(TargetPrinterProfile.QIDI_Q2)
            .verify(gcode, remote, SlicedSource(done.engineId, done.engineVersion, done.experimental).provenance(userConfirmed = true))
            .getOrElse { throw AssertionError("pré-voo recusou: ${it.message}") }

        // O CI sobe o fake em "printing" (outros testes); envio só com a impressora parada.
        fakeGet(fake, "/fake/state?state=standby")
        try {
            val before = fakeGet(fake, "/fake/uploads").getJSONObject("result").getJSONArray("uploads").length()
            val receipt = MoonrakerPrinterAdapter(Endpoint(host, port), httpClient = app.qiwi.q2.android.printer.TrustedLocalHttp.clientFor(Endpoint(host, port).baseUrl, MoonrakerPrinterAdapter.defaultHttpClient())).upload(verified)
                .getOrElse { throw AssertionError("envio falhou: ${it.message}") }
            assertFalse(receipt.printStarted)
            assertEquals(sha256Of(gcode), receipt.sha256)
            val uploads = fakeGet(fake, "/fake/uploads").getJSONObject("result").getJSONArray("uploads")
            assertEquals(before + 1, uploads.length())
            val u = uploads.getJSONObject(uploads.length() - 1)
            assertEquals("false", u.getString("print"))
            assertEquals(verified.sha256, u.getString("checksum"))
            assertEquals(u.getString("checksum"), u.getString("sha256"))
            assertEquals(remote, u.getString("filename"))
            assertTrue(remote.endsWith(".gcode"))
        } finally {
            fakeGet(fake, "/fake/state?state=printing")
        }
    }

    /** STL binário de um cubo com lado [s] mm, apoiado em z=0. */
    private fun cubeStl(s: Float): ByteArray {
        val v = arrayOf(
            floatArrayOf(0f, 0f, 0f), floatArrayOf(s, 0f, 0f), floatArrayOf(s, s, 0f), floatArrayOf(0f, s, 0f),
            floatArrayOf(0f, 0f, s), floatArrayOf(s, 0f, s), floatArrayOf(s, s, s), floatArrayOf(0f, s, s),
        )
        val tris = arrayOf(
            intArrayOf(0, 2, 1), intArrayOf(0, 3, 2), intArrayOf(4, 5, 6), intArrayOf(4, 6, 7),
            intArrayOf(0, 1, 5), intArrayOf(0, 5, 4), intArrayOf(1, 2, 6), intArrayOf(1, 6, 5),
            intArrayOf(2, 3, 7), intArrayOf(2, 7, 6), intArrayOf(3, 0, 4), intArrayOf(3, 4, 7),
        )
        val buf = ByteBuffer.allocate(84 + tris.size * 50).order(ByteOrder.LITTLE_ENDIAN)
        buf.position(80); buf.putInt(tris.size)
        for (t in tris) {
            repeat(3) { buf.putFloat(0f) }
            for (i in t) v[i].forEach { buf.putFloat(it) }
            buf.putShort(0)
        }
        return buf.array()
    }
}
