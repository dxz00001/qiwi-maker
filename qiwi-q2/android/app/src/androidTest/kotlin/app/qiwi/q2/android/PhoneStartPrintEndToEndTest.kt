package app.qiwi.q2.android

import android.content.Intent
import android.graphics.Bitmap
import android.util.Log
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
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
 * "Imprimir na Q2" COMPLETO no emulador, só contra o Moonraker FALSO do CI (nunca uma impressora real):
 * importa um 3MF Bambu (2 placas) e um STL, abre a folha, espera preparar NO CELULAR, marca a confiança,
 * toca "Imprimir na Q2", faz a liberação inline UMA vez, confirma [Imprimir] e confere no fake: upload com
 * checksum certo, `/fake/last_start` com o nome certo e o estado "printing". Na 2ª impressão a liberação não
 * pergunta de novo.
 */
@RunWith(AndroidJUnit4::class)
class PhoneStartPrintEndToEndTest {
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
        if (fake() != null) runCatching { http("POST", "/fake/reset_start"); http("POST", "/fake/state?state=printing") }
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

    private fun exists(m: androidx.compose.ui.test.SemanticsMatcher) = compose.onAllNodes(m).fetchSemanticsNodes().isNotEmpty()

    private fun waitReady(step: String, timeoutMs: Long = 6 * 60_000L) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val trust = compose.onAllNodes(hasTestTag("trust_near_send")).fetchSemanticsNodes()
            if (trust.isNotEmpty() && trust.first().config.getOrNull(SemanticsProperties.ToggleableState) != androidx.compose.ui.state.ToggleableState.On) {
                compose.onAllNodes(hasTestTag("trust_near_send"))[0].performScrollTo().performClick()
            }
            if (exists(hasTestTag("print_start_button") and isEnabled())) return
            Thread.sleep(1_000)
        }
        shot("FALHA_$step")
        throw AssertionError("$step: o botão Imprimir na Q2 não habilitou")
    }

    /** Toca em Imprimir na Q2, libera (se a folha pedir) e confirma [Imprimir]; devolve se a liberação apareceu. */
    private fun printNow(step: String): Boolean {
        compose.onAllNodes(hasTestTag("print_start_button") and isEnabled())[0].assertIsDisplayed().performClick()
        compose.waitUntil(15_000) { exists(hasTestTag("inline_unlock_confirm")) || exists(hasTestTag("print_confirm")) }
        var unlocked = false
        if (exists(hasTestTag("inline_unlock_confirm"))) {
            shot("${step}_liberar")
            compose.onAllNodes(hasTestTag("inline_unlock_owner"))[0].performClick()
            compose.onAllNodes(hasTestTag("inline_unlock_confirm") and isEnabled())[0].performClick()
            unlocked = true
            compose.waitUntil(15_000) { exists(hasTestTag("print_confirm")) }
        }
        shot("${step}_confirmar")
        compose.onAllNodes(hasTestTag("print_confirm"))[0].performClick()
        compose.waitUntil(120_000) { exists(hasTestTag("printing_now")) || exists(hasTestTag("start_retry")) }
        shot("${step}_resultado")
        check(exists(hasTestTag("printing_now"))) { "$step: não chegou em \"Imprimindo!\"" }
        check(exists(hasTestTag("confirmed_on_q2"))) { "$step: faltou \"Confirmado na Q2\"" }
        return unlocked
    }

    private fun checkFake(step: String) {
        val up = JSONObject(http("GET", "/fake/uploads")).getJSONObject("result").getJSONArray("uploads")
        check(up.length() == 1) { "$step: esperava 1 envio, veio ${up.length()}" }
        val u = up.getJSONObject(0)
        check(u.optString("print") == "false") { "$step: o upload deve ser print=false" }
        check(u.optString("checksum").equals(u.optString("sha256"), ignoreCase = true)) { "$step: checksum diferente" }
        val start = JSONObject(http("GET", "/fake/last_start")).getJSONObject("result")
        check(start.optBoolean("seen")) { "$step: o fake não recebeu o início" }
        check(start.optString("filename") == u.optString("filename")) { "$step: início de ${start.optString("filename")} != enviado ${u.optString("filename")}" }
        check(start.optInt("count") == 1) { "$step: o início deve ser pedido UMA vez (veio ${start.optInt("count")})" }
        Log.i("ITEST", "$step OK: ${u.optString("filename")} iniciado, plateindex=${start.optString("plateindex")}")
    }

    private fun resetFake() {
        http("POST", "/fake/reset_start"); http("POST", "/fake/reset_uploads"); http("POST", "/fake/state?state=standby")
    }

    private fun importModel(file: File, name: String, title: String): String = runBlocking {
        val c = app.container
        val out = c.importer.importFile(file, name, ImportOrigin(ModelSourceType.MAKERWORLD, title = title))
        val id = when (out) {
            is ImportOutcome.Imported -> out.modelId
            is ImportOutcome.Duplicate -> out.existingModelId
            is ImportOutcome.Failed -> throw AssertionError("importação falhou: ${out.reason}")
        }
        cleanup += { c.library.deleteModel(id) }
        id
    }

    private fun addPrinter(): String = runBlocking {
        val (host, port) = fake()!!.split(':').let { it[0] to (it.getOrNull(1)?.toIntOrNull() ?: 7125) }
        val c = app.container
        val id = c.printers.addPrinter("Q2 Fake Start", Endpoint(host, port), null, null)
        cleanup += { c.settings.setPrinterUnlock(id, null); c.printers.delete(id) }
        id
    }

    private fun openSheet(modelId: String) {
        scenario = ActivityScenario.launch(Intent(ctx, MainActivity::class.java))
        inst.runOnMainSync { app.container.intake.requestQuickPrint(modelId) }
        compose.waitUntil(20_000) { exists(hasText("Imprimir na Q2")) }
    }

    @Test fun stlPrintsOnTheFakeAndAsksUnlockOnlyOnce() {
        assumeTrue("Moonraker falso não configurado", fake() != null)
        resetFake()
        addPrinter()
        val f1 = File(ctx.cacheDir, "start-cubo1.stl").also { SyntheticProjects.binaryStl(it, listOf(SyntheticProjects.box(0.0, 0.0, 0.0, 20.0, 20.0, 20.0))) }
        openSheet(importModel(f1, "start-cubo1.stl", "Cubo Start 1"))
        shot("30_folha")
        waitReady("31_stl")
        val asked = printNow("32_stl")
        check(asked) { "a primeira impressão deveria pedir a liberação inline" }
        checkFake("33_stl")
        shot("34_imprimindo")
        // Segunda impressão da MESMA impressora: nunca mais pergunta a liberação.
        scenario?.close()
        resetFake()
        val f2 = File(ctx.cacheDir, "start-cubo2.stl").also { SyntheticProjects.binaryStl(it, listOf(SyntheticProjects.box(0.0, 0.0, 0.0, 30.0, 20.0, 10.0))) }
        openSheet(importModel(f2, "start-cubo2.stl", "Cubo Start 2"))
        waitReady("35_stl2")
        val askedAgain = printNow("36_stl2")
        check(!askedAgain) { "a liberação não deveria ser pedida de novo" }
        checkFake("37_stl2")
    }

    @Test fun bambuPlate2PrintsOnTheFake() {
        assumeTrue("Moonraker falso não configurado", fake() != null)
        resetFake()
        addPrinter()
        val f = File(ctx.cacheDir, "start-llaveros.3mf").also { SyntheticProjects.bambuMultiPlate(it, filament = "PLA", layer = "0.2") }
        openSheet(importModel(f, "start-llaveros.3mf", "Llaveros Start"))
        waitReady("38_placa1")
        compose.waitUntil(10_000) { compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Placa 2")).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Placa 2"))[0].performClick()
        Thread.sleep(1_500)
        waitReady("39_placa2")
        printNow("3a_placa2")
        checkFake("3b_placa2")
    }
}
