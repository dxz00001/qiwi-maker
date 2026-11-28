package app.qiwi.q2.android

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.qiwi.q2.domain.SafetyGate
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * Testes ponta a ponta no aparelho/emulador real.
 * O teste da impressora exige um Moonraker FALSO (scripts/fake_moonraker.py) acessível no
 * endereço passado em `-Pandroid.testInstrumentationRunnerArguments.fakeMoonraker=10.0.2.2:7125`;
 * sem o argumento ele é ignorado. Nenhuma impressora real é contatada.
 */
@RunWith(AndroidJUnit4::class)
class EndToEndTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    @After fun tearDown() { scenario?.close() }

    private fun launch(intent: Intent? = null) {
        val i = intent ?: Intent(ctx, MainActivity::class.java)
        i.setClass(ctx, MainActivity::class.java)
        scenario = ActivityScenario.launch(i)
        compose.waitForIdle()
    }

    private fun waitForText(text: String, substring: Boolean = false, timeoutMs: Long = 20_000) {
        try {
            compose.waitUntil(timeoutMs) {
                compose.onAllNodesWithText(text, substring = substring, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
        } catch (e: ComposeTimeoutException) {
            shot("FALHA_esperando_${text.take(20).replace(Regex("[^A-Za-z0-9]"), "_")}")
            throw AssertionError("Texto \"$text\" não apareceu em ${timeoutMs}ms", e)
        }
    }

    private fun shot(name: String) {
        runCatching {
            compose.waitForIdle()
            val bmp = compose.onRoot().captureToImage().asAndroidBitmap()
            val dir = File(ctx.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
            FileOutputStream(File(dir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun SemanticsNodeInteractionCollection.isNotEmpty() = fetchSemanticsNodes().isNotEmpty()

    @Test
    fun addPrinterProbeAndLiveStatusAgainstFakeMoonraker() {
        val fake = InstrumentationRegistry.getArguments().getString("fakeMoonraker")
        assumeTrue("Moonraker falso não configurado", !fake.isNullOrBlank())
        launch()

        compose.onNodeWithTag("nav_devices").performClick()
        waitForText("Adicionar", substring = true)
        compose.onAllNodesWithText("Adicionar", substring = true)[0].performClick()
        waitForText("IP ou nome na rede")

        compose.onNodeWithText("Nome").performTextClearance()
        compose.onNodeWithText("Nome").performTextInput("Q2 Fake CI")
        compose.onNodeWithText("IP ou nome na rede").performTextInput(fake!!)
        compose.onNodeWithText("Testar conexão (somente leitura)").performScrollTo().performClick()

        waitForText("Impressora respondeu")
        compose.onNodeWithText("Detalhes da conexão").performScrollTo().performClick()
        waitForText("fake-q2")                    // hostname vindo de /printer/info
        waitForText("/printer/objects/query", substring = true)
        shot("05_sondagem_fake")

        compose.onNodeWithText("Salvar impressora").performScrollTo().performClick()

        // Detalhe: status AO VIVO vindo do Moonraker falso (estado "printing").
        waitForText("Imprimindo", timeoutMs = 30_000)
        waitForText(SafetyGate.LOCKED_MESSAGE)    // P0-01 ativo
        shot("06_status_fake")

        // Pausar existe mas está travado pela política: o motivo é exibido.
        assertTrue(compose.onAllNodes(hasText(SafetyGate.LOCKED_MESSAGE)).isNotEmpty())
        compose.onAllNodesWithText("Pausar")[0].assertIsNotEnabled()
    }

    @Test
    fun sharedMakerWorldLinkIsSavedToLibrary() {
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "Olha este modelo: https://makerworld.com/pt/models/987654-suporte-teste-ci?from=share#profileId-111")
        }
        launch(share)
        compose.onNodeWithTag("nav_models").performClick()
        waitForText("Suporte Teste Ci", substring = true)
        shot("07_link_compartilhado")
    }

    private fun assertTrue(v: Boolean) { if (!v) throw AssertionError("condição falsa") }
}
