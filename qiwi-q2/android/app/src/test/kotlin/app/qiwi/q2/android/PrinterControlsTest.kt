package app.qiwi.q2.android

import app.qiwi.q2.android.data.settings.PrinterUnlockCodec
import app.qiwi.q2.android.printer.ConsoleRules
import app.qiwi.q2.android.printer.ControlCommand
import app.qiwi.q2.android.printer.ControlUnlock
import app.qiwi.q2.android.printer.ExtrasJson
import app.qiwi.q2.android.printer.FileThumb
import app.qiwi.q2.android.printer.Heater
import app.qiwi.q2.android.printer.KlipperText
import app.qiwi.q2.android.printer.MaterialPreset
import app.qiwi.q2.domain.Decision
import app.qiwi.q2.domain.OperationPolicy
import app.qiwi.q2.domain.PrinterAction
import app.qiwi.q2.domain.SafetyGate
import app.qiwi.q2.model.DataOrigin
import app.qiwi.q2.model.PrinterSnapshot
import app.qiwi.q2.model.PrinterState
import app.qiwi.q2.model.Temperature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrinterControlsTest {
    private fun snap(state: PrinterState, nozzle: Double = 25.0, chamber: Temperature? = Temperature(30.0, 0.0)) = PrinterSnapshot(
        state = state, klippyState = "ready", stateMessage = null,
        extruder = Temperature(nozzle, 0.0), bed = Temperature(25.0, 0.0), chamber = chamber,
        progress = null, filename = null, printDurationSec = null, totalDurationSec = null,
        currentLayer = null, totalLayers = null, receivedAtMillis = 1_000, origin = DataOrigin.LIVE,
    )

    @Test
    fun temperatureCommandsRespectQ2Limits() {
        val ready = snap(PrinterState.READY)
        assertEquals("M104 S215", ControlCommand.SetTemp(Heater.NOZZLE, 215).gcode())
        assertEquals("M140 S60", ControlCommand.SetTemp(Heater.BED, 60).gcode())
        assertEquals("SET_HEATER_TEMPERATURE HEATER=chamber TARGET=45", ControlCommand.SetTemp(Heater.CHAMBER, 45).gcode())
        assertNull(ControlCommand.SetTemp(Heater.NOZZLE, 370).validate(ready))
        assertNotNull(ControlCommand.SetTemp(Heater.NOZZLE, 371).validate(ready))
        assertNotNull(ControlCommand.SetTemp(Heater.BED, 121).validate(ready))
        assertNotNull(ControlCommand.SetTemp(Heater.CHAMBER, 66).validate(ready))
        assertNotNull(ControlCommand.SetTemp(Heater.CHAMBER, 40).validate(snap(PrinterState.READY, chamber = null)))
        assertEquals(PrinterAction.HEAT, ControlCommand.SetTemp(Heater.BED, 0).action)
        assertEquals(250, MaterialPreset.ABS.targetFor(Heater.NOZZLE))
    }

    @Test
    fun fansLightMovesAndExtrusion() {
        val ready = snap(PrinterState.READY)
        val printing = snap(PrinterState.PRINTING, nozzle = 210.0)
        assertEquals("M106 S255", ControlCommand.SetFan(null, "peça", 100).gcode())
        assertEquals("M106 S128", ControlCommand.SetFan(null, "peça", 50).gcode())
        assertEquals("SET_FAN_SPEED FAN=chamber_fan SPEED=0.50", ControlCommand.SetFan("chamber_fan", "câmara", 50).gcode())
        assertNotNull(ControlCommand.SetFan("x;RESTART", "x", 50).validate(ready))
        assertEquals("SET_PIN PIN=caselight VALUE=1", ControlCommand.Light(true).gcode())
        assertEquals("G91\nG1 Z0.1 F600\nG90", ControlCommand.Jog('Z', 0.1).gcode())
        assertEquals("G91\nG1 X-50 F6000\nG90", ControlCommand.Jog('X', -50.0).gcode())
        assertNull(ControlCommand.Jog('X', 10.0).validate(ready))
        assertNotNull(ControlCommand.Jog('X', 10.0).validate(printing)) // bloqueado durante a impressão
        assertNotNull(ControlCommand.Jog('X', 500.0).validate(ready))
        assertEquals("G28 X Y", ControlCommand.Home("XY").gcode())
        assertNotNull(ControlCommand.Extrude(10).validate(ready)) // bico frio
        assertNull(ControlCommand.Extrude(10).validate(snap(PrinterState.READY, nozzle = 200.0)))
        assertEquals(PrinterAction.MOVE, ControlCommand.MotorsOff.action)
        assertNotNull(ControlCommand.Speed(120).validate(ready)) // só durante a impressão
        assertNull(ControlCommand.Speed(120).validate(printing))
        assertEquals("M221 S95", ControlCommand.Flow(95).gcode())
        assertNotNull(ControlCommand.Babystep(0.2).validate(printing))
        assertNotNull(ControlCommand.Macro("SAVE_CONFIG", "x").validate(ready))
    }

    @Test
    fun defaultGateKeepsEveryControlLocked() {
        val ready = snap(PrinterState.READY)
        listOf(ControlCommand.SetTemp(Heater.NOZZLE, 200), ControlCommand.Jog('X', 1.0), ControlCommand.Light(true)).forEach { c ->
            val d = OperationPolicy.evaluate(c.action, ready, 1_000, SafetyGate.DEFAULT)
            assertEquals(SafetyGate.LOCKED_MESSAGE, (d as Decision.Denied).reason)
        }
    }

    @Test
    fun unlockNeedsFullChecklistAndOwner() {
        val all = ControlUnlock.CHECKLIST.indices.toSet()
        assertFalse(ControlUnlock.canUnlock(all, ownerConfirmed = false))
        assertFalse(ControlUnlock.canUnlock(all - 0, ownerConfirmed = true))
        assertTrue(ControlUnlock.canUnlock(all, ownerConfirmed = true))
        assertTrue(ControlUnlock.auditDetail("Q2", "05/11 10:00").contains(ControlUnlock.OWNER_STATEMENT))
        // Liberação por impressora; lixo continua TRAVADO.
        val map = mapOf("p-1" to 1_700_000_000_000L)
        assertEquals(map, PrinterUnlockCodec.decode(PrinterUnlockCodec.encode(map)))
        assertTrue(PrinterUnlockCodec.decode("p-2=abc;;=5;p 3=9").isEmpty())
        assertTrue(PrinterUnlockCodec.decode(null).isEmpty())
    }

    @Test
    fun consoleUsesPreflightLists() {
        assertNull(ConsoleRules.check("G28"))
        assertNull(ConsoleRules.check("M104 S200"))
        assertNull(ConsoleRules.check("M115"))
        assertNotNull(ConsoleRules.check("SAVE_CONFIG"))
        assertNotNull(ConsoleRules.check("FIRMWARE_RESTART"))
        assertNotNull(ConsoleRules.check("RUN_SHELL_COMMAND CMD=x"))
        assertNotNull(ConsoleRules.check("FOO_BAR"))
        assertNotNull(ConsoleRules.check("G28\nSAVE_CONFIG"))
        assertNotNull(ConsoleRules.check(""))
    }

    @Test
    fun klipperMessagesAndNames() {
        assertEquals("Impressora pronta", KlipperText.translate("Printer is ready"))
        assertEquals("Em espera", KlipperText.translate("standby"))
        assertTrue(KlipperText.translate("Klipper reports: SHUTDOWN\nOnce the underlying issue…")!!.contains("SHUTDOWN"))
        assertEquals("algo novo", KlipperText.translate("algo novo"))
        assertNull(KlipperText.translate("  "))
        assertEquals("cauda removida camada 02mm", KlipperText.cleanFileName("cauda_removida_camada_02mm.gcode.3mf"))
        assertEquals("suporte celular", KlipperText.cleanFileName("pasta/suporte_celular.gcode"))
        assertEquals("–", KlipperText.cleanFileName(null))
    }

    @Test
    fun metadataThumbnailsAndConsoleParsing() {
        val meta = """{"result":{"filename":"a/b.gcode","thumbnails":[
            {"width":32,"height":32,"relative_path":".thumbs/b-32x32.png"},
            {"width":300,"height":300,"relative_path":".thumbs/b-300x300.png"}]}}"""
        val t = ExtrasJson.thumbnails(meta)
        assertEquals(2, t.size)
        assertEquals("a/.thumbs/b-300x300.png", ExtrasJson.bestThumbPath("a/b.gcode", t))
        assertEquals(".thumbs/x.png", ExtrasJson.bestThumbPath("x.gcode", listOf(FileThumb(".thumbs/x.png", 10, 10))))
        assertNull(ExtrasJson.bestThumbPath("x.gcode", listOf(FileThumb("../../etc/passwd", 10, 10))))
        assertNull(ExtrasJson.bestThumbPath("x.gcode", emptyList()))
        assertTrue(ExtrasJson.thumbnails("{lixo").isEmpty())
        val store = ExtrasJson.gcodeStore("""{"result":{"gcode_store":[{"message":"G28","time":1.0,"type":"command"},{"message":"ok","time":2.0,"type":"response"}]}}""")
        assertEquals(listOf(false, true), store.map { it.isResponse })
        val objs = ExtrasJson.objectList("""{"result":{"objects":["gcode_macro LOAD_FILAMENT","fan_generic chamber_fan","fan_generic aux_fan","fan_generic bad;name"]}}""")
        assertEquals(listOf("chamber_fan", "aux_fan"), ExtrasJson.genericFans(objs))
        assertEquals("pasta%20x/a%20b.gcode.3mf", ExtrasJson.encodePath("pasta x/a b.gcode.3mf"))
    }
}
