package app.qiwi.q2.android.printer

import app.qiwi.q2.model.AppText

import app.qiwi.q2.model.PrinterSnapshot

/** Tempo restante ESTIMADO a partir do progresso informado pelo firmware (puro, testado). */
object PrintTimes {
    fun remainingSec(s: PrinterSnapshot): Long? {
        val p = s.progress ?: return null
        val elapsed = s.printDurationSec ?: return null
        if (p <= 0.01 || p >= 1.0 || elapsed <= 0) return null
        return (elapsed * (1 - p) / p).toLong()
    }

    /** "termina às 14:37" (hora local; amanhã quando passa da meia-noite). */
    fun finishLabel(nowMillis: Long, remainingSec: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String {
        val now = java.time.Instant.ofEpochMilli(nowMillis).atZone(zone)
        val end = now.plusSeconds(remainingSec)
        val hhmm = String.format(AppText.locale(), "%02d:%02d", end.hour, end.minute)
        val days = java.time.temporal.ChronoUnit.DAYS.between(now.toLocalDate(), end.toLocalDate())
        return when (days) {
            0L -> AppText.get("termina às {0}", hhmm)
            1L -> AppText.get("termina amanhã às {0}", hhmm)
            else -> AppText.get("termina em {0} dias, às {1}", days, hhmm)
        }
    }
}
