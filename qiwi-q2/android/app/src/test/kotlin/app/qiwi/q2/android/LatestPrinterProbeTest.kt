package app.qiwi.q2.android

import app.qiwi.q2.android.ui.devices.LatestPrinterProbe
import app.qiwi.q2.model.Endpoint
import app.qiwi.q2.model.PrinterCapabilities
import app.qiwi.q2.model.ProbeResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class LatestPrinterProbeTest {
    private val endpoint = Endpoint("192.168.0.50", 7125)
    private fun result(name: String) = ProbeResult(
        endpoint, true, null, null, null, null, name, PrinterCapabilities.NONE, emptyList(), 1,
    )

    @Test
    fun changingInputsAwayAndBackCannotRestoreAnOldProbe() = runTest {
        val pending = CompletableDeferred<ProbeResult>()
        val accepted = mutableListOf<ProbeResult>()
        val errors = mutableListOf<Exception>()
        val probes = LatestPrinterProbe(
            this, { _, _ -> withContext(NonCancellable) { pending.await() } },
            onStart = {}, onResult = { accepted += it }, onFailure = { errors += it },
        )
        probes.start(endpoint, "old-key")
        runCurrent()
        // Edit A -> B -> A. The request's text is equal again, but its identity is obsolete.
        probes.invalidate()
        probes.invalidate()
        pending.complete(result("obsolete"))
        runCurrent()
        assertTrue(accepted.isEmpty())
        assertTrue(errors.isEmpty())
    }

    @Test
    fun oldFailureCannotClearTestingForTheReplacement() = runTest {
        val oldFinished = CompletableDeferred<Unit>()
        val replacement = CompletableDeferred<ProbeResult>()
        var calls = 0
        var testing = false
        val accepted = mutableListOf<String?>()
        val errors = mutableListOf<Exception>()
        val probes = LatestPrinterProbe(
            this,
            probe = { _, _ ->
                if (calls++ == 0) withContext(NonCancellable) {
                    oldFinished.await()
                    throw IOException("old request")
                } else replacement.await()
            },
            onStart = { testing = true },
            onResult = { testing = false; accepted += it.hostname },
            onFailure = { testing = false; errors += it },
        )
        probes.start(endpoint, null)
        assertTrue(testing) // Reserved before its coroutine is dispatched.
        runCurrent()
        probes.start(endpoint, "replacement-key")
        runCurrent()
        oldFinished.complete(Unit)
        runCurrent()
        assertTrue(testing)
        assertTrue(errors.isEmpty())
        replacement.complete(result("current"))
        runCurrent()
        assertFalse(testing)
        assertEquals(listOf("current"), accepted)
    }

    @Test
    fun replacementAcceptsOnlyItsOwnResultEvenWhenTheOldRequestIgnoresCancellation() = runTest {
        val first = CompletableDeferred<ProbeResult>()
        val second = CompletableDeferred<ProbeResult>()
        var calls = 0
        val accepted = mutableListOf<String?>()
        val probes = LatestPrinterProbe(
            this,
            { _, _ -> if (calls++ == 0) withContext(NonCancellable) { first.await() } else second.await() },
            onStart = {}, onResult = { accepted += it.hostname }, onFailure = { throw AssertionError(it) },
        )
        probes.start(endpoint, null)
        runCurrent()
        probes.start(endpoint, null)
        runCurrent()
        second.complete(result("new"))
        runCurrent()
        first.complete(result("old"))
        runCurrent()
        assertEquals(listOf("new"), accepted)
    }
}
