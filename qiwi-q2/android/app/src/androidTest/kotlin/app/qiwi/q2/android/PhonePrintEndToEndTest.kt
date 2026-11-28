package app.qiwi.q2.android

import android.content.Intent
import android.graphics.Bitmap
import android.util.Log
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.qiwi.q2.android.library.ImportOrigin
import app.qiwi.q2.android.library.ImportOutcome
import app.qiwi.q2.android.slicing.local.SyntheticProjects
import app.qiwi.q2.model.Endpoint
import app.qiwi.q2.model.ModelSourceType
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * PROVA de ponta a ponta no emulador, com o fatiador REAL do celular e o Moonraker FALSO do CI
 * (`-Pandroid.testInstrumentationRunnerArguments.fakeMoonraker=10.0.2.2:7125`): importa (pela mesma função que o
 * "Imprimir na Q2" usa depois do download) um 3MF estilo Bambu com 2 placas e um STL, abre a folha "Imprimir na Q2"
 * pela UI real, espera preparar NESTE celular, confirma o arquivo experimental, toca em "Enviar para a QIDI Q2" e
 * confirma; confere no fake que o arquivo chegou com print=false, checksum certo, nome válido e o `printer_model`
 * da Q2 no G-code. Repete para a placa 2. Sem iniciar NADA (o fake recusa print=true).
 */
@RunWith(AndroidJUnit4::class)
class PhonePrintEndToEndTest {
    @get:Rule val compose = createEmptyComposeRule()
    private var scenario: ActivityScenario<MainActivity>? = null
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val ctx get() = inst.targetContext
    private val app get() = ctx.applicationContext as QiwiApp
    private val cleanup = ArrayList<suspend () -> Unit>()

    private fun fake(): String? = InstrumentationRegistry.getArguments().getString("fakeMoonraker")?.takeIf { it.isNotBlank() }

    private fun http(method: String, path: String): String = fixtureHttp(method, "http://${fake()}$path")

    @After fun tearDown() {
        scenario?.close()
        runBlocking { cleanup.reversed().forEach { runCatching { it() } } }
        if (fake() != null) runCatching { http("POST", "/fake/state?state=printing") }
    }

