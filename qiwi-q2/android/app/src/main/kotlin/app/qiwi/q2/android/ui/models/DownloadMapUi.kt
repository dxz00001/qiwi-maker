package app.qiwi.q2.android.ui.models

import app.qiwi.q2.model.AppText

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Column

/**
 * Prévia do "mapa de download" (JSON já limpo por [app.qiwi.q2.android.catalog.feed.DownloadMap]): o usuário vê
 * TUDO o que será copiado e só então copia.
 */
@Composable
fun DownloadMapDialog(text: String, onCopied: () -> Unit, onDismiss: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(AppText.get("Mapa de download")) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(
                    AppText.get("Só a estrutura da página (botões, nomes de campos e caminhos de API). Sem cookies, senhas, e-mails ou nomes. Confira abaixo o que será copiado:"),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(text, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
            }
        },
        confirmButton = {
            TextButton(onClick = { clipboard.setText(AnnotatedString(text)); onCopied() }) { Text(AppText.get("Copiar")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(AppText.get("Cancelar")) } },
    )
}
