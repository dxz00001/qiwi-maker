package app.qiwi.q2.android

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import kotlinx.coroutines.runBlocking
import java.nio.ByteBuffer
import java.nio.ByteOrder
import app.qiwi.q2.android.data.settings.ThemeMode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * Evidência visual (Plano §27 "UX visual"): abre o app de verdade no emulador, navega pelas
 * 3 abas e salva PNGs em Android/data/<pkg>/files/screenshots (coletados pelo CI).
 */
@RunWith(AndroidJUnit4::class)
class ScreenshotTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private fun shot(name: String) {
        compose.waitForIdle()
        Thread.sleep(600)
        compose.waitForIdle()
        // captureToImage pode falhar ("Failed to capture a node to bitmap"); a tela inteira pelo UiAutomation é o plano B.
        val bmp = runCatching { compose.onRoot().captureToImage().asAndroidBitmap() }.getOrNull()
            ?: InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            ?: throw AssertionError("não foi possível capturar a tela $name")
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(ctx.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun captureMainTabs() {
        compose.onNodeWithTag("nav_models").performClick()
        shot("01_modelos")
        compose.onNodeWithTag("nav_devices").performClick()
        shot("02_dispositivos")
        compose.onNodeWithTag("nav_me").performClick()
        shot("03_eu")
        compose.onNodeWithTag("nav_models").performClick()
        shot("04_modelos_volta")
    }

    // ------------------------------------------------------------------ capturas 09+ (revisão de design)

    /** Captura a TELA INTEIRA (inclui folhas e diálogos, que ficam em outra janela). */
    private fun screen(name: String) {
        // waitForIdle pode estourar se algo animar sem parar: o print sai mesmo assim (e o log diz).
        runCatching { compose.waitForIdle() }.onFailure { android.util.Log.w("ITEST", "$name: compose não ficou ocioso: ${it.javaClass.simpleName}") }
        Thread.sleep(900)
        runCatching { compose.waitForIdle() }
        val inst = InstrumentationRegistry.getInstrumentation()
        val bmp = inst.uiAutomation.takeScreenshot() ?: compose.onRoot().captureToImage().asAndroidBitmap()
        val ctx = inst.targetContext
        val dir = File(ctx.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        android.util.Log.i("ITEST", "screenshot $name")
    }

    /** Cada passo é independente: se um falhar, tira um print "FALHA_" e segue com os outros. */
    private fun step(name: String, block: () -> Unit) {
        try {
            block()
            android.util.Log.i("ITEST", "passo $name OK")
        } catch (e: Throwable) {
            android.util.Log.e("ITEST", "passo $name FALHOU: ${e.javaClass.simpleName}: ${e.message?.take(300)}")
            runCatching { screen("FALHA_$name") }.onFailure { android.util.Log.e("ITEST", "sem print de falha: ${it.message}") }
        }
    }

    private fun waitText(text: String, substring: Boolean = false, timeoutMs: Long = 15_000) =
        compose.waitUntil(timeoutMs) {
            compose.onAllNodesWithText(text, substring = substring, ignoreCase = true).fetchSemanticsNodes().isNotEmpty()
        }

    /** STL binário de um cubo de [s] mm. */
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

    /**
     * Importa um cubo de 20 mm e percorre a biblioteca, o detalhe, o preparo e as configurações.
     * Nenhuma impressora é contatada.
     */
    @Test
    fun captureModelPrepareAndSettings() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val app = ctx.applicationContext as QiwiApp
        val stl = File(ctx.cacheDir, "cubo-20mm.stl").apply { writeBytes(cubeStl(20f)) }
        runBlocking { app.container.importer.importFile(stl, "cubo-20mm.stl", null) }

        step("09_explorar") {
            compose.onNodeWithTag("nav_models").performClick()
            compose.onNodeWithTag("fab_import").performClick()
            compose.onAllNodesWithText("Minha biblioteca")[0].performClick()
            waitText("cubo-20mm")
            screen("09_minha_biblioteca")
        }
        step("09b_todos") {
            // Aba "Todos" (grade mista de todas as fontes) e, se alguma fonte falhou, o chip compacto dela.
            compose.onNodeWithTag("source_tab_1").performClick()
            Thread.sleep(2_500)
            screen("09b_explorar_todos")
            val notices = compose.onAllNodesWithTag("source_notices").fetchSemanticsNodes()
            if (notices.isNotEmpty()) {
                screen("09c_fonte_com_problema")
                compose.onAllNodes(hasText("›", substring = true))[0].performClick()
                Thread.sleep(500)
                screen("09d_acoes_da_fonte")
                compose.onAllNodesWithText("Fechar")[0].performClick()
            }
            compose.onNodeWithTag("fab_import").performClick()
            compose.onAllNodesWithText("Minha biblioteca")[0].performClick()
        }
        step("10_detalhe") {
            compose.onAllNodes(hasText("cubo", substring = true, ignoreCase = true))[0].performClick()
            waitText("Imprimir na Q2")
            screen("10_detalhe_modelo")
        }
        step("11_preparo") {
            compose.onAllNodesWithText("Imprimir na Q2")[0].performClick()
            waitText("Opções avançadas")
            compose.onNodeWithTag("print_workspace").assertIsDisplayed()
            screen("11_preparar_para_imprimir")
        }
        step("12_folha_mais_opcoes") {
            // O acordeão está no corpo rolável da tela de preparo.
            compose.onAllNodesWithText("Opções avançadas")[0].performScrollTo().performClick()
            screen("12_folha_mais_opcoes")
            // Fecha a folha (voltar do sistema) para seguir pelas abas.
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            runCatching { compose.waitForIdle() }
        }
        step("14_configuracoes") {
            // Volta às abas pelo botão "Voltar" das telas (detalhe → Explorar), sem o voltar global.
            repeat(4) {
                if (compose.onAllNodesWithTag("nav_me").fetchSemanticsNodes().isNotEmpty()) return@repeat
                compose.onAllNodesWithContentDescription("Voltar").fetchSemanticsNodes().takeIf { it.isNotEmpty() }?.let {
                    compose.onAllNodesWithContentDescription("Voltar")[0].performClick()
                }
                runCatching { compose.waitForIdle() }
            }
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("nav_me").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("nav_me").performClick()
            screen("14_eu")
            compose.onAllNodesWithText("Configurações")[0].performScrollTo().performClick()
            waitText("Aparência")
            screen("15_configuracoes")
        }
        step("16_impressora") {
            // Configurações é uma tela interna (sem a barra de abas): volta pelo botão "Voltar" até a barra aparecer.
            repeat(4) {
                if (compose.onAllNodesWithTag("nav_devices").fetchSemanticsNodes().isNotEmpty()) return@repeat
                if (compose.onAllNodesWithContentDescription("Voltar").fetchSemanticsNodes().isNotEmpty()) {
                    compose.onAllNodesWithContentDescription("Voltar")[0].performClick()
                }
                runCatching { compose.waitForIdle() }
            }
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("nav_devices").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("nav_devices").performClick()
            screen("16_impressora_vazia")
        }
    }

    /** Volta até a barra de abas aparecer (telas internas têm "Voltar"). */
    private fun backToTabs() {
        repeat(5) {
            if (compose.onAllNodesWithTag("nav_me").fetchSemanticsNodes().isNotEmpty()) return
            if (compose.onAllNodesWithContentDescription("Voltar").fetchSemanticsNodes().isNotEmpty()) {
                compose.onAllNodesWithContentDescription("Voltar")[0].performClick()
            } else InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            runCatching { compose.waitForIdle() }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("nav_me").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun openFromMe(label: String, shot: String, expect: String? = null) {
        backToTabs()
        compose.onNodeWithTag("nav_me").performClick()
        compose.onAllNodesWithText(label)[0].performScrollTo().performClick()
        if (expect != null) waitText(expect) else Thread.sleep(800)
        screen(shot)
    }

    /** Passada de revisão: telas do "Eu", configurações e subtelas, diagnóstico das fontes, onboarding e Explorar. */
    @Test
    fun captureReviewScreens() {
        step("20_onboarding_explorar") {
            compose.onNodeWithTag("nav_models").performClick()
            Thread.sleep(1_000)
            screen("20_explorar_para_voce_inicio")
        }
        step("21_todos") { compose.onNodeWithTag("source_tab_1").performClick(); Thread.sleep(1_500); screen("21_explorar_todos") }
        step("22_fonte") { compose.onNodeWithTag("source_tab_2").performClick(); Thread.sleep(1_500); screen("22_explorar_fonte") }
        step("23_historico") { openFromMe("Histórico de impressão", "23_historico") }
        step("25_filamentos") { openFromMe("Filamentos", "25_filamentos") }
        step("26_colecoes") { openFromMe("Coleções", "26_colecoes") }
        step("27_favoritos") { openFromMe("Favoritos", "27_favoritos") }
        step("29_ajuda") { openFromMe("Ajuda e sobre", "29_ajuda_sobre") }
        step("30_config") {
            openFromMe("Configurações", "30_configuracoes_topo", "Aparência")
            compose.onAllNodesWithText("Avançado")[0].performScrollTo().performClick()
            Thread.sleep(500)
            screen("31_configuracoes_avancado")
        }
        step("32_onde_preparar") {
            openFromMe("Configurações", "32_configuracoes", "Aparência")
            compose.onAllNodesWithText("Onde preparar")[0].performScrollTo().performClick()
            Thread.sleep(800)
            screen("32_onde_preparar")
        }
        step("33_diagnostico_fontes") {
            backToTabs()
            compose.onNodeWithTag("nav_models").performClick()
            compose.onNodeWithTag("fab_import").performClick()
            compose.onAllNodesWithText("Diagnóstico das fontes")[0].performClick()
            Thread.sleep(800)
            screen("33_diagnostico_das_fontes")
        }
        step("34_login_site") {
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            backToTabs()
            compose.onNodeWithTag("nav_me").performClick()
            compose.onAllNodesWithText("Configurações")[0].performScrollTo().performClick()
            waitText("Aparência")
            screen("34_config_sites_cookies_login")
        }
    }

    private fun sh(cmd: String) {
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(cmd).close()
        Thread.sleep(1_200)
    }

    /**
     * Revisão de acessibilidade/tema: 360 dp de largura + fonte 1,3× e o modo claro. Restaura tudo no fim
     * (tamanho, densidade, fonte e tema), mesmo se algo falhar.
     */
    @Test
    fun captureSmallScreenBigFontAndLightTheme() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val app = ctx.applicationContext as QiwiApp
        try {
            sh("settings put system font_scale 1.3")
            sh("wm size 1080x2160"); sh("wm density 480") // 360 dp de largura
            Thread.sleep(2_000)
            step("40_360dp_fonte13_explorar") { compose.onNodeWithTag("nav_models").performClick(); Thread.sleep(1_000); screen("40_360dp_fonte13_explorar") }
            step("41_360dp_fonte13_impressora") { compose.onNodeWithTag("nav_devices").performClick(); Thread.sleep(800); screen("41_360dp_fonte13_impressora") }
            step("42_360dp_fonte13_eu") { compose.onNodeWithTag("nav_me").performClick(); Thread.sleep(800); screen("42_360dp_fonte13_eu") }
            runBlocking { app.container.settings.setTheme(ThemeMode.LIGHT) }
            Thread.sleep(1_500)
            step("43_claro_eu") { screen("43_modo_claro_eu") }
            step("44_claro_explorar") { compose.onNodeWithTag("nav_models").performClick(); Thread.sleep(1_000); screen("44_modo_claro_explorar") }
            step("45_claro_impressora") { compose.onNodeWithTag("nav_devices").performClick(); Thread.sleep(800); screen("45_modo_claro_impressora") }
        } finally {
            runBlocking { app.container.settings.setTheme(ThemeMode.DARK) }
            sh("settings put system font_scale 1.0")
            sh("wm size reset"); sh("wm density reset")
        }
    }
}
