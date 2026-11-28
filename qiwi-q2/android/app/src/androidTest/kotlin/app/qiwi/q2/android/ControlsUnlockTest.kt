package app.qiwi.q2.android

import android.content.Intent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.qiwi.q2.android.printer.ControlCommand
import app.qiwi.q2.android.printer.ControlUnlock
import app.qiwi.q2.android.printer.Heater
import app.qiwi.q2.domain.OperationPolicy
import app.qiwi.q2.domain.SafetyGate
import app.qiwi.q2.model.DataOrigin
import app.qiwi.q2.model.PrinterSnapshot
import app.qiwi.q2.model.PrinterState
import app.qiwi.q2.model.Temperature
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlinx.coroutines.runBlocking

/**
 * Libera os controles no Moonraker FALSO e define a temperatura do bico, conferindo no fake que o
 * comando chegou. Só roda com `fakeMoonraker` configurado E quando a OperationPolicy (core) já
 * permite HEAT com a impressora pronta e os controles liberados — até lá, é ignorado (assume).
 */
@RunWith(AndroidJUnit4::class)
class ControlsUnlockTest {
    @get:Rule
    val compose = createEmptyComposeRule()
    private var scenario: ActivityScenario<MainActivity>? = null
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    @After fun tearDown() {
        scenario?.close()
        fake()?.let { runCatching { http("POST", "http://$it/fake/state?state=printing") } }
        // Isolamento: remove as impressoras e liberações criadas aqui, para que os outros
        // testes (ex.: EndToEndTest, que exige a trava P0-01 ativa) comecem do zero.
        runBlocking {
            val c = (ctx.applicationContext as QiwiApp).container
            for (p in c.printers.getAll()) {
                c.settings.setPrinterUnlock(p.id, null)
                c.printers.delete(p.id)
            }
        }
    }

    private fun fake(): String? = InstrumentationRegistry.getArguments().getString("fakeMoonraker")?.takeIf { it.isNotBlank() }

    private fun http(method: String, url: String): String = fixtureHttp(method, url)

    private fun waitForText(text: String, timeoutMs: Long = 20_000) =
        compose.waitUntil(timeoutMs) { compose.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun unlockAndSetNozzleTemperatureOnFake() {
        val fake = fake()
        assumeTrue("Moonraker falso não configurado", fake != null)
        val ready = PrinterSnapshot(
            PrinterState.READY, "ready", null, Temperature(25.0, 0.0), Temperature(25.0, 0.0), null,
            null, null, null, null, null, null, 1_000, DataOrigin.LIVE,
        )
        val unlocked = SafetyGate(physicalActionsUnlocked = true, unlockNote = ControlUnlock.OWNER_STATEMENT, unlockedAtMillis = 1)
        assumeTrue(
            "OperationPolicy ainda não libera aquecimento manual (core)",
            OperationPolicy.evaluate(ControlCommand.SetTemp(Heater.NOZZLE, 200).action, ready, 1_000, unlocked).allowed,
        )
        http("POST", "http://$fake/fake/state?state=standby")

        scenario = ActivityScenario.launch(Intent(ctx, MainActivity::class.java))
        compose.onNodeWithTag("nav_devices").performClick()
        waitForText("Adicionar")
        compose.onAllNodesWithText("Adicionar", substring = true)[0].performClick()
        waitForText("IP ou nome na rede")
        compose.onNodeWithText("Nome").performTextClearance()
        compose.onNodeWithText("Nome").performTextInput("Q2 Fake Controles")
        compose.onNodeWithText("IP ou nome na rede").performTextInput(fake!!)
        compose.onNodeWithText("Testar conexão (somente leitura)").performScrollTo().performClick()
        waitForText("Impressora respondeu")
        compose.onNodeWithText("Salvar impressora").performScrollTo().performClick()

        // Liberar controles: checklist completo + declaração do dono.
        waitForText("Controles bloqueados")
        compose.onNodeWithTag("unlock_controls").performScrollTo().performClick()
        ControlUnlock.CHECKLIST.indices.forEach { compose.onNodeWithTag("unlock_check_$it").performClick() }
        compose.onNodeWithTag("unlock_owner").performClick()
        compose.onNodeWithTag("unlock_confirm").performClick()

        // Bico a 200 °C com confirmação de um toque.
        compose.onNodeWithTag("temp_tile_nozzle").performScrollTo().performClick()
        compose.onNodeWithTag("temp_input_nozzle").performTextInput("200")
        compose.onNodeWithTag("temp_set").performClick()
        compose.onNodeWithTag("confirm_command").performClick()

        compose.waitUntil(15_000) { http("GET", "http://$fake/fake/commands").contains("M104 S200") }
    }
}
