package app.qiwi.q2.android.printer

import app.qiwi.q2.model.AppText

import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** Resposta HTTP diferente de 200 da câmera. */
class CameraHttpException(val code: Int) : IOException("HTTP $code")

/** Conteúdo que não é JPEG/PNG decodificável. */
class CameraFormatException(message: String) : IOException(message)

/** Imagem acima do limite de bytes ou de memória. */
class CameraTooLargeException(message: String) : IOException(message)

/**
 * Traduz falhas da câmera em frases curtas pt-BR para a tela. O detalhe técnico (classe,
 * mensagem crua) vai só para o Diagnóstico, via [technicalDetail].
 */
object CameraErrors {
    enum class Kind(private val messageSource: String) {
        NO_NETWORK("sem conexão com a câmera na rede"),
        REFUSED("a câmera recusou a conexão"),
        TIMEOUT("tempo esgotado esperando a câmera"),
        INVALID_FORMAT("a câmera enviou um formato de imagem inválido"),
        AUTH("a câmera pediu autenticação"),
        NOT_FOUND("câmera não encontrada neste endereço"),
        HTTP_ERROR("a câmera respondeu com erro"),
        TOO_LARGE("imagem da câmera grande demais"),
        TLS("falha na conexão segura com a câmera"),
        UNKNOWN("a câmera não respondeu"),
    ;
    val message: String get() = AppText.get(messageSource)
}

    private val UNREACHABLE = Regex("ENETUNREACH|EHOSTUNREACH|No route to host|Network is unreachable|ENONET", RegexOption.IGNORE_CASE)
    private val REFUSED_TEXT = Regex("ECONNREFUSED|Connection refused", RegexOption.IGNORE_CASE)
    private val TIMEOUT_TEXT = Regex("timed? ?out|ETIMEDOUT", RegexOption.IGNORE_CASE)
    private val TOO_LARGE_TEXT = Regex("""maior que \d+ MB""")
    private val HTTP_CODE = Regex("""(?:HTTP|respondeu)\s+(\d{3})""")

    fun classify(t: Throwable): Kind {
        if (t is OutOfMemoryError) return Kind.TOO_LARGE
        val chain = generateSequence(t) { it.cause }.take(6).toList()
        val text = chain.joinToString(" | ") { AppText.original(it.message.orEmpty()) }
        chain.forEach { e ->
            when (e) {
                is CameraHttpException -> return httpKind(e.code)
                is CameraFormatException -> return Kind.INVALID_FORMAT
                is CameraTooLargeException -> return Kind.TOO_LARGE
                is UnknownHostException, is NoRouteToHostException -> return Kind.NO_NETWORK
                is SocketTimeoutException -> return Kind.TIMEOUT
                is SSLException -> return Kind.TLS
                else -> Unit
            }
        }
        if (UNREACHABLE.containsMatchIn(text)) return Kind.NO_NETWORK
        if (TOO_LARGE_TEXT.containsMatchIn(text)) return Kind.TOO_LARGE
        if (REFUSED_TEXT.containsMatchIn(text)) return Kind.REFUSED
        if (TIMEOUT_TEXT.containsMatchIn(text) || chain.any { it is InterruptedIOException }) return Kind.TIMEOUT
        HTTP_CODE.find(text)?.groupValues?.get(1)?.toIntOrNull()?.let { return httpKind(it) }
        if (chain.any { it is ConnectException }) return Kind.REFUSED
        return Kind.UNKNOWN
    }

    fun friendly(t: Throwable): String = classify(t).message

    private fun httpKind(code: Int): Kind = when (code) {
        401, 403 -> Kind.AUTH
        404 -> Kind.NOT_FOUND
        else -> Kind.HTTP_ERROR
    }

    /** "ConnectException: Failed to connect to /10.0.2.2:80" — sem parâmetros de URL. */
    fun technicalDetail(t: Throwable): String =
        generateSequence(t) { it.cause }.take(3).joinToString(" ← ") { e ->
            val msg = e.message?.let { stripQueries(it) }?.take(200)
            if (msg.isNullOrBlank()) e.javaClass.simpleName else "${e.javaClass.simpleName}: $msg"
        }

    private val QUERY = Regex("""\?[^\s"']*""")
    private fun stripQueries(s: String) = QUERY.replace(s, "")
}
