package app.qiwi.q2.android.data.settings

/** Tipo e cor ("#RRGGBB") que a impressora informou por último. */
data class LastFilament(val type: String?, val colorHex: String?)

/** "printerId=TIPO~RRGGBB;..." (puro, testado). Entradas inválidas são ignoradas. */
object LastFilamentCodec {
    private val SAFE_ID = Regex("[A-Za-z0-9-]{1,64}")
    private val SAFE_TYPE = Regex("[A-Za-z0-9+ -]{1,16}")
    private val HEX = Regex("[0-9A-Fa-f]{6}")

    fun encode(map: Map<String, LastFilament>): String = map.entries.filter { SAFE_ID.matches(it.key) }.sortedBy { it.key }
        .mapNotNull { (k, v) ->
            val type = v.type?.trim()?.takeIf { SAFE_TYPE.matches(it) }.orEmpty()
            val hex = v.colorHex?.removePrefix("#")?.takeIf { HEX.matches(it) }?.uppercase().orEmpty()
            if (type.isEmpty() && hex.isEmpty()) null else "$k=$type~$hex"
        }.joinToString(";")

    fun decode(raw: String?): Map<String, LastFilament> = raw.orEmpty().split(';').mapNotNull { part ->
        val k = part.substringBefore('=', "")
        val v = part.substringAfter('=', "")
        if (!SAFE_ID.matches(k) || '~' !in v) return@mapNotNull null
        val type = v.substringBefore('~').takeIf { SAFE_TYPE.matches(it) }
        val hex = v.substringAfter('~').takeIf { HEX.matches(it) }?.let { "#" + it.uppercase() }
        if (type == null && hex == null) null else k to LastFilament(type, hex)
    }.toMap()
}
