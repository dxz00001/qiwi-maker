package app.qiwi.q2.android.printer

import app.qiwi.q2.android.data.settings.LastFilament
import app.qiwi.q2.model.AppText
import java.util.Locale

/**
 * O filamento que está na impressora, como os apps oficiais mostram ("Match My Filament"):
 * a leitura ao vivo da Q2; com ela desligada, o último lido; sem nada, o carretel cadastrado.
 * Puro, testado.
 */
data class FilamentNow(
    val label: String,
    val type: String?,
    val colorHex: String?,
    val vendor: String?,
    val source: Source,
) {
    enum class Source { LIVE, LAST_KNOWN, SPOOL }

    val sourceText: String
        get() = when (source) {
            Source.LIVE -> AppText.get("lido da impressora agora")
            Source.LAST_KNOWN -> AppText.get("último lido (impressora desligada)")
            Source.SPOOL -> AppText.get("carretel cadastrado no app")
        }

    companion object {
        /** O que a Q2 informa agora: slot em uso do Box ou a bobina externa. null = nada informado. */
        fun live(box: BoxState?, choice: BoxChoice? = null): FilamentNow? {
            if (box == null) return null
            val slot = when (choice) {
                is BoxChoice.Slot -> box.slots.firstOrNull { it.klipperName == choice.klipperName }
                BoxChoice.External -> null
                null -> box.current
            }
            if (slot != null && (slot.type != null || slot.colorHex != null)) {
                return FilamentNow(slot.label(box.multiBox), slot.type, slot.colorHex, slot.vendor, Source.LIVE)
            }
            val ext = box.external ?: return null
            return FilamentNow(AppText.get("Bobina externa"), ext.type, ext.colorHex, ext.vendor, Source.LIVE)
        }

        /** Ao vivo → último lido → carretel associado (tipo/cor). */
        fun resolve(
            box: BoxState?,
            choice: BoxChoice?,
            lastKnown: LastFilament?,
            spoolMaterial: String?,
            spoolColorHex: String?,
        ): FilamentNow? =
            live(box, choice)
                ?: lastKnown?.takeIf { it.type != null || it.colorHex != null }
                    ?.let { FilamentNow(AppText.get("Bobina externa"), it.type, it.colorHex, null, Source.LAST_KNOWN) }
                ?: spoolMaterial?.takeIf { it.isNotBlank() }
                    ?.let { FilamentNow(AppText.get("Bobina externa"), it, spoolColorHex, null, Source.SPOOL) }
    }
}

/** Preço do carretel: texto e custo por grama (puro, testado). */
object SpoolPrice {
    /** Sugestões rápidas de preço por kg (R$), comuns para PLA/PETG no Brasil. */
    val QUICK = listOf(80.0, 100.0, 120.0, 150.0)

    /** "120,50" / "120.5" / "R$ 120" → 120.5; inválido ou fora de 0..10 000 → null. */
    fun parse(text: String): Double? {
        val clean = text.replace("R$", "").replace(" ", "").trim()
        if (clean.isEmpty()) return null
        val normalized = if (',' in clean) clean.replace(".", "").replace(',', '.') else clean
        return normalized.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 && it <= 10_000 }
    }

    fun perKg(price: Double, locale: Locale = AppText.locale()): String = String.format(locale, "R$ %.2f/kg", price)

    fun perGram(price: Double, locale: Locale = AppText.locale()): String = String.format(locale, "R$ %.2f por grama", price / 1000.0)

    /** Custo de [grams] g com o preço [pricePerKg]. */
    fun cost(grams: Double, pricePerKg: Double): Double = grams * pricePerKg / 1000.0
}
