package app.qiwi.q2.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.qiwi.q2.android.ui.components.FreshnessText
import app.qiwi.q2.android.ui.components.IconButtonRound
import app.qiwi.q2.android.ui.components.KiwiBackdrop
import app.qiwi.q2.android.ui.components.ProgressRing
import app.qiwi.q2.android.ui.components.QiwiIcons
import app.qiwi.q2.android.ui.components.SegmentedPills
import app.qiwi.q2.android.ui.components.ShimmerClock
import app.qiwi.q2.android.ui.components.SkeletonBox
import app.qiwi.q2.android.ui.devices.CameraOverlayChips
import app.qiwi.q2.android.ui.devices.CameraPlaceholder
import app.qiwi.q2.android.ui.devices.DevicePage
import app.qiwi.q2.android.ui.devices.IdleCard
import app.qiwi.q2.android.ui.devices.LockStrip
import app.qiwi.q2.android.ui.devices.TempCard
import app.qiwi.q2.android.ui.devices.UnlockSheet
import app.qiwi.q2.android.ui.models.ModelsScreen
import app.qiwi.q2.android.ui.navigation.LocalAppContainer
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.domain.SafetyGate
import app.qiwi.q2.model.DataOrigin
import app.qiwi.q2.model.PrinterSnapshot
import app.qiwi.q2.model.PrinterState
import app.qiwi.q2.model.Temperature
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * "A tela fica ociosa" (permanente): cada peça da tela da impressora e do Explorar precisa deixar o Compose
 * OCIOSO (`waitForIdle` com o relógio de teste em autoAdvance). Uma animação/loop de quadros infinito faz o
 * `waitForIdle` estourar com ComposeNotIdleException — e o nome do teste aponta o culpado.
 */
@RunWith(AndroidJUnit4::class)
class IdleScreensTest {
    @get:Rule val compose = createComposeRule()

    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as QiwiApp

    private val standby = PrinterSnapshot(
        PrinterState.READY, "ready", null, Temperature(26.0, 0.0), Temperature(25.0, 60.0), Temperature(24.0, 0.0),
        null, null, null, null, null, null, System.currentTimeMillis(), DataOrigin.LIVE,
    )

    private fun idle(content: @Composable () -> Unit) {
        compose.setContent { CompositionLocalProvider(LocalAppContainer provides app.container) { QiwiTheme { content() } } }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(10_000)
        compose.waitForIdle()
    }

    @Test fun backdropAndShimmerClock() = idle { KiwiBackdrop(); ShimmerClock() }
    @Test fun cameraPlaceholderAndChips() {
        idle {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 10f)) { CameraPlaceholder("Câmera indisponível") }
            CameraOverlayChips(PrinterState.READY, standby)
        }
        val product = compose.onNodeWithTag("qidi_q2_photo").assertIsDisplayed()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val screenshot = product.captureToImage().asAndroidBitmap()
        try {
            java.io.File(instrumentation.targetContext.cacheDir, "camera-qidi-q2-regression.png").outputStream().use {
                screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
        } finally { screenshot.recycle() }
    }
    @Test fun lockStrip() = idle { LockStrip("Controles bloqueados por segurança", SafetyGate.LOCKED_MESSAGE, onUnlock = {}) }
    @Test fun idleCard() = idle { IdleCard(PrinterState.READY) {} }
    @Test fun tempCards() = idle {
        Row { TempCard("Bico", QiwiIcons.Nozzle, standby.extruder, false, Modifier.size(120.dp)) {}; TempCard("Mesa", QiwiIcons.Bed, standby.bed, true, Modifier.size(120.dp)) {} }
    }
    @Test fun roundActions() = idle {
        Row {
            IconButtonRound("Luz", Icons.Rounded.Lightbulb, {}, enabled = false, locked = true)
            IconButtonRound("Ventoinha", Icons.Rounded.Air, {}, enabled = true, active = true)
            IconButtonRound("Pausar", QiwiIcons.Pause, {}, enabled = false, locked = true)
        }
    }
    @Test fun segmentedPills() = idle { SegmentedPills(listOf("Status", "Filamento", "Mover", "Outros"), 0, {}) }
    @Test fun freshnessText() = idle { FreshnessText(System.currentTimeMillis()) }
    @Test fun determinateRing() = idle { ProgressRing(0.37f) }
    @Test fun unlockSheetOpen() = idle { UnlockSheet(onConfirm = {}, onDismiss = {}) }

    /** O brilho dos skeletons para sozinho (limite de tempo) e quando eles saem da tela. */
    @Test fun shimmerStops() {
        val show = mutableStateOf(true)
        compose.setContent { QiwiTheme { Column { ShimmerClock(); if (show.value) SkeletonBox(Modifier.size(40.dp)) } } }
        compose.waitForIdle() // com o limite de tempo, fica ocioso mesmo com o skeleton na tela
        show.value = false
        compose.waitForIdle()
    }

    /** Página inteira da impressora com o SIMULADOR (sem rede, sem câmera), controles travados. */
    @Test fun devicePageWithSimulatorIsIdle() {
        val c = app.container
        val id = runBlocking { c.printers.addSimulator() }
        try {
            idle { DevicePage(printerId = id, onBack = null, onDeleted = {}) }
        } finally {
            runBlocking { c.printers.delete(id) }
        }
    }

    /** Explorar (feed carregando ou vindo do cache): o skeleton não pode prender a tela em animação. */
    @Test fun exploreIsIdle() = idle { ModelsScreen(onOpenModel = {}) }
}
