package app.qiwi.q2.android.ui.prepare

import app.qiwi.q2.model.AppText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.qiwi.q2.android.slicer.SlicedSource
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.domain.PrinterError
import app.qiwi.q2.domain.gcode.PreflightReport

/**
 * Textos da falha no caminho "arquivo preparado → envio" (puro, testado). A tela mostra o motivo
 * REAL e curto; o técnico (código, linha, conteúdo, HTTP) vai para "Detalhes", copiável.
 */
object SendFailure {
    val UNTRUSTED_EXPERIMENTAL: String get() = AppText.get("Falta só confirmar: marque \"{0}\" para liberar o envio.", SlicedSource.EXPERIMENTAL_CONFIRM_LABEL)
    val UNTRUSTED_IMPORTED: String get() = AppText.get("Confirme que este G-code foi fatiado para a QIDI Q2 (QIDI Studio ou OrcaSlicer) para liberar o envio.")

    /** Motivo curto da recusa do pré-voo; null se aprovado. */
    fun reportText(report: PreflightReport?, experimental: Boolean): String? {
        if (report == null || report.passed) return null
        val codes = report.blocking.map { it.code }.toSet()
        if (codes == setOf("UNTRUSTED_ENGINE")) return if (experimental) UNTRUSTED_EXPERIMENTAL else UNTRUSTED_IMPORTED
        return report.summary() ?: AppText.get("A verificação de segurança recusou este arquivo.")
    }

    /** Detalhes técnicos copiáveis do pré-voo + arquivo. */
    fun reportDetails(report: PreflightReport?, sel: GcodeSelection?): String? {
        if (report == null || report.passed) return null
        return buildString {
            sel?.let { appendLine("arquivo=${it.displayName}; nome na Q2=${it.remoteName}") }
            append(report.details())
        }
    }

    /** Detalhes técnicos de uma falha de envio (Moonraker/rede). */
    fun uploadDetails(t: Throwable?, host: String, port: Int, remoteName: String, sha256: String): String = buildString {
        appendLine("Envio para $host:$port (POST /server/files/upload, print=false)")
        appendLine("arquivo=$remoteName; sha256=${sha256.take(16)}…")
        when (t) {
            is PrinterError.Remote -> appendLine("HTTP ${t.code}: ${t.userMessage}")
            is PrinterError -> appendLine("${t::class.simpleName}: ${t.userMessage}")
            null -> appendLine(AppText.get("sem exceção"))
            else -> appendLine("${t::class.simpleName}: ${t.message}")
        }
        t?.cause?.let { appendLine("causa: ${it::class.simpleName}: ${it.message}") }
    }.trimEnd()

    /** Primeira frase curta de um erro (o resto vai para "Detalhes"). */
    fun headline(reason: String): String {
        val first = reason.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        return if (first.length <= 140) first else first.take(137).trimEnd() + "…"
    }

    /** Há algo além da primeira frase (vale mostrar "Detalhes")? */
    fun hasMoreThanHeadline(reason: String): Boolean = headline(reason) != reason.trim()
}

/** "Detalhes" recolhível com o texto técnico selecionável e um botão "Copiar". */
@Composable
fun FailureDetails(details: String?, modifier: Modifier = Modifier) {
    if (details.isNullOrBlank()) return
    val c = QiwiTheme.colors
    var open by rememberSaveable(details) { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    Column(modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { open = !open }, modifier = Modifier.heightIn(min = MinTouchTarget).testTag("failure_details")) {
                Text(if (open) AppText.get("Ocultar detalhes") else AppText.get("Detalhes do erro"), color = c.textSecondary)
            }
            if (open) TextButton(onClick = { clipboard.setText(AnnotatedString(details)) }, modifier = Modifier.heightIn(min = MinTouchTarget)) {
                Text(AppText.get("Copiar"))
            }
        }
        if (open) SelectionContainer {
            Text(details, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = c.textSecondary)
        }
    }

}
