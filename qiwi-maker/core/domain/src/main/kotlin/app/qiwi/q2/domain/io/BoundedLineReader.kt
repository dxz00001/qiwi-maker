package app.qiwi.q2.domain.io

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * Leitor de linhas com limite de bytes por linha. Nunca materializa uma linha maior que
 * [maxLineBytes] (arquivo sem quebra de linha não causa OutOfMemoryError).
 */
class BoundedLineReader(input: InputStream, private val maxLineBytes: Int) {
    private val inp = if (input is BufferedInputStream) input else BufferedInputStream(input, 64 * 1024)
    private val buf = ByteArrayOutputStream(256)

    sealed class Line {
        data class Text(val value: String) : Line()
        /** Linha excedeu o limite; o restante dela foi descartado sem guardar em memória. */
        data object TooLong : Line()
    }

    /** Próxima linha, ou null no fim do arquivo. */
    fun next(): Line? {
        buf.reset()
        var tooLong = false
        var sawAny = false
        while (true) {
            val b = inp.read()
            if (b < 0) break
            sawAny = true
            if (b == '\n'.code) return finish(tooLong)
            if (tooLong) continue
            if (buf.size() >= maxLineBytes) { tooLong = true; continue }
            buf.write(b)
        }
        return if (!sawAny) null else finish(tooLong)
    }

    private fun finish(tooLong: Boolean): Line =
        if (tooLong) Line.TooLong else Line.Text(buf.toString(Charsets.UTF_8.name()).trimEnd('\r'))
}
