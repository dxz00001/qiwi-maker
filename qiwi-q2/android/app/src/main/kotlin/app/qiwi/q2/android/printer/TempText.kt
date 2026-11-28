package app.qiwi.q2.android.printer

import app.qiwi.q2.model.AppText

import app.qiwi.q2.android.util.Formatters
import app.qiwi.q2.android.util.PtText
import app.qiwi.q2.model.Temperature

/** Textos dos tiles de temperatura: "–" quando o sensor não existe (puro, testado). */
object TempText {
    fun current(t: Temperature?): String = t?.let { Formatters.celsius(it.current) } ?: "–"

    fun target(t: Temperature?, feminine: Boolean = false): String = when {
        t == null -> AppText.get("sem sensor")
        t.target > 0 -> "alvo ${Formatters.celsius(t.target)}"
        else -> PtText.off(feminine)
    }
}
