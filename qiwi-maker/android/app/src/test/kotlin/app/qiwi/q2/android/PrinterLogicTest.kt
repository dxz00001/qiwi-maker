package app.qiwi.q2.android

import app.qiwi.q2.android.data.repo.AuditRepository
import app.qiwi.q2.android.data.repo.HistoryFilter
import app.qiwi.q2.android.data.settings.SafetyUnlock
import app.qiwi.q2.android.printer.AUTH_REJECTED_MESSAGE
import app.qiwi.q2.android.printer.CameraSnapshotFetcher
import app.qiwi.q2.android.printer.CameraUrlResolver
import app.qiwi.q2.android.printer.LiveStatus
import app.qiwi.q2.android.printer.LiveStatusReducer
import app.qiwi.q2.android.printer.NetworkPolicy
import app.qiwi.q2.android.printer.ProbeJson
import app.qiwi.q2.android.ui.devices.HostInput
import app.qiwi.q2.android.ui.prepare.PrepareUiState
import app.qiwi.q2.domain.PrinterError
import app.qiwi.q2.model.DataOrigin
import app.qiwi.q2.model.Endpoint
import app.qiwi.q2.model.JobState
import app.qiwi.q2.model.PrinterCapabilities
import app.qiwi.q2.model.PrinterSnapshot
import app.qiwi.q2.model.PrinterState
import app.qiwi.q2.model.ProbeResult
import app.qiwi.q2.model.ProbeStep
import app.qiwi.q2.model.Temperature
import app.qiwi.q2.model.UploadReceipt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

class PrinterLogicTest {

    private fun snap(state: PrinterState, at: Long) = PrinterSnapshot(
        state = state, klippyState = "ready", stateMessage = null, extruder = Temperature(25.0, 0.0), bed = null, chamber = null,
        progress = null, filename = null, printDurationSec = null, totalDurationSec = null, currentLayer = null, totalLayers = null,
        receivedAtMillis = at, origin = DataOrigin.LIVE,
    )

    @Test
    fun localHosts() {
        assertTrue(NetworkPolicy.isLocalHost("192.168.0.50"))
        assertTrue(NetworkPolicy.isLocalHost("10.1.2.3"))
        assertTrue(NetworkPolicy.isLocalHost("172.20.0.1"))
        assertTrue(NetworkPolicy.isLocalHost("q2.local"))
        assertTrue(NetworkPolicy.isLocalHost("[fe80::1]"))
        assertFalse(NetworkPolicy.isLocalHost("8.8.8.8"))
        assertFalse(NetworkPolicy.isLocalHost("172.32.0.1"))
        assertFalse(NetworkPolicy.isLocalHost("example.com"))
    }

    @Test
    fun lanOnlyRefusesPublicIpButAcceptsNames() {
        assertTrue(NetworkPolicy.lanOnlyViolation("8.8.8.8", lanOnly = true) != null)
        assertNull(NetworkPolicy.lanOnlyViolation("8.8.8.8", lanOnly = false))
        assertNull(NetworkPolicy.lanOnlyViolation("minha-q2", lanOnly = true))
        assertNull(NetworkPolicy.lanOnlyViolation("192.168.1.9", lanOnly = true))
    }

    @Test
    fun hostInputDefaultsToMoonrakerPort() {
        val ep = HostInput.parse("192.168.0.50", lanOnly = true).getOrThrow()
        assertEquals(Endpoint.DEFAULT_MOONRAKER_PORT, ep.port)
        assertEquals(80, HostInput.parse("192.168.0.50:80", lanOnly = true).getOrThrow().port)
        assertTrue(HostInput.parse("", lanOnly = true).isFailure)
        assertTrue(HostInput.parse("192.168.0.50/x", lanOnly = true).isFailure)
        assertTrue(HostInput.parse("1.2.3.4", lanOnly = true).isFailure)
    }

    @Test
    fun cameraRelativeUrlResolvesAgainstWebUiPort80() {
        val ep = Endpoint("192.168.0.50", 7125)
        val r = CameraUrlResolver.resolve(ep, "/webcam/?action=snapshot", lanOnly = true)
        assertEquals(CameraUrlResolver.Resolved.Ok("http://192.168.0.50/webcam/?action=snapshot", sameHost = true), r)
    }

    @Test
    fun cameraAbsoluteUrlUsedAsIsAndChecked() {
        val ep = Endpoint("192.168.0.50", 7125)
        val abs = CameraUrlResolver.resolve(ep, "http://192.168.0.50:8080/snap.jpg", lanOnly = true)
        assertEquals(CameraUrlResolver.Resolved.Ok("http://192.168.0.50:8080/snap.jpg", sameHost = true), abs)
        assertTrue(CameraUrlResolver.resolve(ep, "http://cam.example.com/x.jpg", lanOnly = true) is CameraUrlResolver.Resolved.Refused)
        assertTrue(CameraUrlResolver.resolve(ep, "http://u:p@192.168.0.50/x.jpg", lanOnly = true) is CameraUrlResolver.Resolved.Refused)
        assertTrue(CameraUrlResolver.resolve(ep, "rtsp://192.168.0.50/s", lanOnly = true) is CameraUrlResolver.Resolved.Refused)
        assertTrue(CameraUrlResolver.resolve(ep, null, lanOnly = true) is CameraUrlResolver.Resolved.Refused)
        val other = CameraUrlResolver.resolve(ep, "http://192.168.0.60/x.jpg", lanOnly = true)
        assertEquals(CameraUrlResolver.Resolved.Ok("http://192.168.0.60/x.jpg", sameHost = false), other)
    }

