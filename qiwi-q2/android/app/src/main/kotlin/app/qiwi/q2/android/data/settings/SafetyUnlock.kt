package app.qiwi.q2.android.data.settings

/** Regras puras para destravar ações físicas (P0-01). */
object SafetyUnlock {
    /** Frase que o proprietário precisa digitar exatamente. */
    const val PHRASE = "REVISEI A IMPRESSORA"
    const val MIN_NOTE_LENGTH = 5

    fun canUnlock(phrase: String, note: String): Boolean =
        phrase.trim() == PHRASE && note.trim().length >= MIN_NOTE_LENGTH
}
