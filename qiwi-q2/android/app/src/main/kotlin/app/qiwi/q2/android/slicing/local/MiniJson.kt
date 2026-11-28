package app.qiwi.q2.android.slicing.local

/**
 * JSON mínimo (escrita e leitura) para o protocolo da ponte. Puro Kotlin, sem org.json, para que
 * a lógica seja testável na JVM. Aceita só JSON padrão (RFC 8259); profundidade limitada.
 */
internal object MiniJson {
    fun write(value: Any?): String = StringBuilder().also { append(it, value) }.toString()

    private fun append(sb: StringBuilder, v: Any?) {
        when (v) {
            null -> sb.append("null")
            is String -> quote(sb, v)
            is Boolean -> sb.append(v)
            is Int, is Long, is Short, is Byte -> sb.append(v.toString())
            is Double -> { require(v.isFinite()) { "número inválido" }; sb.append(num(v)) }
            is Float -> { require(v.isFinite()) { "número inválido" }; sb.append(num(v.toDouble())) }
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, value) in v) {
                    if (!first) sb.append(',')
                    first = false
                    quote(sb, k.toString()); sb.append(':'); append(sb, value)
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (e in v) { if (!first) sb.append(','); first = false; append(sb, e) }
                sb.append(']')
            }
            is Array<*> -> append(sb, v.asList())
            else -> quote(sb, v.toString())
        }
    }

    private fun num(d: Double): String =
        if (d == Math.rint(d) && kotlin.math.abs(d) < 1e15) d.toLong().toString() else d.toString()

    private fun quote(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) when {
            c == '"' -> sb.append("\\\"")
            c == '\\' -> sb.append("\\\\")
            c == '\n' -> sb.append("\\n")
            c == '\r' -> sb.append("\\r")
            c == '\t' -> sb.append("\\t")
            c < ' ' || c == ' ' || c == ' ' -> sb.append(String.format("\\u%04x", c.code))
            else -> sb.append(c)
        }
        sb.append('"')
    }

    /** Lê um documento JSON. Objetos viram `Map<String, Any?>`, arrays `List<Any?>`, números `Double`. */
    fun parse(text: String): Any? {
        val p = Parser(text)
        val v = p.value(0)
        p.ws()
        if (p.i != text.length) throw IllegalArgumentException("JSON com sobra na posição ${p.i}")
        return v
    }

    private class Parser(val s: String) {
        var i = 0
        fun ws() { while (i < s.length && s[i] in " \t\r\n") i++ }
        fun value(depth: Int): Any? {
            require(depth < 64) { "JSON profundo demais" }
            ws()
            require(i < s.length) { "JSON incompleto" }
            return when (val c = s[i]) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> str()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                else -> if (c == '-' || c.isDigit()) number() else throw IllegalArgumentException("JSON inválido na posição $i")
            }
        }
        fun lit(word: String, v: Any?): Any? {
            require(s.startsWith(word, i)) { "JSON inválido na posição $i" }
            i += word.length
            return v
        }
        fun number(): Double {
            val start = i
            if (s[i] == '-') i++
            while (i < s.length && (s[i].isDigit() || s[i] in ".eE+-")) i++
            return s.substring(start, i).toDoubleOrNull() ?: throw IllegalArgumentException("número inválido na posição $start")
        }
        fun str(): String {
            i++ // "
            val sb = StringBuilder()
            while (true) {
                require(i < s.length) { "texto JSON sem fim" }
                val c = s[i++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        require(i < s.length) { "escape sem fim" }
                        when (val e = s[i++]) {
                            '"' -> sb.append('"'); '\\' -> sb.append('\\'); '/' -> sb.append('/')
                            'b' -> sb.append('\b'); 'f' -> sb.append('\u000c'); 'n' -> sb.append('\n')
                            'r' -> sb.append('\r'); 't' -> sb.append('\t')
                            'u' -> {
                                require(i + 4 <= s.length) { "escape \\u incompleto" }
                                sb.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4
                            }
                            else -> throw IllegalArgumentException("escape inválido \\$e")
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }
        fun obj(depth: Int): Map<String, Any?> {
            i++
            val m = LinkedHashMap<String, Any?>()
            ws()
            if (i < s.length && s[i] == '}') { i++; return m }
            while (true) {
                ws()
                require(i < s.length && s[i] == '"') { "chave JSON esperada na posição $i" }
                val k = str()
                ws()
                require(i < s.length && s[i] == ':') { "':' esperado na posição $i" }
                i++
                m[k] = value(depth + 1)
                ws()
                require(i < s.length) { "objeto JSON sem fim" }
                when (s[i++]) { ',' -> continue; '}' -> return m; else -> throw IllegalArgumentException("',' ou '}' esperado") }
            }
        }
        fun arr(depth: Int): List<Any?> {
            i++
            val l = ArrayList<Any?>()
            ws()
            if (i < s.length && s[i] == ']') { i++; return l }
            while (true) {
                l += value(depth + 1)
                ws()
                require(i < s.length) { "array JSON sem fim" }
                when (s[i++]) { ',' -> continue; ']' -> return l; else -> throw IllegalArgumentException("',' ou ']' esperado") }
            }
        }
    }
}
