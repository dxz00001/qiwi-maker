package app.qiwi.q2.android

import app.qiwi.q2.android.printer.BoxChoice
import app.qiwi.q2.android.printer.BoxRules
import app.qiwi.q2.android.printer.BoxState
import app.qiwi.q2.android.printer.ControlCommand
import app.qiwi.q2.android.ui.prepare.FilamentAdvice
import app.qiwi.q2.android.ui.prepare.PrepareUiState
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

class BoxSlotsTest {
    private val objs = setOf("multi_color_controller", "save_variables", "extruder")

    private fun query(base: Int = 0, enable: Int = 1, t0: String = "slot1", nested: Boolean = false): String {
        val box = """
            "box_count": 1,
            "box0_box_inserted_0": 1, "box0_box_inserted_1": 1, "box0_box_inserted_2": 0, "box0_box_inserted_3": 1,
            "box0_filament_info_0_filament_type": "PLA", "box0_filament_info_0_color_rgb_str": "#FF0000",
            "box0_filament_info_1_filament_type": "PETG-CF", "box0_filament_info_1_color_rgb_str": "00FF00", "box0_filament_info_1_vendor_str": "QIDI",
            "box0_filament_info_3_filament_type": "ABS", "box0_filament_info_3_color_rgb_str": "#0000FF"
        """
        val mcc = if (nested) "{\"box\": {$box}}" else "{$box}"
        val vars = (0..15).joinToString(",") { "\"slot${it + base}\": {}" } + ", \"enable_box\": $enable, \"value_t0\": \"'$t0'\""
        return """{"result":{"status":{"multi_color_controller":$mcc,"save_variables":{"variables":{$vars}}}}}"""
    }

    private fun parse(q: String) = BoxRules.parse(q.replace("\"'", "\"").replace("'\"", "\""), objs)

    @Test
    fun readsSlotsTypesAndColors() {
        val b = parse(query())
        assertTrue(b.hasBox); assertEquals(1, b.boxCount); assertFalse(b.multiBox)
        assertEquals(4, b.slots.size)
        assertEquals("PLA", b.slots[0].type); assertEquals("PETG-CF", b.slots[1].type)
        assertEquals("Slot 2", b.slots[1].label(false))
        assertEquals(3, b.selectable.size) // o slot 3 está vazio
        assertTrue(b.canChoose)
        assertEquals("slot1", b.current?.klipperName)
    }

    @Test
    fun nestedBoxObjectIsAlsoUnderstood() {
        val b = parse(query(nested = true))
        assertEquals(4, b.slots.size); assertEquals("ABS", b.slots[3].type)
    }

    @Test
    fun slotNamesFollowTheKeysThePrinterHas() {
        assertEquals("slot0", parse(query(base = 0, t0 = "slot0")).slots[0].klipperName)
        val one = parse(query(base = 1, t0 = "slot1"))
        assertEquals("slot1", one.slots[0].klipperName); assertEquals("slot2", one.slots[1].klipperName)
        assertEquals(one.slots[0], one.current)
    }

    @Test
    fun withoutBoxObjectItIsExternalSpoolOnly() {
        val b = BoxRules.parse(query(), setOf("extruder"))
        assertFalse(b.hasBox); assertFalse(b.canChoose); assertEquals(BoxState.NONE, b)
        assertTrue(BoxRules.queryNames(setOf("extruder")).isEmpty())
        assertEquals(listOf("multi_color_controller", "save_variables"), BoxRules.queryNames(objs))
        assertNotNull(BoxRules.validate(BoxChoice.External, b))
    }

    @Test
    fun withoutSlotNamesItDoesNotGuess() {
        val q = """{"result":{"status":{"multi_color_controller":{"box_count":1,"box0_box_inserted_0":1,"box0_filament_info_0_filament_type":"PLA"},"save_variables":{"variables":{"enable_box":1}}}}}"""
        val b = BoxRules.parse(q, objs)
        assertTrue(b.hasBox); assertFalse(b.canChoose)
        assertNull(b.slots[0].klipperName)
    }

    @Test
    fun typeVersusMaterial() {
        assertTrue(BoxRules.typeMatches("PLA Basic", "Generic PLA"))
        assertTrue(BoxRules.typeMatches("PLA+", "PLA"))
        assertFalse(BoxRules.typeMatches("PETG-CF", "PLA"))
        assertTrue(BoxRules.typeMatches(null, "PLA"))
        assertTrue(BoxRules.typeMatches("???", "PLA"))
        assertEquals("PETG", BoxRules.baseType("PETG-CF"))
        assertTrue(BoxRules.mismatchMessage("Slot 2", "PETG", "PLA").contains("PETG"))
    }

