package app.qiwi.q2.android

import android.content.Intent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.qiwi.q2.android.util.Perf
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Velocidade do feed no emulador do CI (que tem internet). Imprime linhas `ITEST PERF …` para o log:
 *  - 1ª Activity com cache de feed limpo em memória/disco: activity_first_frame_ms e itens da rede;
 *  - 2ª Activity no MESMO processo: first_cached_ms por fonte (memória ou disco, sem distingui-los).
 * Não mede processo frio, leitura exclusiva do disco, fotos renderizadas ou avaliações reais.
 * Falha se nenhuma fonte entregar itens em 45 s, se não observar cache, ou se ele exceder 3 s.
 * Orçamento e justificativa: docs/product/performance-budget.md.
 */
@RunWith(AndroidJUnit4::class)
class FeedSpeedTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val sources = listOf("makerworld", "printables", "creality", "thingiverse")

    private val importedModelIds = mutableListOf<String>()

    @After fun tearDown() {
        scenario?.close()
        // Isolamento: modelo importado e folha "Imprimir na Q2" pendente não podem vazar para os testes seguintes.
        val container = (ctx.applicationContext as QiwiApp).container
        runCatching { InstrumentationRegistry.getInstrumentation().runOnMainSync { container.intake.clearQuickPrint() } }
        kotlinx.coroutines.runBlocking { importedModelIds.forEach { id -> runCatching { container.library.deleteModel(id) } } }
    }

    private fun launch() {
        scenario?.close()
        scenario = ActivityScenario.launch(Intent(ctx, MainActivity::class.java).setClass(ctx, MainActivity::class.java))
    }

    private fun waitUntil(timeoutMs: Long, cond: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (cond()) return true
            Thread.sleep(100)
        }
        return cond()
    }

    private fun perf(msg: String) { android.util.Log.i("ITEST", "PERF $msg"); println("ITEST PERF $msg") }

    /** Estado da fonte no app (OK / Precisa de login / Verificação pendente / Erro…): anti-robô no MakerWorld/Printables é esperado. */
    private fun stateOf(id: String): String = runCatching {
        val c = (ctx.applicationContext as QiwiApp).container
        val src = app.qiwi.q2.android.catalog.CatalogSource.fromId(id) ?: return@runCatching "?"
        val st = c.catalogFeeds.status.value[src]
        (st?.state?.name ?: "UNKNOWN") + (st?.message?.let { " (${it.take(60)})" } ?: "")
    }.getOrDefault("?")

    private fun itemsOf(detail: String?): Int = Regex("items=(\\d+)").find(detail.orEmpty())?.groupValues?.get(1)?.toIntOrNull() ?: 0

    @Test
    fun clearedFeedCacheThenSameProcessCacheSpeed() {
        // Deleting files alone leaves the application's live repository memory populated.
        val container = (ctx.applicationContext as QiwiApp).container
        kotlinx.coroutines.runBlocking { container.catalogFeeds.invalidate() }
        Perf.resetForTest()
        val t0 = Perf.sinceProcessStart()
        launch()
        waitUntil(15_000) { Perf.snapshot().containsKey("first_frame") }
        val firstFrame = (Perf.snapshot()["first_frame"] ?: Long.MAX_VALUE) - t0
        perf("activity_first_frame_ms=$firstFrame (processo existente; cache de feed limpo)")
        assertTrue("a Activity não apresentou o primeiro frame em 15 s", firstFrame in 0L..15_000L)

        // Espera até 45 s: pelo menos uma fonte com itens da rede; "Todos" com ≥ 20 itens.
        waitUntil(45_000) { Perf.snapshot().keys.any { it.startsWith("feed_first_items_net:") } && Perf.snapshot().containsKey("feed_all_items_ge20") }
        val snap = Perf.snapshot(); val det = Perf.details()
        var anyNet = false
        for (s in sources) {
            val net = snap["feed_first_items_net:$s"]; val http = snap["feed_first_items_http:$s"]
            if (net != null) anyNet = true
            perf(
                "src=$s first_items_ms=${net?.let { it - t0 } ?: -1} items=${itemsOf(det["feed_first_items_net:$s"])} " +
                    "via=${if (det["feed_first_items_net:$s"]?.contains("via=http") == true) "http" else if (net != null) "webview" else "none"} " +
                    "http_ms=${http?.let { it - t0 } ?: -1} state=${stateOf(s)}",
            )
        }
        val all20 = snap["feed_all_items_ge20"]
        perf("all_ge20_ms=${all20?.let { it - t0 } ?: -1} (Todos com ≥20 itens; -1 = não chegou em 45 s)")
        assertTrue("nenhuma fonte entregou itens em 45 s (sem internet no emulador?)", anyNet)

        // Same-process Activity reopening proves cache reuse, not an exclusive disk read.
        scenario?.close()
        Thread.sleep(1_500)
        Perf.resetForTest()
        val t1 = Perf.sinceProcessStart()
        launch()
        waitUntil(8_000) { Perf.snapshot().keys.any { it.startsWith("feed_first_items_cache:") } }
        val snap2 = Perf.snapshot()
        var anyCache = false
        for (s in sources) {
            val c = snap2["feed_first_items_cache:$s"] ?: continue
            anyCache = true
            perf("src=$s first_cached_ms=${c - t1} items=${itemsOf(Perf.details()["feed_first_items_cache:$s"])}")
            assertTrue("cache de $s levou ${c - t1} ms (> 3000)", c - t1 <= 3_000)
        }
        perf("cached_any=$anyCache")
        assertTrue("a segunda Activity não reutilizou nenhum feed em cache", anyCache)
    }


    private fun tapAndWait(tag: String, expectText: String, label: String, maxMs: Long) {
        val t = android.os.SystemClock.elapsedRealtime()
        compose.onNodeWithTag(tag).performClick()
        val ok = runCatching { compose.waitUntil(maxMs) { compose.onAllNodesWithText(expectText, substring = true).fetchSemanticsNodes().isNotEmpty() } }.isSuccess
        val ms = android.os.SystemClock.elapsedRealtime() - t
        perf("$label ms=$ms ok=$ok")
        assertTrue("$label levou ${ms}ms (> ${maxMs}ms)", ok)
    }

    /** Troca de abas e abertura da folha "Imprimir na Q2" (toque → folha visível), com limites generosos. */
    @Test
    fun tabSwitchAndPrintSheetSpeed() {
        val container = (ctx.applicationContext as QiwiApp).container
        val stl = java.io.File(ctx.cacheDir, "perf-cubo.stl").apply { writeBytes(cube()) }
        val out = kotlinx.coroutines.runBlocking { container.importer.importFile(stl, "perf-cubo.stl", null) }
        val modelId = when (out) {
            is app.qiwi.q2.android.library.ImportOutcome.Imported -> out.modelId
            is app.qiwi.q2.android.library.ImportOutcome.Duplicate -> out.existingModelId
            is app.qiwi.q2.android.library.ImportOutcome.Failed -> throw AssertionError("importação falhou: ${out.reason}")
        }
        importedModelIds += modelId
        launch()
        compose.waitUntil(20_000) { compose.onAllNodesWithTag("nav_devices").fetchSemanticsNodes().isNotEmpty() }
        tapAndWait("nav_devices", "Impressora", "tab_explorar_para_impressora", 4_000)
        tapAndWait("nav_me", "Histórico", "tab_impressora_para_eu", 4_000)
        tapAndWait("nav_models", "Seus modelos", "tab_eu_para_explorar", 4_000)
        // Detalhe do modelo → toque em "Imprimir na Q2" → folha visível ("Opções avançadas" só existe na folha).
        // Se o detalhe não abrir (o cartão pode ainda não estar na tela), mede o pedido direto da folha e registra.
        val card = compose.onAllNodes(androidx.compose.ui.test.hasText("perf-cubo", substring = true, ignoreCase = true))
        var viaTap = false
        if (card.fetchSemanticsNodes().isNotEmpty()) {
            card[0].performClick()
            viaTap = runCatching { compose.waitUntil(20_000) { compose.onAllNodesWithText("Imprimir na Q2").fetchSemanticsNodes().isNotEmpty() } }.isSuccess
        }
        perf("detail_open_via_tap=$viaTap")
        val t = android.os.SystemClock.elapsedRealtime()
        if (viaTap) compose.onAllNodesWithText("Imprimir na Q2")[0].performClick()
        else InstrumentationRegistry.getInstrumentation().runOnMainSync { container.intake.requestQuickPrint(modelId) }
        val ok = runCatching { compose.waitUntil(15_000) { compose.onAllNodesWithText("Opções avançadas").fetchSemanticsNodes().isNotEmpty() } }.isSuccess
        val ms = android.os.SystemClock.elapsedRealtime() - t
        perf("print_sheet_open_ms=$ms ok=$ok via_tap=$viaTap")
        assertTrue("a folha levou ${ms}ms (> 15000ms)", ok)
    }

    private fun cube(): ByteArray {
        val s = 20f
        val v = arrayOf(floatArrayOf(0f, 0f, 0f), floatArrayOf(s, 0f, 0f), floatArrayOf(s, s, 0f), floatArrayOf(0f, s, 0f), floatArrayOf(0f, 0f, s), floatArrayOf(s, 0f, s), floatArrayOf(s, s, s), floatArrayOf(0f, s, s))
        val t = arrayOf(intArrayOf(0, 2, 1), intArrayOf(0, 3, 2), intArrayOf(4, 5, 6), intArrayOf(4, 6, 7), intArrayOf(0, 1, 5), intArrayOf(0, 5, 4), intArrayOf(1, 2, 6), intArrayOf(1, 6, 5), intArrayOf(2, 3, 7), intArrayOf(2, 7, 6), intArrayOf(3, 0, 4), intArrayOf(3, 4, 7))
        val b = java.nio.ByteBuffer.allocate(84 + t.size * 50).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.position(80); b.putInt(t.size)
        for (tri in t) { repeat(3) { b.putFloat(0f) }; for (i in tri) v[i].forEach { b.putFloat(it) }; b.putShort(0) }
        return b.array()
    }
}
