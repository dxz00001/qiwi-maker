package app.qiwi.q2.android.util

import app.qiwi.q2.model.AppText

import app.qiwi.q2.model.PrinterState

/** Concordância de gênero e número nos textos de estado (puro, testado). */
object PtText {
    /** "1 rolo" / "3 rolos" / "0 rolos". */
    fun count(n: Int, one: String, many: String): String =
        AppText.quantity?.invoke(n, one, many) ?: "$n ${AppText.get(if (n == 1) one else many)}"

    /** "desligado" (bico, aquecedor) / "desligada" (mesa, câmara, luz). */
    fun off(feminine: Boolean): String = if (feminine) AppText.get("desligada") else AppText.get("desligado")

    /** Rótulo do estado concordando com "a impressora" (o enum do core usa "Desconhecido"). */
    fun printerState(state: PrinterState): String = when (state) {
        PrinterState.UNKNOWN -> AppText.get("Desconhecida")
        else -> state.label
    }
}