    @Test
    fun fixedCommandsOnlyForWhatDiffers() {
        val b = parse(query(enable = 1, t0 = "slot1"))
        val s2 = BoxChoice.Slot("slot2", "Slot 3")
        assertEquals(listOf("SAVE_VARIABLE VARIABLE=value_t0 VALUE=\"'slot2'\""), BoxRules.commands(s2, b))
        assertTrue(BoxRules.commands(BoxChoice.Slot("slot1", "Slot 2"), b).isEmpty())
        assertEquals(listOf("SAVE_VARIABLE VARIABLE=enable_box VALUE=0"), BoxRules.commands(BoxChoice.External, b))
        val ext = parse(query(enable = 0, t0 = "slot1"))
        assertEquals(
            listOf("SAVE_VARIABLE VARIABLE=enable_box VALUE=1", "SAVE_VARIABLE VARIABLE=value_t0 VALUE=\"'slot2'\""),
            BoxRules.commands(s2, ext),
        )
        assertTrue(BoxRules.commands(BoxChoice.External, ext).isEmpty())
    }

    @Test
    fun invalidChoicesAreRejectedAndReadbackConfirms() {
        val b = parse(query())
        assertNull(BoxRules.validate(BoxChoice.Slot("slot3", "Slot 4"), b))
        assertNotNull(BoxRules.validate(BoxChoice.Slot("slot2", "Slot 3"), b)) // vazio
        assertNotNull(BoxRules.validate(BoxChoice.Slot("slot1; M104 S300", "x"), b))
        assertNotNull(BoxRules.validate(BoxChoice.Slot("slot9", "x"), b))
        val after = parse(query(t0 = "slot2"))
        assertTrue(BoxRules.confirms(after, BoxChoice.Slot("slot2", "Slot 3")))
        assertFalse(BoxRules.confirms(b, BoxChoice.Slot("slot2", "Slot 3")))
        assertTrue(BoxRules.confirms(parse(query(enable = 0)), BoxChoice.External))
        assertFalse(BoxRules.confirms(b, BoxChoice.External))
    }

    private fun snap(state: PrinterState) = PrinterSnapshot(
        state = state, klippyState = "ready", stateMessage = null, extruder = Temperature(25.0, 0.0), bed = Temperature(25.0, 0.0), chamber = null,
        progress = null, filename = null, printDurationSec = null, totalDurationSec = null, currentLayer = null, totalLayers = null,
        receivedAtMillis = 1_000, origin = DataOrigin.LIVE,
    )

    @Test
    fun boxControlCommandsOnlyWhenStandbyAndValidName() {
        val ready = snap(PrinterState.READY)
        assertNull(ControlCommand.SetBoxSlot("slot2").validate(ready))
        assertNotNull(ControlCommand.SetBoxSlot("slot2").validate(snap(PrinterState.PRINTING)))
        assertNotNull(ControlCommand.SetBoxSlot("slot2").validate(null))
        assertNotNull(ControlCommand.SetBoxSlot("slot2\nM104 S300").validate(ready))
        assertEquals("SAVE_VARIABLE VARIABLE=value_t0 VALUE=\"'slot2'\"", ControlCommand.SetBoxSlot("slot2").gcode())
        assertEquals("SAVE_VARIABLE VARIABLE=enable_box VALUE=1", ControlCommand.SetBoxEnabled(true).gcode())
        assertNotNull(ControlCommand.SetBoxEnabled(false).validate(snap(PrinterState.PRINTING)))
    }

    @Test
    fun mismatchHoldsPrintUntilOwnerAcknowledges() {
        val box = parse(query(t0 = "slot1")) // slot 2 = PETG-CF
        val s = PrepareUiState(box = box, selectedFilament = "PLA")
        assertNotNull(FilamentAdvice.mismatch(s))
        assertNotNull(FilamentAdvice.blocker(s))
        assertNull(FilamentAdvice.blocker(s.copy(boxAck = true)))
        assertNull(FilamentAdvice.mismatch(s.copy(boxChoice = BoxChoice.Slot("slot0", "Slot 1")))) // slot 1 = PLA
        assertNull(FilamentAdvice.mismatch(PrepareUiState(box = BoxState.NONE, selectedFilament = "PLA")))
        assertNull(FilamentAdvice.mismatch(PrepareUiState(box = null)))
    }
}
