package app.qiwi.q2.android.util

import app.qiwi.q2.model.AppText

import app.qiwi.q2.model.Temperature
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToLong

/** Formatação pt-BR de unidades (mm, °C, g, h:min). Funções puras, testadas em FormattersTest. */
object Formatters {
    val locale: Locale get() = AppText.locale()
    @Deprecated("Use locale") val PT_BR: Locale get() = locale

    /** "215 °C" — sem casas decimais, como na tela da impressora. */
    fun celsius(value: Double): String = "${value.roundToLong()} °C"

    /**
     * "212 °C → 215 °C" quando há alvo; "28 °C (desligado)" quando o alvo é 0.
     * Retorna null quando o sensor não existe — a UI então NÃO mostra a linha (nunca zero falso).
     */
    fun temperature(t: Temperature?, feminine: Boolean = false): String? {
        if (t == null) return null
        return if (t.target > 0.0) "${celsius(t.current)} → ${celsius(t.target)}"
        else "${celsius(t.current)} (${PtText.off(feminine)})"
    }

    /** "1 h 05 min", "12 min", "45 s". Null/negativo → null. */
    fun duration(seconds: Long?): String? {
        if (seconds == null || seconds < 0) return null
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return when {
            h > 0 -> "$h h ${m.toString().padStart(2, '0')} min"
            m > 0 -> "$m min"
            else -> "$s s"
        }
    }

    fun duration(seconds: Double?): String? = seconds?.let { duration(it.roundToLong()) }

    /** "850 B", "1,2 KB", "34,5 MB", "1,10 GB". */
    fun bytes(n: Long?): String? {
        if (n == null || n < 0) return null
        return when {
            n < 1024 -> "$n B"
            n < 1024L * 1024 -> String.format(locale, "%.1f KB", n / 1024.0)
            n < 1024L * 1024 * 1024 -> String.format(locale, "%.1f MB", n / (1024.0 * 1024))
            else -> String.format(locale, "%.2f GB", n / (1024.0 * 1024 * 1024))
        }
    }

    /** "123,4 mm". */
    fun mm(value: Double): String = String.format(locale, "%.1f mm", value)

    /** "120,0 × 80,5 × 30,0 mm". */
    fun dimensions(x: Double, y: Double, z: Double): String =
        String.format(locale, "%.1f × %.1f × %.1f mm", x, y, z)

    /** 0.0–1.0 → "42%". */
    fun percent(fraction: Double?): String? {
        if (fraction == null || fraction.isNaN()) return null
        return "${(fraction.coerceIn(0.0, 1.0) * 100).roundToLong()}%"
    }

    private val DATE_TIME: DateTimeFormatter get() = if (locale.language == "pt")
        DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm", locale)
        else DateTimeFormatter.ofLocalizedDateTime(java.time.format.FormatStyle.SHORT).withLocale(locale)

    fun dateTime(epochMillis: Long?, zone: ZoneId = ZoneId.systemDefault()): String? =
        epochMillis?.let { DATE_TIME.format(Instant.ofEpochMilli(it).atZone(zone)) }

    fun dateTimeFromEpochSec(epochSec: Double?, zone: ZoneId = ZoneId.systemDefault()): String? =
        epochSec?.let { dateTime((it * 1000).roundToLong(), zone) }

    /** "0,4 mm" para bicos. */
    fun nozzle(mm: Double): String = String.format(locale, "%.1f mm", mm)
}
