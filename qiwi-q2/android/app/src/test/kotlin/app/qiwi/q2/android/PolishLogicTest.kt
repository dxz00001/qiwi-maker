package app.qiwi.q2.android

import app.qiwi.q2.android.data.db.ModelEntity
import app.qiwi.q2.android.library.FeedMode
import app.qiwi.q2.android.library.FeedRules
import app.qiwi.q2.android.library.LibraryFilter
import app.qiwi.q2.android.library.ModelMapper
import app.qiwi.q2.android.library.NoticeRules
import app.qiwi.q2.android.library.UserNotice
import app.qiwi.q2.android.printer.CameraErrors
import app.qiwi.q2.android.printer.CameraFormatException
import app.qiwi.q2.android.printer.CameraHttpException
import app.qiwi.q2.android.printer.CameraTooLargeException
import app.qiwi.q2.android.printer.TempText
import app.qiwi.q2.android.util.Formatters
import app.qiwi.q2.android.util.PtText
import app.qiwi.q2.model.PrinterState
import app.qiwi.q2.model.Temperature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class PolishLogicTest {

    @Test
    fun cameraErrorsAreFriendlyPtBrByKind() {
        val refused = ConnectException("Failed to connect to /10.0.2.2:80")
        assertEquals(CameraErrors.Kind.REFUSED, CameraErrors.classify(refused))
        assertEquals(CameraErrors.Kind.REFUSED, CameraErrors.classify(ConnectException("Failed to connect").apply { initCause(ConnectException("connect failed: ECONNREFUSED (Connection refused)")) }))
        assertEquals(CameraErrors.Kind.NO_NETWORK, CameraErrors.classify(ConnectException("Failed to connect to /192.168.1.9:80").apply { initCause(IOException("connect failed: ENETUNREACH (Network is unreachable)")) }))
        assertEquals(CameraErrors.Kind.NO_NETWORK, CameraErrors.classify(UnknownHostException("q2.local")))
        assertEquals(CameraErrors.Kind.TIMEOUT, CameraErrors.classify(SocketTimeoutException("timeout")))
        assertEquals(CameraErrors.Kind.TIMEOUT, CameraErrors.classify(IOException("connect timed out")))
        assertEquals(CameraErrors.Kind.INVALID_FORMAT, CameraErrors.classify(CameraFormatException("imagem inválida (não é JPEG/PNG)")))
        assertEquals(CameraErrors.Kind.AUTH, CameraErrors.classify(CameraHttpException(401)))
        assertEquals(CameraErrors.Kind.NOT_FOUND, CameraErrors.classify(CameraHttpException(404)))
        assertEquals(CameraErrors.Kind.HTTP_ERROR, CameraErrors.classify(IOException("Câmera respondeu 503")))
        assertEquals(CameraErrors.Kind.TOO_LARGE, CameraErrors.classify(CameraTooLargeException("x")))
        assertEquals(CameraErrors.Kind.TOO_LARGE, CameraErrors.classify(IOException("imagem maior que 8 MB")))
        assertEquals(CameraErrors.Kind.UNKNOWN, CameraErrors.classify(IllegalStateException("boom")))

        // Na tela: frase pt-BR, sem o texto cru em inglês; o detalhe técnico fica para o Diagnóstico.
        val shown = CameraErrors.friendly(refused)
        assertFalse(shown.contains("Failed") || shown.contains("10.0.2.2"))
        val detail = CameraErrors.technicalDetail(IOException("GET http://10.0.0.5/snap?token=abc failed"))
        assertTrue(detail.startsWith("IOException: "))
        assertFalse(detail.contains("token"))
    }

    @Test
    fun genderAndNumberAgreement() {
        assertEquals("desligada", TempText.target(Temperature(25.0, 0.0), feminine = true))
        assertEquals("desligado", TempText.target(Temperature(25.0, 0.0)))
        assertEquals("28 °C (desligada)", Formatters.temperature(Temperature(27.9, 0.0), feminine = true))
        assertEquals("1 rolo", PtText.count(1, "rolo", "rolos"))
        assertEquals("0 rolos", PtText.count(0, "rolo", "rolos"))
        assertEquals("3 placas", PtText.count(3, "placa", "placas"))
        assertEquals("Desconhecida", PtText.printerState(PrinterState.UNKNOWN))
        assertEquals("Imprimindo", PtText.printerState(PrinterState.PRINTING))
    }

    private fun model(id: String, accessed: Long, path: String?) = ModelMapper.toDomain(
        ModelEntity(id, "Modelo $id", "LOCAL", null, null, null, null, null, if (path == null) "LINK_ONLY" else "STL", path, "sha$id", 10, null, false, "", 1, accessed),
    )

    @Test
    fun forYouShelfNeverRepeatsGridItems() {
        val a = model("a", 30, "/a")
        val b = model("b", 20, null) // só link: fica fora de "Continuar"
        val c = model("c", 10, "/c")
        val all = listOf(a, b, c)
        val feed = FeedRules.apply(FeedMode.FOR_YOU, all, emptySet())
        val layout = FeedRules.forYouLayout(feed, LibraryFilter.sections(all, emptySet(), true).recent, maxShelf = 1)
        assertEquals(listOf("a"), layout.shelf.map { it.id })
        assertTrue(layout.grid.none { g -> layout.shelf.any { it.id == g.id } })
        assertEquals(setOf("b", "c"), layout.grid.map { it.id }.toSet())
        // Tudo na prateleira deixaria a grade vazia: então não há prateleira.
        val only = FeedRules.forYouLayout(listOf(a), listOf(a))
        assertTrue(only.shelf.isEmpty())
        assertEquals(listOf("a"), only.grid.map { it.id })
        // Sem itens com arquivo: sem prateleira.
        assertTrue(FeedRules.forYouLayout(listOf(b), listOf(b)).shelf.isEmpty())
    }

    @Test
    fun noticesAutoDismissAndExpire() {
        val short = UserNotice(1, "Link salvo na biblioteca.", isError = false, createdAtMillis = 1_000)
        val err = UserNotice(2, "Falhou.", isError = true, createdAtMillis = 1_000)
        assertEquals(NoticeRules.SHORT_MS, NoticeRules.visibleMillis(short))
        assertEquals(NoticeRules.LONG_MS, NoticeRules.visibleMillis(err))
        assertFalse(NoticeRules.isStale(short, 5_000))
        assertTrue(NoticeRules.isStale(short, 1_000 + NoticeRules.MAX_AGE_MS + 1))
    }
}
