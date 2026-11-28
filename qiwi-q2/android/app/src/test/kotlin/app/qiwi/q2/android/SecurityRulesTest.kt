package app.qiwi.q2.android

import app.qiwi.q2.android.data.db.MigrationSql
import app.qiwi.q2.android.library.ModelImporter
import app.qiwi.q2.android.printer.CameraUrlResolver
import app.qiwi.q2.android.printer.IdentityRules
import app.qiwi.q2.android.printer.SnapshotFreshness
import app.qiwi.q2.android.ui.devices.ProbeMessages
import app.qiwi.q2.domain.OperationPolicy
import app.qiwi.q2.model.DataOrigin
import app.qiwi.q2.model.Endpoint
import app.qiwi.q2.model.PrinterCapabilities
import app.qiwi.q2.model.PrinterSnapshot
import app.qiwi.q2.model.PrinterState
import app.qiwi.q2.model.ProbeResult
import app.qiwi.q2.model.ProbeStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SecurityRulesTest {

    @Test
    fun identityRules() {
        assertEquals(IdentityRules.Verdict.Same, IdentityRules.compare("moonraker:q2", "moonraker:q2"))
        assertEquals(IdentityRules.Verdict.FirstUse("moonraker:q2"), IdentityRules.compare(null, "moonraker:q2"))
        assertEquals(IdentityRules.Verdict.Mismatch("moonraker:a", "moonraker:b"), IdentityRules.compare("moonraker:a", "moonraker:b"))
        // Probe sem hostname nunca apaga a identidade salva.
        assertEquals(IdentityRules.Verdict.Unknown, IdentityRules.compare("moonraker:a", null))
        assertTrue(IdentityRules.otherMachineMessage("outra").contains("hostname outra"))
    }

    @Test
    fun apiKeyNeverGoesInClearTextWhenEndpointUsesTls() {
        val tls = Endpoint("192.168.0.50", 7125, useTls = true)
        assertFalse(CameraUrlResolver.mayAttachApiKey(tls, "http://192.168.0.50/webcam/?action=snapshot"))
        assertTrue(CameraUrlResolver.mayAttachApiKey(tls, "https://192.168.0.50/webcam/?action=snapshot"))
        val plain = Endpoint("192.168.0.50", 7125)
        assertTrue(CameraUrlResolver.mayAttachApiKey(plain, "http://192.168.0.50/webcam/?action=snapshot"))
        assertTrue(CameraUrlResolver.mayAttachApiKey(plain, "https://192.168.0.50:8443/snap.jpg"))
    }

    @Test
    fun apiKeyNeverGoesToOtherHosts() {
        val ep = Endpoint("192.168.0.50", 7125)
        assertFalse(CameraUrlResolver.mayAttachApiKey(ep, "http://192.168.0.60/snap.jpg"))
        assertFalse(CameraUrlResolver.mayAttachApiKey(ep, "https://cam.example.com/snap.jpg"))
        assertFalse(CameraUrlResolver.mayAttachApiKey(ep, "http://u:p@192.168.0.50/snap.jpg"))
        assertFalse(CameraUrlResolver.mayAttachApiKey(ep, "rtsp://192.168.0.50/s"))
        assertFalse(CameraUrlResolver.mayAttachApiKey(ep, "não é url"))
    }

    @Test
    fun migrationAddsUseTlsOnlyWhenMissing() {
        val stmts = MigrationSql.v1ToV2(setOf("id", "name", "host", "port"))
        assertEquals(1, stmts.size)
        assertTrue(stmts[0].contains("ADD COLUMN `useTls` INTEGER NOT NULL DEFAULT 0"))
        assertTrue(stmts[0].contains("`printers`"))
        assertTrue(MigrationSql.v1ToV2(setOf("id", "host", "useTls")).isEmpty())
    }

    private fun probe(reachable: Boolean, authRequired: Boolean, status: Int?) = ProbeResult(
        endpoint = Endpoint("192.168.0.50"),
        reachable = reachable,
        moonrakerVersion = null, apiVersion = null, klippyState = null, klipperVersion = null, hostname = null,
        capabilities = PrinterCapabilities.NONE.copy(authRequired = authRequired),
        steps = listOf(ProbeStep("Identidade Moonraker", "GET", "/server/info", status, 10, status == 200, null)),
        probedAtMillis = 1,
    )

    @Test
    fun probeMessagesDistinguishAuthFromUnreachable() {
        assertEquals(ProbeMessages.AUTH, ProbeMessages.problemFor(probe(false, true, 401)))
        assertEquals(ProbeMessages.AUTH, ProbeMessages.problemFor(probe(false, false, 403)))
        assertEquals(ProbeMessages.UNREACHABLE, ProbeMessages.problemFor(probe(false, false, null)))
        assertNull(ProbeMessages.problemFor(probe(true, true, 200)))
    }

    @Test
    fun singleReadIsLiveOnlyWhileFresh() {
        val s = PrinterSnapshot(
            PrinterState.READY, "ready", null, null, null, null, null, null, null, null, null, null,
            receivedAtMillis = 1_000_000, origin = DataOrigin.LIVE,
        )
        assertTrue(SnapshotFreshness.isLiveNow(s, 1_000_000 + 5_000))
        val old = 1_000_000 + OperationPolicy.MAX_STATUS_AGE_FOR_CONTROL_MS + 1
        assertFalse(SnapshotFreshness.isLiveNow(s, old))
        assertEquals("Leitura de há 4 min", SnapshotFreshness.staleLabel(s, 1_000_000 + 4 * 60_000))
        assertFalse(SnapshotFreshness.isLiveNow(s.copy(origin = DataOrigin.CACHED), 1_000_000))
    }

    @Test
    fun staleTempCleanupOnlyTouchesOldFilesInsideDir() {
        val dir = Files.createTempDirectory("qiwi-gcode").toFile()
        try {
            val now = System.currentTimeMillis()
            val old = File(dir, "old.gcode").apply { writeText("G1"); setLastModified(now - 2 * 3_600_000) }
            val fresh = File(dir, "fresh.gcode").apply { writeText("G1") }
            val sub = File(dir, "sub").apply { mkdirs() }
            val nested = File(sub, "nested.gcode").apply { writeText("G1"); setLastModified(now - 2 * 3_600_000) }
            assertEquals(1, ModelImporter.deleteStaleFiles(dir, now, ModelImporter.STALE_TEMP_MS))
            assertFalse(old.exists())
            assertTrue(fresh.exists())
            assertTrue(nested.exists())
            assertEquals(0, ModelImporter.deleteStaleFiles(File(dir, "não-existe"), now, 0))
        } finally {
            dir.deleteRecursively()
        }
    }
}
