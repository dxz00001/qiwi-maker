package app.qiwi.q2.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.qiwi.q2.android.slicing.local.LocalSliceEngine
import app.qiwi.q2.domain.gcode.GCodePreflight
import app.qiwi.q2.android.slicer.SlicedSource
import app.qiwi.q2.domain.slicing.SliceProgress
import app.qiwi.q2.domain.slicing.SliceRequest
import app.qiwi.q2.model.TargetPrinterProfile
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Fatiamento NO APARELHO: o motor local (Kiri:Moto em WebView oculto) fatia um cubo de 20 mm e o
 * G-code resultante precisa passar no pré-voo real da Q2. Nada é enviado a impressora alguma.
 */
@RunWith(AndroidJUnit4::class)
class LocalSlicerDeviceTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun slicesCubeOnDeviceAndPassesPreflight() = runBlocking<Unit> {
        val stl = File(ctx.cacheDir, "cubo20-test.stl").apply { writeBytes(cubeStl(20f)) }
        val engine = LocalSliceEngine(ctx)
        val caps = engine.capabilities()
        assertTrue("motor local indisponível: ${caps}", caps.available)

        val request = SliceRequest(
            jobId = "itest-local-1",
            modelSha256 = "",
            targetProfileId = TargetPrinterProfile.QIDI_Q2.id,
            requiredFeatures = emptySet(),
            plateIds = listOf(1),
            preset = "balanced",
            inputPath = stl.absolutePath,
            inputFileName = "cubo20.stl",
            filamentPresets = listOf("PLA"),
            consent = true,
        )
        // O motor falha sozinho (pronto 30 s, silêncio 120 s); 180 s aqui é só a rede de segurança.
        val events = mutableListOf<SliceProgress>()
        try {
            withTimeout(180_000L) { engine.slice(request).collect { events += it } }
        } catch (e: TimeoutCancellationException) {
            throw AssertionError("fatiamento travou (180 s); últimos eventos: ${events.takeLast(5)} — veja `adb logcat -s QiwiLocalSlicer chromium`")
        }
        val done = events.filterIsInstance<SliceProgress.Done>().firstOrNull()
            ?: throw AssertionError("fatiamento não concluiu: ${events.takeLast(5)}")
        assertTrue("deve ser experimental", done.experimental)

        val gcode = File(done.gcodePath)
        assertTrue("G-code vazio", gcode.length() > 10_000)
        val source = SlicedSource(done.engineId, done.engineVersion, done.experimental)
        val preflight = GCodePreflight(TargetPrinterProfile.QIDI_Q2)
        // Sem a confirmação do usuário, G-code experimental é sempre recusado.
        assertTrue(
            "experimental sem confirmação deveria ser recusado",
            preflight.verify(gcode, "cubo20.gcode", source.provenance(userConfirmed = false)).isFailure,
        )
        // Com a confirmação ("Entendo que este G-code é experimental…"), o conteúdo precisa passar no pré-voo.
        val verified = preflight.verify(gcode, "cubo20.gcode", source.provenance(userConfirmed = true))
        assertTrue("pré-voo recusou: ${verified.exceptionOrNull()?.message}", verified.isSuccess)
        android.util.Log.i("ITEST", "local slice ok: ${gcode.length()} bytes, ${done.plates.firstOrNull()?.estimatedTimeSec}s")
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
