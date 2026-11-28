package app.qiwi.q2.domain

import app.qiwi.q2.model.DataOrigin
import app.qiwi.q2.model.PrinterSnapshot
import app.qiwi.q2.model.PrinterState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OperationPolicyTest {
    private val now = 1_000_000L
    private val unlocked = SafetyGate(physicalActionsUnlocked = true, unlockNote = "revisado", unlockedAtMillis = 0)
    private val validated = SlicingValidation(setOf("orca-cli"))

    private fun snap(state: PrinterState, origin: DataOrigin = DataOrigin.LIVE, age: Long = 0) = PrinterSnapshot(
        state, "ready", null, null, null, null, null, null, null, null, null, null, now - age, origin,
    )

    private fun eval(a: PrinterAction, s: PrinterSnapshot?, gate: SafetyGate = unlocked, sl: SlicingValidation = validated) =
        OperationPolicy.evaluate(a, s, now, gate, sl)

    @Test fun `default gate is locked and blocks every physical action (P0-01)`() {
        assertFalse(SafetyGate.DEFAULT.physicalActionsUnlocked)
        for (a in PrinterAction.entries.filter { it.isPhysical }) {
            val d = eval(a, snap(PrinterState.PRINTING), gate = SafetyGate.DEFAULT)
            assertEquals(Decision.Denied(SafetyGate.LOCKED_MESSAGE), d, "acao $a")
        }
    }

    @Test fun `upload is not physical and is allowed on ready printer even with locked gate`() {
        assertTrue(eval(PrinterAction.UPLOAD, snap(PrinterState.READY), gate = SafetyGate.DEFAULT).allowed)
    }

    @Test fun `upload is refused while printing with plan microcopy`() {
        val d = eval(PrinterAction.UPLOAD, snap(PrinterState.PRINTING)) as Decision.Denied
        assertTrue(d.reason.contains("está imprimindo"))
    }

    @Test fun `upload after a job that ended in error is allowed when klipper is ready`() {
        // print_stats.state=error + webhooks.state=ready: o erro foi do ÚLTIMO trabalho (Klipper guarda até o próximo).
        val lastJobError = snap(PrinterState.ERROR).copy(stateMessage = "Move out of range: 300.000 10.000 0.200 [0.000]")
        assertTrue(eval(PrinterAction.UPLOAD, lastJobError, gate = SafetyGate.DEFAULT).allowed)
        // Klipper em shutdown: nada de envio, com o motivo real.
        val shutdown = snap(PrinterState.ERROR).copy(klippyState = "shutdown", stateMessage = "MCU 'mcu' shutdown: Timer too close")
        val d = eval(PrinterAction.UPLOAD, shutdown) as Decision.Denied
        assertTrue(d.reason.contains("shutdown") && d.reason.contains("Timer too close"), d.reason)
    }

    @Test fun `start without validated engine or owner trust is denied, default stays blocked (ADR-023)`() {
        assertEquals(SlicingValidation(emptySet(), false), SlicingValidation())
        for (sl in listOf(SlicingValidation(), SlicingValidation(emptySet(), experimentalTrusted = false))) {
            val d = eval(PrinterAction.START, snap(PrinterState.READY), sl = sl) as Decision.Denied
            assertEquals(OperationPolicy.START_NEEDS_TRUST, d.reason)
            assertFalse(d.reason.contains("P0-03"), "sem jargão de plano na tela")
            assertTrue(d.reason.contains("Confio neste arquivo experimental"))
        }
    }

    @Test fun `start is allowed with a validated engine OR the owner's trust in this experimental file`() {
        val trustedOnly = SlicingValidation(emptySet(), experimentalTrusted = true)
        val validatedOnly = SlicingValidation(setOf("orca-cli"))
        val both = SlicingValidation(setOf("orca-cli"), experimentalTrusted = true)
        for (sl in listOf(trustedOnly, validatedOnly, both)) assertTrue(eval(PrinterAction.START, snap(PrinterState.READY), sl = sl).allowed, "$sl")
    }

    @Test fun `owner trust never bypasses the other start locks`() {
        val t = SlicingValidation(emptySet(), experimentalTrusted = true)
        // trava física do dono (P0-01)
        assertEquals(Decision.Denied(SafetyGate.LOCKED_MESSAGE), eval(PrinterAction.START, snap(PrinterState.READY), gate = SafetyGate.DEFAULT, sl = t))
        // dados de demonstração, cache, status velho, sem leitura
        assertFalse(eval(PrinterAction.START, snap(PrinterState.READY, DataOrigin.MOCK), sl = t).allowed)
        assertFalse(eval(PrinterAction.START, snap(PrinterState.READY, DataOrigin.CACHED), sl = t).allowed)
        assertFalse(eval(PrinterAction.START, snap(PrinterState.READY, age = OperationPolicy.MAX_STATUS_AGE_FOR_CONTROL_MS + 1), sl = t).allowed)
        assertTrue(eval(PrinterAction.START, snap(PrinterState.READY, age = OperationPolicy.MAX_STATUS_AGE_FOR_CONTROL_MS), sl = t).allowed)
        assertFalse(eval(PrinterAction.START, null, sl = t).allowed)
        // estados em que não se inicia
        for (s in listOf(PrinterState.OFFLINE, PrinterState.CONNECTING, PrinterState.PRINTING, PrinterState.PAUSED, PrinterState.UNKNOWN, PrinterState.HEATING)) {
            assertFalse(eval(PrinterAction.START, snap(s), sl = t).allowed, "start em $s")
        }
    }

    @Test fun `start after a failed job (print_stats error with klipper ready) is allowed with a note, shutdown is not`() {
        val t = SlicingValidation(emptySet(), experimentalTrusted = true)
        val failed = snap(PrinterState.ERROR).copy(stateMessage = "Move out of range: 300.000 10.000 0.200 [0.000]")
        assertTrue(eval(PrinterAction.START, failed, sl = t).allowed)
        val note = OperationPolicy.startNote(failed)!!
        assertTrue(note.contains("Move out of range") && note.contains("apagado ao iniciar"), note)
        assertNull(OperationPolicy.startNote(snap(PrinterState.READY)))
        for (k in listOf("shutdown", "startup", "error")) {
            val bad = snap(PrinterState.ERROR).copy(klippyState = k, stateMessage = "MCU shutdown: Timer too close")
            val d = eval(PrinterAction.START, bad, sl = t) as Decision.Denied
            assertTrue(d.reason.contains("MCU shutdown"), d.reason)
            assertNull(OperationPolicy.startNote(bad))
        }
    }

    @Test fun `start state matrix with trust`() {
        val t = SlicingValidation(emptySet(), experimentalTrusted = true)
        val allowed = setOf(PrinterState.READY, PrinterState.COMPLETED, PrinterState.CANCELLED)
        for (s in PrinterState.entries) {
            val d = eval(PrinterAction.START, snap(s), sl = t)
            val expected = s in allowed || s == PrinterState.ERROR // ERROR com klippy "ready" (snap usa "ready")
            assertEquals(expected, d.allowed, "start em $s")
        }
    }

    @Test fun `start matrix follows plan 18_2`() {
        assertTrue(eval(PrinterAction.START, snap(PrinterState.READY)).allowed)
        for (s in listOf(PrinterState.OFFLINE, PrinterState.CONNECTING, PrinterState.PRINTING, PrinterState.PAUSED, PrinterState.UNKNOWN, PrinterState.HEATING)) {
            assertFalse(eval(PrinterAction.START, snap(s)).allowed, "start em $s")
        }
        // ERROR só com o Klipper parado fica bloqueado (com "ready" é o erro do trabalho anterior, ADR-023).
        assertFalse(eval(PrinterAction.START, snap(PrinterState.ERROR).copy(klippyState = "shutdown")).allowed)
    }

    @Test fun `pause resume cancel only in matching states`() {
        assertTrue(eval(PrinterAction.PAUSE, snap(PrinterState.PRINTING)).allowed)
        assertFalse(eval(PrinterAction.PAUSE, snap(PrinterState.READY)).allowed)
        assertTrue(eval(PrinterAction.RESUME, snap(PrinterState.PAUSED)).allowed)
        assertFalse(eval(PrinterAction.RESUME, snap(PrinterState.PRINTING)).allowed)
        assertTrue(eval(PrinterAction.CANCEL, snap(PrinterState.PAUSED)).allowed)
        assertFalse(eval(PrinterAction.CANCEL, snap(PrinterState.ERROR)).allowed)
    }

    @Test fun `mock cached and stale data never authorize commands`() {
        assertFalse(eval(PrinterAction.UPLOAD, snap(PrinterState.READY, DataOrigin.MOCK)).allowed)
        assertFalse(eval(PrinterAction.UPLOAD, snap(PrinterState.READY, DataOrigin.CACHED)).allowed)
        val stale = eval(PrinterAction.UPLOAD, snap(PrinterState.READY, age = 4 * 60_000)) as Decision.Denied
        assertEquals("Último status há 4 min. Atualize a conexão antes de controlar a máquina.", stale.reason)
        assertFalse(eval(PrinterAction.UPLOAD, null).allowed)
    }

    @Test fun `manual heat and move are blocked while gate is locked`() {
        assertEquals(Decision.Denied(SafetyGate.LOCKED_MESSAGE), eval(PrinterAction.HEAT, snap(PrinterState.READY), gate = SafetyGate.DEFAULT))
        assertEquals(Decision.Denied(SafetyGate.LOCKED_MESSAGE), eval(PrinterAction.MOVE, snap(PrinterState.READY), gate = SafetyGate.DEFAULT))
    }

    @Test fun `heat after owner unlock follows printer state`() {
        for (s in listOf(PrinterState.READY, PrinterState.PRINTING, PrinterState.PAUSED, PrinterState.COMPLETED)) {
            assertTrue(eval(PrinterAction.HEAT, snap(s)).allowed, "heat em $s")
        }
        for (s in listOf(PrinterState.ERROR, PrinterState.OFFLINE, PrinterState.UNKNOWN, PrinterState.CONNECTING)) {
            assertFalse(eval(PrinterAction.HEAT, snap(s)).allowed, "heat em $s")
        }
    }

    @Test fun `move after owner unlock only when idle`() {
        assertTrue(eval(PrinterAction.MOVE, snap(PrinterState.READY)).allowed)
        for (s in listOf(PrinterState.PRINTING, PrinterState.PAUSED, PrinterState.HEATING, PrinterState.ERROR, PrinterState.OFFLINE)) {
            assertFalse(eval(PrinterAction.MOVE, snap(s)).allowed, "move em $s")
        }
    }

    @Test fun `stale or cached status never authorizes heat or move`() {
        assertFalse(eval(PrinterAction.HEAT, snap(PrinterState.READY, DataOrigin.CACHED)).allowed)
        assertFalse(eval(PrinterAction.MOVE, snap(PrinterState.READY, age = 60_000)).allowed)
    }
}

