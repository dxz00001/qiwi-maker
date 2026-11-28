package app.qiwi.q2.domain.gcode

import java.security.MessageDigest
import java.text.Normalizer

/**
 * Nome do arquivo NA IMPRESSORA a partir de qualquer título (pt-BR com acentos, emoji, "|",
 * parênteses, nomes de 300 caracteres...). Sempre devolve um nome aceito por
 * [GCodePreflight.verify] (`^[A-Za-z0-9._ -]{1,120}\.gcode$`) e legível:
 *
 * - acentos e letras especiais viram ASCII (ç→c, ã→a, ß→ss, æ→ae, ø→o, ligaduras via NFKD);
 * - o que sobrar fora de `[A-Za-z0-9._ -]` vira "_" (repetições colapsadas, bordas aparadas);
 * - só extensões conhecidas são retiradas ("Vaso v1.5" continua "Vaso v1.5", mas "peca.gcode.3mf" → "peca");
 * - se algo foi perdido (troca por "_") ou o nome foi cortado, ganha o sufixo `_<6 hex>` do SHA-256
 *   do título original: dois títulos diferentes não sobrescrevem o mesmo arquivo na Q2.
 */
object RemoteFileName {
    /** Tamanho máximo da base (sem ".gcode"); bem abaixo dos 120 do regex. */
    const val MAX_BASE = 96
    private const val HASH_LEN = 6

    private val KNOWN_EXT = Regex("""(?i)\.(gcode|gco|g|bgcode|3mf|stl|obj|step|stp|zip|amf|ply)$""")
    private val MARKS = Regex("""\p{M}+""")
    private val NOT_ALLOWED = Regex("""[^A-Za-z0-9._ -]""")
    private val SPECIAL = mapOf(
        'ß' to "ss", 'ẞ' to "SS", 'æ' to "ae", 'Æ' to "AE", 'œ' to "oe", 'Œ' to "OE", 'ø' to "o", 'Ø' to "O",
        'ł' to "l", 'Ł' to "L", 'đ' to "d", 'Đ' to "D", 'ð' to "d", 'Ð' to "D", 'þ' to "th", 'Þ' to "TH",
        'ı' to "i", 'ħ' to "h", 'Ħ' to "H", 'ŧ' to "t", 'Ŧ' to "T", 'º' to "o", 'ª' to "a", '×' to "x",
        '–' to "-", '—' to "-", '‐' to "-", '‑' to "-", '−' to "-", '‘' to "", '’' to "", '\'' to "", '`' to "", '´' to "",
        '“' to "", '”' to "", '"' to "", '°' to "", ' ' to " ", '\t' to " ",
    )

    fun of(title: String, fallback: String = "qiwi_arquivo"): String {
        val original = title.trim()
        val last = original.substringAfterLast('/').substringAfterLast('\\')
        var base = last
        while (true) { val s = base.replace(KNOWN_EXT, ""); if (s == base) break; base = s.trimEnd() }

        val translit = buildString { base.forEach { append(SPECIAL[it] ?: it.toString()) } }
        val ascii = Normalizer.normalize(translit, Normalizer.Form.NFKD).replace(MARKS, "")
        val lossy = NOT_ALLOWED.containsMatchIn(ascii)
        var cleaned = ascii.replace(NOT_ALLOWED, "_")
            .replace(Regex("""\s+"""), " ")
            .replace(Regex("""\s*_[\s_]*"""), "_")
            .replace(Regex("""\.{2,}"""), ".")
            .trim(' ', '.', '_', '-')

        val needsHash = lossy || cleaned.length > MAX_BASE || cleaned.isEmpty()
        if (cleaned.isEmpty()) cleaned = fallback.replace(NOT_ALLOWED, "_").trim(' ', '.', '_', '-').ifEmpty { "qiwi" }
        if (needsHash) {
            val h = shortHash(original.ifEmpty { fallback })
            cleaned = cleaned.take(MAX_BASE - HASH_LEN - 1).trimEnd(' ', '.', '_', '-') + "_" + h
        }
        val name = "$cleaned.gcode"
        check(GCodePreflight.SAFE_NAME.matches(name)) { "RemoteFileName gerou nome inválido: $name" }
        return name
    }

    private fun shortHash(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).toHex().take(HASH_LEN)
}