    @Test
    fun probeJsonRoundTrip() {
        val r = ProbeResult(
            endpoint = Endpoint("192.168.0.50", 7125),
            reachable = true,
            moonrakerVersion = "v0.8.0",
            apiVersion = "1.4.0",
            klippyState = "ready",
            klipperVersion = "v0.12.0",
            hostname = "qidi-q2",
            capabilities = PrinterCapabilities(setOf("extruder", "heater_bed"), setOf("history"), true, true, false, true, null, false),
            steps = listOf(ProbeStep("info", "GET", "/server/info", 200, 12, true, null)),
            probedAtMillis = 99,
        )
        assertEquals(r, ProbeJson.decode(ProbeJson.encode(r)))
        assertEquals("Moonraker v0.8.0 · Klipper v0.12.0", ProbeJson.firmwareLabel(r))
        assertNull(ProbeJson.decode("lixo"))
    }

    @Test
    fun liveStatusKeepsLastDataWhenOffline() {
        var st = LiveStatus()
        assertEquals(PrinterState.CONNECTING, st.displayState)
        st = LiveStatusReducer.onSnapshot(st, snap(PrinterState.READY, 10))
        assertEquals(PrinterState.READY, st.displayState)
        st = LiveStatusReducer.onSnapshot(st, snap(PrinterState.OFFLINE, 20))
        assertEquals(PrinterState.OFFLINE, st.displayState)
        assertEquals(10L, st.lastData?.receivedAtMillis)
        st = LiveStatusReducer.onFailure(st, "sem rede")
        assertTrue(st.isOffline)
        assertEquals("sem rede", st.error)
        st = LiveStatusReducer.onSnapshot(st, snap(PrinterState.PRINTING, 30))
        assertNull(st.error)
        assertEquals(PrinterState.PRINTING, st.displayState)
    }

    @Test
    fun unauthorizedOfflineShowsKeyRejected() {
        val offline = LiveStatusReducer.onSnapshot(LiveStatus(), snap(PrinterState.OFFLINE, 5))
        assertEquals(AUTH_REJECTED_MESSAGE, LiveStatusReducer.withAdapterError(offline, PrinterError.Unauthorized()).error)
        assertNull(LiveStatusReducer.withAdapterError(offline, null).error)
        val online = LiveStatusReducer.onSnapshot(LiveStatus(), snap(PrinterState.READY, 5))
        assertNull(LiveStatusReducer.withAdapterError(online, PrinterError.Unauthorized()).error)
    }

    @Test
    fun cameraReadIsBoundedAndSampled() {
        val ok = CameraSnapshotFetcher.readBounded(ByteArrayInputStream(ByteArray(1000)), 2000)
        assertEquals(1000, ok.size)
        assertThrows(IOException::class.java) {
            CameraSnapshotFetcher.readBounded(ByteArrayInputStream(ByteArray(3000)), 2000)
        }
        assertEquals(1, CameraSnapshotFetcher.sampleSizeFor(1920, 1080))
        assertEquals(2, CameraSnapshotFetcher.sampleSizeFor(2592, 1944))
        assertEquals(8, CameraSnapshotFetcher.sampleSizeFor(8000, 6000)) // 8000/4 = 2000 > 1920
    }

    @Test
    fun prepareStateIgnoresDataFromOtherPrinter() {
        val receipt = UploadReceipt("peca.gcode", "abc", 10, printStarted = false)
        val s = PrepareUiState(
            selectedPrinterId = "b",
            snapshot = snap(PrinterState.READY, 1), snapshotPrinterId = "a",
            receipt = receipt, receiptPrinterId = "a",
        )
        assertNull(s.currentSnapshot)
        assertNull(s.currentReceipt)
        val same = s.copy(selectedPrinterId = "a")
        assertEquals(receipt, same.currentReceipt)
        assertEquals(1L, same.currentSnapshot?.receivedAtMillis)
    }

    @Test
    fun historyFilters() {
        assertTrue(HistoryFilter.SUCCESS.matches(JobState.COMPLETED.name))
        assertFalse(HistoryFilter.SUCCESS.matches(JobState.UPLOADED.name))
        assertTrue(HistoryFilter.CANCELLED.matches(JobState.CANCELLED.name))
        assertTrue(HistoryFilter.ERROR.matches(JobState.INTERRUPTED.name))
        assertTrue(HistoryFilter.ERROR.matches(JobState.ERROR.name))
        assertTrue(HistoryFilter.ALL.matches("QUALQUER"))
        assertFalse(HistoryFilter.ERROR.matches("QUALQUER"))
    }

    @Test
    fun auditRedactsSecrets() {
        val red = AuditRepository.redact("api_key=abc123 destino=1.2.3.4 token: xyz http://user:pw@host/x")
        assertFalse(red.contains("abc123"))
        assertFalse(red.contains("xyz"))
        assertFalse(red.contains("user:pw"))
        assertTrue(red.contains("destino=1.2.3.4"))
    }

    @Test
    fun safetyUnlockRequiresExactPhraseAndNote() {
        assertTrue(SafetyUnlock.canUnlock("REVISEI A IMPRESSORA", "Troquei a fonte"))
        assertFalse(SafetyUnlock.canUnlock("revisei a impressora", "Troquei a fonte"))
        assertFalse(SafetyUnlock.canUnlock("REVISEI A IMPRESSORA", "  ok "))
    }
}
