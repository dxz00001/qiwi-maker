package app.qiwi.q2.android

import app.qiwi.q2.android.data.settings.LastFilament
import app.qiwi.q2.android.data.settings.LastFilamentCodec
import app.qiwi.q2.android.printer.BoxChoice
import app.qiwi.q2.android.printer.BoxSlot
import app.qiwi.q2.android.printer.BoxState
import app.qiwi.q2.android.printer.ExternalSpool
import app.qiwi.q2.android.printer.FilamentNow
import app.qiwi.q2.android.printer.SpoolPrice
import app.qiwi.q2.android.ui.prepare.TimelapseFrames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

class FilamentNowTest {
    private val ext = BoxState(supported = false, external = ExternalSpool("PETG", "#112233", "QIDI"))

    @Test fun liveExternalSpoolWinsOverEverything() {
        val now = FilamentNow.resolve(ext, null, LastFilament("PLA", "#FFFFFF"), "ABS", "#000000")!!
        assertEquals("PETG", now.type)
        assertEquals("#112233", now.colorHex)
        assertEquals(FilamentNow.Source.LIVE, now.source)
    }

    @Test fun printerOffShowsTheLastReading() {
        val now = FilamentNow.resolve(null, null, LastFilament("PLA", "#FFFFFF"), "ABS", null)!!
        assertEquals("PLA", now.type)
        assertEquals(FilamentNow.Source.LAST_KNOWN, now.source)
    }

    @Test fun withoutReadingsTheRegisteredSpoolIsUsed() {
        val now = FilamentNow.resolve(null, null, null, "ABS", "#FF0000")!!
        assertEquals(FilamentNow.Source.SPOOL, now.source)
        assertNull(FilamentNow.resolve(null, null, null, null, null))
    }

    @Test fun theChosenBoxSlotIsShown() {
        val box = BoxState(
            supported = true, boxCount = 1,
            slots = listOf(BoxSlot(0, 0, true, "PLA", "#00FF00", "QIDI", "slot1"), BoxSlot(0, 1, true, "TPU", "#0000FF", null, "slot2")),
            external = ExternalSpool("PETG", null, null), enableBox = 1, valueT0 = "slot1",
        )
        assertEquals("PLA", FilamentNow.live(box)!!.type)
        assertEquals("TPU", FilamentNow.live(box, BoxChoice.Slot("slot2", "Slot 2"))!!.type)
        assertEquals("PETG", FilamentNow.live(box, BoxChoice.External)!!.type)
    }

    @Test fun lastFilamentRoundTripsAndDropsGarbage() {
        val map = mapOf("p-1" to LastFilament("PLA", "#a1b2c3"), "bad;id" to LastFilament("PLA", null), "p-2" to LastFilament(null, null))
        val decoded = LastFilamentCodec.decode(LastFilamentCodec.encode(map))
        assertEquals(mapOf("p-1" to LastFilament("PLA", "#A1B2C3")), decoded)
        assertEquals(emptyMap<String, LastFilament>(), LastFilamentCodec.decode("x=;y~;=PLA~FFFFFF"))
        assertEquals(LastFilament(null, "#FFFFFF"), LastFilamentCodec.decode("p=~ffffff")["p"])
    }

    @Test fun spoolPriceParsesBrazilianInput() {
        assertEquals(120.5, SpoolPrice.parse("120,50")!!, 1e-9)
        assertEquals(1234.5, SpoolPrice.parse("R$ 1.234,50")!!, 1e-9)
        assertEquals(99.9, SpoolPrice.parse("99.9")!!, 1e-9)
        assertNull(SpoolPrice.parse("abc"))
        assertNull(SpoolPrice.parse("-5"))
        assertNull(SpoolPrice.parse("20000"))
        assertEquals(2.4, SpoolPrice.cost(20.0, 120.0), 1e-9)
        val br = Locale.forLanguageTag("pt-BR")
        assertEquals("R$ 120,00/kg", SpoolPrice.perKg(120.0, br))
        assertEquals("R$ 0,12 por grama", SpoolPrice.perGram(120.0, br))
    }

    @Test fun timelapseFramesFollowEveryLayerChangeOnce() {
        val f = File.createTempFile("lapse", ".gcode").apply { deleteOnExit() }
        f.writeText("G28\n;LAYER_CHANGE\nG1 Z0.2\n;LAYER_CHANGE\nG1 Z0.4\n")
        assertTrue(TimelapseFrames.ensure(f))
        assertEquals("G28\n;LAYER_CHANGE\nTIMELAPSE_TAKE_FRAME\nG1 Z0.2\n;LAYER_CHANGE\nTIMELAPSE_TAKE_FRAME\nG1 Z0.4\n", f.readText())
        assertFalse("não duplica", TimelapseFrames.ensure(f))
        val plain = File.createTempFile("plain", ".gcode").apply { deleteOnExit(); writeText("G28\nG1 X1\n") }
        assertFalse(TimelapseFrames.ensure(plain))
        assertEquals("G28\nG1 X1\n", plain.readText())
    }
}
