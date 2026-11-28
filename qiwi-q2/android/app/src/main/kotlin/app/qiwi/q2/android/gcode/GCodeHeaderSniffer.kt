package app.qiwi.q2.android.gcode

import app.qiwi.q2.domain.gcode.GCodePreflight
import app.qiwi.q2.domain.gcode.GCodeProvenance
import app.qiwi.q2.domain.gcode.RemoteFileName
import java.io.InputStream

/** Gerador declarado no cabeçalho do G-code. */
data class GCodeGenerator(val engineId: String, val version: String?)

/**
 * Procura o slicer gerador nas primeiras [MAX_LINES] linhas de comentário.
 * Proveniência confiável exige gerador QIDIStudio/OrcaSlicer E confirmação explícita do usuário.
 */
object GCodeHeaderSniffer {
    const val MAX_LINES = 200
    const val UNKNOWN_ENGINE = "desconhecido"

    private val PATTERN = Regex("""(QIDI\s?Studio|OrcaSlicer|Orca\s?Slicer)[\s:vV-]*([0-9]+(?:\.[0-9]+)*)?""", RegexOption.IGNORE_CASE)

    fun detect(lines: Sequence<String>): GCodeGenerator? {
        for (line in lines.take(MAX_LINES)) {
            val t = line.trim()
            if (!t.startsWith(";")) continue
            val m = PATTERN.find(t) ?: continue
            val name = m.groupValues[1].replace(" ", "")
            val id = if (name.startsWith("qidi", ignoreCase = true)) "QIDIStudio" else "OrcaSlicer"
            return GCodeGenerator(id, m.groupValues[2].ifEmpty { null })
        }
        return null
    }

    fun detect(input: InputStream): GCodeGenerator? =
        input.bufferedReader(Charsets.UTF_8).useLines { detect(it) }

    fun provenance(generator: GCodeGenerator?, userConfirmedQ2Profile: Boolean): GCodeProvenance =
        GCodeProvenance(
            engineId = generator?.engineId ?: UNKNOWN_ENGINE,
            engineVersion = generator?.version,
            trustedEngine = generator != null && userConfirmedQ2Profile,
        )
}

/**
 * Nomes remotos compatíveis com GCodePreflight.verify. Delega a [RemoteFileName] (core/domain),
 * que translitera acentos, troca o resto por "_", corta com sufixo de hash e garante ".gcode".
 */
object RemoteFileNames {
    fun sanitize(displayName: String, fallbackSuffix: String = "arquivo"): String =
        RemoteFileName.of(displayName, fallback = "qiwi_$fallbackSuffix")

    fun isSafe(name: String): Boolean = GCodePreflight.SAFE_NAME.matches(name)
}
