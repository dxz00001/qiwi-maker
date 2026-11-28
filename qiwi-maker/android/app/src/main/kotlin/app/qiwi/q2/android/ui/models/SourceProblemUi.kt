package app.qiwi.q2.android.ui.models

import androidx.core.net.toUri
import app.qiwi.q2.model.AppText

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.DocumentsContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.feed.FailureKind
import app.qiwi.q2.android.catalog.feed.LoginChoice
import app.qiwi.q2.android.catalog.feed.LoginPref
import app.qiwi.q2.android.catalog.feed.SourceAction
import app.qiwi.q2.android.catalog.feed.SourceHealth
import app.qiwi.q2.android.catalog.feed.SourceHealthRules
import app.qiwi.q2.android.ui.components.Pill
import app.qiwi.q2.android.ui.components.PillTone
import app.qiwi.q2.android.ui.components.PrimaryButton
import app.qiwi.q2.android.ui.components.QiwiCard
import app.qiwi.q2.android.ui.components.SecondaryButton
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiTheme

/** Uma fonte com problema, em palavras curtas e verdadeiras (nunca um cartão gigante). */
data class SourceNotice(val source: CatalogSource, val health: SourceHealth, val kind: FailureKind?) {
    val text: String get() = SourceHealthRules.text(source, health, kind)
}

object SourceNotices {
    /** Só as fontes pedidas, ligadas e com falha; as que dão certo ou estão carregando não aparecem. */
    fun of(sources: List<CatalogSource>, feeds: Map<CatalogSource, SourceFeedState>, offline: Boolean): List<SourceNotice> =
        sources.mapNotNull { s ->
            val f = feeds[s] ?: return@mapNotNull null
            val kind = f.error ?: return@mapNotNull null
            SourceNotice(s, SourceHealthRules.health(kind, f.errorMessage, f.loading, offline), kind)
        }
}

@Composable
fun SourceNoticeChips(notices: List<SourceNotice>, onTap: (SourceNotice) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 4.dp), modifier = Modifier.testTag("source_notices")) {
        items(notices, key = { "pb-" + it.source.id }) { n ->
            Pill(
                n.text + " ›",
                icon = Icons.Rounded.Warning,
                tone = if (n.health == SourceHealth.OFFLINE || n.health == SourceHealth.ERROR) PillTone.NEUTRAL else PillTone.WARNING,
                onClick = { onTap(n) },
                modifier = Modifier.semantics { contentDescription = n.text }.testTag("source_notice_${n.source.id}"),
            )
        }
    }
}

/** Ações da fonte com problema: entrar aqui · abrir no meu navegador · tentar de novo · ocultar por hoje. */
@Composable
fun SourceActionsDialog(notice: SourceNotice, loginPref: LoginPref, onAction: (SourceAction) -> Unit, onDismiss: () -> Unit) {
    val actions = SourceHealthRules.actions(notice.health, loginPref)
    val c = QiwiTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(notice.text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(explain(notice), style = MaterialTheme.typography.bodyMedium)
                if (SourceAction.OPEN_BROWSER in actions) Text(LoginChoice.BROWSER_NOTE, style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                actions.forEachIndexed { i, a ->
                    val m = Modifier.fillMaxWidth().testTag("source_action_${a.name}")
                    if (i == 0) PrimaryButton(a.label, { onAction(a) }, m) else SecondaryButton(a.label, { onAction(a) }, m)
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(AppText.get("Fechar")) } },
    )
}

private fun explain(n: SourceNotice): String = when (n.health) {
    SourceHealth.LOGIN -> AppText.get("O site pediu login para mostrar os modelos.")
    SourceHealth.VERIFY -> AppText.get("O site mostrou uma verificação anti-robô. O app não tenta passar por ela: você resolve e continuamos.")
    SourceHealth.COOKIES -> AppText.get("O aviso de cookies do site está cobrindo a página.")
    SourceHealth.OFFLINE -> AppText.get("Sem internet agora. Os outros sites continuam.")
    SourceHealth.ERROR -> when (n.kind) {
        FailureKind.PARSE, FailureKind.EMPTY -> AppText.get("A página mudou e o app não conseguiu ler os modelos. Os outros sites continuam.")
        FailureKind.TIMEOUT -> AppText.get("O site demorou demais. Os outros sites continuam.")
        else -> AppText.get("O site não respondeu. Os outros sites continuam.")
    }
    else -> ""
}

/** Abre uma página (https) no NAVEGADOR PADRÃO do celular, onde o dono já está logado. */
object PhoneBrowser {
    fun open(context: Context, url: String): Boolean {
        val uri = url.toUri()
        if (uri.scheme != "https") return false
        return try {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (e: ActivityNotFoundException) { false }
    }
}

/** Seletor do sistema já aberto em Downloads, só com os tipos que o app importa. */
class DownloadsPicker : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).apply {
            runCatching { putExtra(DocumentsContract.EXTRA_INITIAL_URI, "content://com.android.externalstorage.documents/document/primary%3ADownload".toUri()) }
        }
}

/** "Baixou o arquivo no navegador? Escolher o arquivo baixado." (aparece ao voltar ao app). */
@Composable
fun DownloadedFileCard(onPick: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    QiwiCard(raised = true, modifier = modifier.fillMaxWidth().testTag("downloaded_file_card")) {
        Text(AppText.get("Baixou o arquivo no navegador?"), style = MaterialTheme.typography.titleMedium)
        Text(AppText.get("Escolha o arquivo baixado para preparar e imprimir na Q2."), style = MaterialTheme.typography.bodySmall, color = QiwiTheme.colors.textSecondary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            PrimaryButton(AppText.get("Escolher o arquivo baixado"), onPick, Modifier.weight(1f).testTag("downloaded_file_pick"))
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = MinTouchTarget)) { Text(AppText.get("Agora não"), color = QiwiTheme.colors.textSecondary) }
        }
    }
}
