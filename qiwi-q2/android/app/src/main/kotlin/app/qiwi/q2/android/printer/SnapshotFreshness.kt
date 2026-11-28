package app.qiwi.q2.android.printer

import app.qiwi.q2.model.AppText

import app.qiwi.q2.domain.OperationPolicy
import app.qiwi.q2.model.DataOrigin
import app.qiwi.q2.model.PrinterSnapshot

/** Regras puras para rotular uma leitura única (tela Preparar): "AO VIVO" só enquanto está fresca. */
object SnapshotFreshness {
    fun isLiveNow(s: PrinterSnapshot, nowMillis: Long): Boolean =
        s.origin == DataOrigin.LIVE && nowMillis - s.receivedAtMillis < OperationPolicy.MAX_STATUS_AGE_FOR_CONTROL_MS

    /** "20 s", "4 min", "2 h". */
    fun ago(ageMillis: Long): String {
        val sec = (ageMillis / 1000).coerceAtLeast(0)
        return when {
            sec < 60 -> "$sec s"
            sec < 3600 -> "${sec / 60} min"
            else -> "${sec / 3600} h"
        }
    }

    /** Rótulo para leitura LIVE envelhecida: "Leitura de há 4 min". */
    fun staleLabel(s: PrinterSnapshot, nowMillis: Long): String = AppText.get("Leitura de há ") + ago(nowMillis - s.receivedAtMillis)
}
