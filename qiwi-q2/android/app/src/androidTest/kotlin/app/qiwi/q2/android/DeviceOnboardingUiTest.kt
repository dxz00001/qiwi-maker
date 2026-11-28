package app.qiwi.q2.android

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test

class DeviceOnboardingUiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun connectionFormShowsTheQ2AndRevealsAuthenticationOnlyWhenRequested() {
        // Follow the app's activity so locale, ViewModel ownership and navigation match real use.
        compose.onNodeWithTag("nav_devices").performClick()
        val addPrinter = hasClickAction() and (
            hasText("Adicionar impressora") or hasContentDescription("Adicionar impressora")
        )
        compose.waitUntil(10_000) {
            compose.onAllNodes(addPrinter).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(addPrinter).performScrollTo().performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasText("IP ou nome na rede") and hasSetTextAction()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        compose.onNodeWithTag("qidi_q2_product").assertIsDisplayed()
        compose.onNode(hasText("Chave de API (opcional)") and hasSetTextAction()).assertDoesNotExist()
        compose.onNodeWithText("O QR da QIDI Maker não é suportado. Informe o IP da impressora (tela da Q2 → Rede).").assertDoesNotExist()
        compose.onNodeWithText("Chave de API (opcional)").performScrollTo().performClick()
        compose.onNode(hasText("Chave de API (opcional)") and hasSetTextAction()).assertExists()
        compose.onNodeWithText("Ajuda").performScrollTo().performClick()
        compose.onNodeWithText("O QR da QIDI Maker não é suportado. Informe o IP da impressora (tela da Q2 → Rede).").assertExists()
    }
}
