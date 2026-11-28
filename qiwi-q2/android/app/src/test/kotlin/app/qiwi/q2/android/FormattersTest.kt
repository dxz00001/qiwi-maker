package app.qiwi.q2.android

import app.qiwi.q2.android.util.Formatters
import app.qiwi.q2.model.Temperature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneOffset

class FormattersTest {

    @Test
    fun temperatureAbsentSensorIsNullNeverZero() {
        assertNull(Formatters.temperature(null))
    }

    @Test
    fun temperatureWithAndWithoutTarget() {
        assertEquals("212 °C → 215 °C", Formatters.temperature(Temperature(211.6, 215.0)))
        assertEquals("28 °C (desligado)", Formatters.temperature(Temperature(27.9, 0.0)))
    }

    @Test
    fun duration() {
        assertEquals("45 s", Formatters.duration(45L))
        assertEquals("12 min", Formatters.duration(12 * 60L + 5))
        assertEquals("1 h 05 min", Formatters.duration(3600L + 5 * 60))
        assertEquals("26 h 00 min", Formatters.duration(26 * 3600L))
        assertNull(Formatters.duration(null as Long?))
        assertNull(Formatters.duration(-1L))
        assertEquals("2 min", Formatters.duration(120.4))
    }

    @Test
    fun bytes() {
        assertEquals("850 B", Formatters.bytes(850))
        assertEquals("1,5 KB", Formatters.bytes(1536))
        assertEquals("34,5 MB", Formatters.bytes((34.5 * 1024 * 1024).toLong()))
        assertNull(Formatters.bytes(null))
    }

    @Test
    fun dimensionsAndPercent() {
        assertEquals("120,0 × 80,5 × 30,0 mm", Formatters.dimensions(120.0, 80.5, 30.0))
        assertEquals("42%", Formatters.percent(0.42))
        assertEquals("100%", Formatters.percent(1.7))
        assertNull(Formatters.percent(null))
        assertEquals("0,4 mm", Formatters.nozzle(0.4))
    }

    @Test
    fun dateTimeInFixedZone() {
        assertEquals("01/01/2026 00:00", Formatters.dateTime(1_767_225_600_000L, ZoneOffset.UTC))
        assertNull(Formatters.dateTime(null, ZoneOffset.UTC))
    }
}