    private fun shot(name: String) {
        runCatching { compose.waitForIdle() }
        Thread.sleep(500)
        runCatching {
            val bmp = inst.uiAutomation.takeScreenshot() ?: return
            val dir = File(ctx.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
            FileOutputStream(File(dir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            Log.i("ITEST", "screenshot $name")
        }
    }

    private fun exists(m: androidx.compose.ui.test.SemanticsMatcher) =
        compose.onAllNodes(m, useUnmergedTree = false).fetchSemanticsNodes().isNotEmpty()

    /** Espera o "Enviar" habilitar; marca "Confio neste arquivo experimental" quando ela aparecer ao lado do botão. */
    private fun waitReadyToSend(step: String, timeoutMs: Long = 6 * 60_000L) {
        val deadline = System.currentTimeMillis() + timeoutMs
        var lastLog = 0L
        while (System.currentTimeMillis() < deadline) {
            val trust = compose.onAllNodes(hasTestTag("trust_near_send")).fetchSemanticsNodes()
            if (trust.isNotEmpty() && trust.first().config.getOrNull(SemanticsProperties.ToggleableState) != androidx.compose.ui.state.ToggleableState.On) {
                compose.onAllNodes(hasTestTag("trust_near_send"))[0].performScrollTo().performClick()
                shot("${step}_confirmar_experimental")
            }
            if (exists(hasTestTag("send_only_button") and isEnabled())) return
            if (System.currentTimeMillis() - lastLog > 15_000) {
                lastLog = System.currentTimeMillis()
                val texts = compose.onAllNodes(hasText("Preparando", substring = true) or hasText("Erro", substring = true) or hasText("Sem lugar", substring = true), useUnmergedTree = true)
                    .fetchSemanticsNodes().mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.joinToString() }
                Log.i("ITEST", "$step esperando preparo: $texts")
                if (texts.any { it.startsWith("Erro") || it.startsWith("Sem lugar") }) { shot("FALHA_$step"); throw AssertionError("$step: $texts") }
            }
            Thread.sleep(1_000)
        }
        shot("FALHA_$step")
        throw AssertionError("$step: o botão Enviar não habilitou em ${timeoutMs / 1000}s")
    }

    private fun sendAndCheck(step: String) {
        http("POST", "/fake/reset_uploads")
        compose.onAllNodes(hasTestTag("send_only_button") and isEnabled())[0].performScrollTo().performClick()
        compose.waitUntil(15_000) { exists(hasText("Confirmar envio")) }
        shot("${step}_confirmar_envio")
        compose.onAllNodesWithText("Confirmar envio")[0].performClick()
        compose.waitUntil(60_000) { compose.onAllNodesWithText("Enviado", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        shot("${step}_enviado")
        // Evidência no fake: print=false, checksum, nome válido e printer_model da Q2 no G-code.
        val up = JSONObject(http("GET", "/fake/uploads")).getJSONObject("result").getJSONArray("uploads")
        check(up.length() == 1) { "$step: esperava 1 envio, veio ${up.length()}" }
        val u = up.getJSONObject(0)
        check(u.optString("print") == "false") { "$step: print=${u.optString("print")}" }
        check(u.optString("checksum").equals(u.optString("sha256"), ignoreCase = true)) { "$step: checksum ${u.optString("checksum")} != ${u.optString("sha256")}" }
        check(Regex("[A-Za-z0-9._ ()-]{1,200}\\.gcode").matches(u.optString("filename"))) { "$step: nome inválido ${u.optString("filename")}" }
        val last = JSONObject(http("GET", "/fake/last_upload")).getJSONObject("result")
        val text = last.optString("head") + "\n" + last.optString("tail")
        check(Regex("(?i)printer_model\\s*=.*q2").containsMatchIn(text)) { "$step: G-code sem printer_model da Q2" }
        Log.i("ITEST", "$step OK: ${u.optString("filename")} ${u.optInt("size")} bytes, print=false")
    }

    private fun setUpPrinterAndImport(file: File, name: String, title: String): String = runBlocking {
        val (host, port) = fake()!!.split(':').let { it[0] to (it.getOrNull(1)?.toIntOrNull() ?: 7125) }
        val c = app.container
        val printerId = c.printers.addPrinter("Q2 Fake E2E", Endpoint(host, port), null, null)
        cleanup += { c.printers.delete(printerId) }
        val out = c.importer.importFile(file, name, ImportOrigin(ModelSourceType.MAKERWORLD, title = title))
        val id = when (out) {
            is ImportOutcome.Imported -> out.modelId
            is ImportOutcome.Duplicate -> out.existingModelId
            is ImportOutcome.Failed -> throw AssertionError("importação falhou: ${out.reason}")
        }
        cleanup += { c.library.deleteModel(id) }
        id
    }

    private fun openSheet(modelId: String) {
        scenario = ActivityScenario.launch(Intent(ctx, MainActivity::class.java))
        inst.runOnMainSync { app.container.intake.requestQuickPrint(modelId) }
        compose.waitUntil(20_000) { exists(hasText("Imprimir na Q2")) }
    }

    @Test fun bambuMultiPlate3mfIsPreparedOnPhoneAndSentForBothPlates() {
        assumeTrue("Moonraker falso não configurado", fake() != null)
        http("POST", "/fake/state?state=standby")
        val f = File(ctx.cacheDir, "e2e-llaveros.3mf").also { SyntheticProjects.bambuMultiPlate(it, filament = "PLA", layer = "0.2") }
        val id = setUpPrinterAndImport(f, "e2e-llaveros.3mf", "Llaveros E2E")
        openSheet(id)
        shot("20_folha_aberta")
        waitReadyToSend("21_placa1")
        shot("21_placa1_pronto")
        sendAndCheck("22_placa1")
        // Placa 2: tocar na miniatura já prepara aquela placa.
        compose.waitUntil(10_000) { exists(hasContentDescription("Placa 2")) }
        compose.onAllNodes(hasContentDescription("Placa 2"), useUnmergedTree = true)[0].performClick()
        shot("23_placa2_preparando")
        waitReadyToSend("24_placa2")
        sendAndCheck("25_placa2")
    }

    @Test fun stlIsPreparedOnPhoneAndSent() {
        assumeTrue("Moonraker falso não configurado", fake() != null)
        http("POST", "/fake/state?state=standby")
        val f = File(ctx.cacheDir, "e2e-cubo.stl").also { SyntheticProjects.binaryStl(it, listOf(SyntheticProjects.box(0.0, 0.0, 0.0, 20.0, 20.0, 20.0))) }
        val id = setUpPrinterAndImport(f, "e2e-cubo.stl", "Cubo E2E")
        openSheet(id)
        shot("26_stl_folha")
        waitReadyToSend("27_stl")
        sendAndCheck("28_stl")
    }
}