class UserApprovalTest {
    @Test fun `approval is scoped to action printer file and time`() {
        val a = UserApproval.grant(PrinterAction.START, "moonraker:q2", "abc", nowMillis = 1000, ttlMillis = 500)
        assertTrue(a.validFor(PrinterAction.START, "moonraker:q2", "abc", 1200).allowed)
        assertFalse(a.validFor(PrinterAction.CANCEL, "moonraker:q2", "abc", 1200).allowed)
        assertFalse(a.validFor(PrinterAction.START, "moonraker:outra", "abc", 1200).allowed)
        assertFalse(a.validFor(PrinterAction.START, "moonraker:q2", "def", 1200).allowed)
        assertFalse(a.validFor(PrinterAction.START, "moonraker:q2", "abc", 1501).allowed)
    }

    @Test fun `freshness text`() {
        assertEquals("Sem leitura ainda", Freshness.describe(null, 0))
        assertEquals("Atualizado agora", Freshness.describe(1000, 2000))
        assertEquals("Último status há 4 min", Freshness.describe(0, 4 * 60_000 + 10))
    }

    @Test fun `cost estimate formula`() {
        val c = CostEstimator.estimate(massGrams = 100.0, pricePerKg = 120.0, purgeGrams = 10.0, printHours = 2.0, powerWatts = 350.0, tariffPerKwh = 1.0)
        assertEquals(12.0, c.materialCost, 1e-9)
        assertEquals(1.2, c.purgeCost, 1e-9)
        assertEquals(0.7, c.energyCost!!, 1e-9)
        assertEquals(13.9, c.total, 1e-9)
        assertTrue(CostEstimator.estimate(10.0, 100.0).explanation.contains("energia não incluída"))
    }
}
