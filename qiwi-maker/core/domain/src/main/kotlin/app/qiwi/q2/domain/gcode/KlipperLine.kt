package app.qiwi.q2.domain.gcode

/**
 * Réplica do parser de linha do Klipper (fork QIDI_Q2 V1.1.1, klippy/gcode.py
 * `_process_commands` + `_get_extended_params`), para que o pré-voo leia o arquivo
 * exatamente como a impressora vai ler — inclusive `N12 G1X10`, `G1 X 300` e `TARGET="400"`.
 */
data class KlipperLine(val command: String, val params: Map<String, String>) {
    companion object {
        private val ARGS = Regex("([A-Z_]+|[A-Z*/])")
        private val EXTENDED = Regex("""^\s*(?:N[0-9]+\s*)?([a-zA-Z_][a-zA-Z0-9_]+)(?:\s+|$)([^#*;]*?)\s*(?:[#*;].*)?$""")
        private val CLASSIC = Regex("^[GMT][0-9.]+$")

        /** null para linha vazia/só comentário. command vazio = linha malformada. */
        fun parse(line: String): KlipperLine? {
            var l = line.trim()
            val c = l.indexOf(';')
            if (c >= 0) l = l.substring(0, c)
            if (l.isBlank()) return null
            val parts = splitKeepingDelimiters(l.uppercase())
            val cmd = when {
                parts.size >= 3 && parts[1] != "N" -> parts[1] + parts[2].trim()
                parts.size >= 5 && parts[1] == "N" -> parts[3] + parts[4].trim()
                else -> ""
            }
            if (cmd.isEmpty()) return KlipperLine("", emptyMap())
            // Comandos "clássicos" (G1, M104, T0) usam o dicionário letra→valor do Klipper.
            if (CLASSIC.matches(cmd)) {
                val params = HashMap<String, String>()
                var i = 1
                while (i + 1 < parts.size) { params[parts[i]] = parts[i + 1].trim(); i += 2 }
                return KlipperLine(cmd, params)
            }
            // Comandos estendidos (PRINT_START, SET_HEATER_TEMPERATURE): CHAVE=valor com regras de shlex.
            val m = EXTENDED.matchEntire(line.trim()) ?: return KlipperLine(cmd, emptyMap())
            val extCmd = m.groupValues[1].uppercase()
            val params = HashMap<String, String>()
            for (tok in shlexSplit(m.groupValues[2]) ?: return KlipperLine(extCmd, mapOf("__MALFORMED__" to ""))) {
                val eq = tok.indexOf('=')
                if (eq <= 0) return KlipperLine(extCmd, mapOf("__MALFORMED__" to tok))
                params[tok.substring(0, eq).uppercase()] = tok.substring(eq + 1)
            }
            return KlipperLine(extCmd, params)
        }

        /** Equivalente a `re.split` com grupo de captura: alterna texto/delimitador, começando por texto. */
        internal fun splitKeepingDelimiters(s: String): List<String> {
            val out = ArrayList<String>()
            var last = 0
            for (m in ARGS.findAll(s)) {
                out += s.substring(last, m.range.first)
                out += m.value
                last = m.range.last + 1
            }
            out += s.substring(last)
            return out
        }

        /** shlex.split (modo POSIX) simplificado: aspas simples/duplas e escape com barra. null se malformado. */
        internal fun shlexSplit(s: String): List<String>? {
            val out = ArrayList<String>()
            val cur = StringBuilder()
            var inToken = false
            var quote: Char? = null
            var i = 0
            while (i < s.length) {
                val ch = s[i]
                when {
                    quote == '\'' -> if (ch == '\'') quote = null else cur.append(ch)
                    quote == '"' -> when {
                        ch == '"' -> quote = null
                        ch == '\\' && i + 1 < s.length && s[i + 1] in "\"\\$`\n" -> { cur.append(s[i + 1]); i++ }
                        else -> cur.append(ch)
                    }
                    ch.isWhitespace() -> if (inToken) { out += cur.toString(); cur.setLength(0); inToken = false }
                    ch == '\'' || ch == '"' -> { quote = ch; inToken = true }
                    ch == '\\' -> { if (i + 1 >= s.length) return null; cur.append(s[i + 1]); i++; inToken = true }
                    else -> { cur.append(ch); inToken = true }
                }
                i++
            }
            if (quote != null) return null
            if (inToken) out += cur.toString()
            return out
        }
    }
}
