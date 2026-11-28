package app.qiwi.q2.android

import app.qiwi.q2.android.notify.PrintWatchRules
import app.qiwi.q2.android.notify.WatchEvent
import app.qiwi.q2.android.printer.PollIntervals
import app.qiwi.q2.android.ui.me.ReprintFinder
import app.qiwi.q2.model.PrinterState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.file.Files

class PrintWatchTest {
    @Test
    fun notifiesOnlyRealTransitionsOnce() {
        assertNull(PrintWatchRules.event(null, PrinterState.COMPLETED)) // 1ª leitura nunca avisa
        assertEquals(WatchEvent.DONE, PrintWatchRules.event(PrinterState.PRINTING, PrinterState.COMPLETED))
        assertNull(PrintWatchRules.event(PrinterState.COMPLETED, PrinterState.COMPLETED)) // sem repetir
        assertNull(PrintWatchRules.event(PrinterState.READY, PrinterState.COMPLETED))
        assertEquals(WatchEvent.ERROR, PrintWatchRules.event(PrinterState.READY, PrinterState.ERROR))
        assertEquals(WatchEvent.PAUSED, PrintWatchRules.event(PrinterState.PRINTING, PrinterState.PAUSED))
        assertEquals(WatchEvent.CANCELLED, PrintWatchRules.event(PrinterState.PAUSED, PrinterState.CANCELLED))
        assertNull(PrintWatchRules.event(PrinterState.PAUSED, PrinterState.PRINTING))
    }

    @Test
    fun adaptivePollingDependsOnDeviceScreen() {
        assertEquals(PollIntervals.OTHER_SCREENS_MS, PollIntervals.currentMs())
        PollIntervals.enterDeviceScreen()
        assertEquals(PollIntervals.DEVICE_SCREEN_MS, PollIntervals.currentMs())
        PollIntervals.leaveDeviceScreen()
        PollIntervals.leaveDeviceScreen() // nunca fica negativo
        assertEquals(PollIntervals.OTHER_SCREENS_MS, PollIntervals.currentMs())
    }

    @Test
    fun reprintFindsTheSameSlicedFileBySha() {
        val dir = Files.createTempDirectory("sliced").toFile()
        val a = java.io.File(dir, "a.gcode").apply { writeText("G28\nG1 X1\n") }
        java.io.File(dir, "b.gcode").writeText("G28\nG1 X2\n")
        java.io.File(dir, "c.txt").writeText("G28\nG1 X1\n")
        assertEquals(a, ReprintFinder.find(dir, ReprintFinder.sha256(a)))
        assertNull(ReprintFinder.find(dir, "0".repeat(64)))
        dir.deleteRecursively()
    }
}
