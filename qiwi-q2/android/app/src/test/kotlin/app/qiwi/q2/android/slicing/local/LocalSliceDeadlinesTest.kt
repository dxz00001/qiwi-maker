package app.qiwi.q2.android.slicing.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalSliceDeadlinesTest {
    private val d = SliceDeadlines(readyMs = 30_000, silenceMs = 120_000, totalMs = 1_200_000)

    @Test fun `ready deadline counts from start, not from boot or log events`() {
        assertEquals(30_000, LocalSliceRules.waitBudgetMs(false, 0, 0, d))
        assertEquals(5_000, LocalSliceRules.waitBudgetMs(false, 25_000, 0, d))
        assertTrue(LocalSliceRules.waitBudgetMs(false, 31_000, 0, d) <= 0)
    }

    @Test fun `after ready the watchdog is silence based and capped by total`() {
        assertEquals(120_000, LocalSliceRules.waitBudgetMs(true, 60_000, 0, d))
        assertEquals(20_000, LocalSliceRules.waitBudgetMs(true, 60_000, 100_000, d))
        assertEquals(10_000, LocalSliceRules.waitBudgetMs(true, 1_190_000, 0, d))
        assertTrue(LocalSliceRules.waitBudgetMs(true, 1_200_000, 0, d) <= 0)
    }

    @Test fun `stall messages say what happened and carry the last events`() {
        val noReady = LocalSliceRules.stallMessage(false, 30_000, d, listOf("handshake #1 enviado", "console error: x"))
        assertTrue(noReady, noReady.contains("não iniciou em 30 s") && noReady.contains("console error: x"))
        assertTrue(LocalSliceRules.stallMessage(true, 200_000, d, emptyList()).contains("120 s sem dar sinal"))
        assertTrue(LocalSliceRules.stallMessage(true, 1_200_000, d, emptyList()).contains("20 min"))
        assertTrue(LocalSliceRules.stallMessage(false, 30_000, d, emptyList()).contains("Nenhum evento"))
    }

    @Test fun `trail keeps the last lines and describes events without gcode`() {
        val t = BridgeTrail(capacity = 3)
        (1..5).forEach { t.add("l$it") }
        assertEquals(listOf("l3", "l4", "l5"), t.last(10))
        assertEquals("chunk #2 9 chars", BridgeTrail.describe(BridgeEvent.Chunk("j", 2, "G1 X1 Y2\n")))
        assertTrue(BridgeTrail.isError(BridgeEvent.Log("error", "x")))
        assertTrue(!BridgeTrail.isError(BridgeEvent.Heartbeat("j", "s")))
    }

    @Test fun `too thin parts are refused before slicing`() {
        val thin = MeshBounds(0.0, 0.0, 0.0, 50.0, 50.0, 0.2)
        assertTrue(LocalSliceRules.tooThinMessage(thin, LocalQuality.BALANCED)!!.contains("0,20 mm"))
        assertEquals(null, LocalSliceRules.tooThinMessage(MeshBounds(0.0, 0.0, 0.0, 5.0, 5.0, 0.8), LocalQuality.BALANCED))
    }
}
