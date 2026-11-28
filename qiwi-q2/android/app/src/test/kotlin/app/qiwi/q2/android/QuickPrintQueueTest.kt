package app.qiwi.q2.android

import app.qiwi.q2.android.library.QuickPrintQueue
import app.qiwi.q2.android.ui.prepare.MODEL_MISSING
import app.qiwi.q2.android.ui.prepare.PrepareUiState
import app.qiwi.q2.android.ui.prepare.SendBlocker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Regressão do run 43: a folha do 2º modelo abria com o id ANTIGO (o 1º, já apagado), porque o pedido antigo
 * ficou pendurado depois que a Activity fechou e o novo entrou na fila atrás dele ("Carregando…" por 6 min).
 */
class QuickPrintQueueTest {
    @Test fun deletedModelOnVisibleSheetGivesWayToTheNewOne() {
        val q = QuickPrintQueue()
        q.request("old"); q.shown("old")          // folha antiga reaparece numa Activity nova
        q.request("stl")                          // novo pedido entra na fila…
        assertEquals("old", q.current)
        q.drop("old")                             // …até o modelo antigo ser descartado (apagado)
        assertEquals("stl", q.current)
        assertEquals(0, q.queued)
        assertEquals(listOf("stl"), q.ids())
    }

    @Test fun twoModelsInARowOpenTheSecond() {
        val q = QuickPrintQueue()
        q.request("3mf"); q.shown("3mf")
        q.hidden("3mf")                     // Activity fechou com a folha aberta (o pedido ficou pendurado)
        q.request("stl")                    // o 2º modelo assume, não fica na fila atrás do antigo
        assertEquals("stl", q.current)
        assertEquals(0, q.queued)
    }

    @Test fun visibleSheetQueuesTheNextOne() {
        val q = QuickPrintQueue()
        q.request("a"); q.shown("a")
        q.request("b"); q.request("b")      // sem duplicar
        assertEquals("a", q.current); assertEquals(1, q.queued)
        q.clear()
        assertEquals("b", q.current)
        q.clear()
        assertNull(q.current)
    }

    @Test fun sameModelAgainKeepsTheSheet() {
        val q = QuickPrintQueue()
        q.request("a"); q.shown("a"); q.request("a")
        assertEquals("a", q.current); assertEquals(0, q.queued)
    }

    @Test fun missingModelIsAVisibleError() {
        assertEquals("Erro: $MODEL_MISSING", SendBlocker.reason(PrepareUiState(modelLoaded = true, modelError = MODEL_MISSING, modelMissing = true), null))
        assertEquals("Carregando o modelo…", SendBlocker.reason(PrepareUiState(), null))
    }
}
