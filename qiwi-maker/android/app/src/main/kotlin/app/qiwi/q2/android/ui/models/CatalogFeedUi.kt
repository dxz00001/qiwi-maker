package app.qiwi.q2.android.ui.models

import app.qiwi.q2.model.AppText

import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.RemoteThumbnail
import app.qiwi.q2.android.catalog.feed.CatalogItem
import app.qiwi.q2.android.catalog.feed.FailureKind
import app.qiwi.q2.android.catalog.feed.FeedMix
import app.qiwi.q2.android.library.FeedRules
import app.qiwi.q2.android.ui.components.ImageCard
import app.qiwi.q2.android.ui.components.ImageTag
import app.qiwi.q2.android.ui.components.QiwiCard
import app.qiwi.q2.android.ui.components.QiwiIcons
import app.qiwi.q2.android.ui.components.pressClickable
import app.qiwi.q2.android.ui.navigation.LocalAppContainer
import kotlinx.coroutines.launch
import app.qiwi.q2.android.ui.theme.MinTouchTarget
import app.qiwi.q2.android.ui.theme.QiwiTheme
import app.qiwi.q2.android.util.Formatters

/** Rótulo curto da fonte nos selos/abas. */
fun CatalogSource.shortLabel(): String = if (this == CatalogSource.CREALITY) "Creality" else label

/** Card do mosaico para um modelo de catálogo (imagem, título, autor, curtidas/downloads, selo da fonte). */
@Composable
fun CatalogItemCard(
    item: CatalogItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onPrint: (() -> Unit)? = null,
    onNeedImage: (CatalogItem) -> Unit = {},
    aspectRatio: Float = 1f,
) {
    // Cartão visível sem foto: pede a og:image da página em segundo plano.
    androidx.compose.runtime.LaunchedEffect(item.key, item.imageUrl) { if (item.imageUrl == null) onNeedImage(item) }
    val metrics = buildList<Pair<ImageVector, String>> {
        FeedMix.compact(item.likes)?.let { add(Icons.Rounded.Favorite to it) }
        FeedMix.compact(item.downloads)?.let { add(QiwiIcons.Download to it) }
    }
    ImageCard(
        title = CleanTitle.of(item.title, item.author),
        onClick = onClick,
        modifier = modifier,
        aspectRatio = aspectRatio,
        author = item.author,
        metrics = metrics,
        overlay = { SourceDotTag(item.source, Modifier.padding(8.dp)) },
        imageAction = null,
    ) {
        RemoteThumbnail(
            item.imageUrl,
            contentDescription = AppText.get("Imagem de {0}", item.title),
            modifier = Modifier.fillMaxSize(),
            referer = app.qiwi.q2.android.catalog.feed.CatalogSites.siteBase(item.source) + "/",
            onFailure = { onNeedImage(item) },
            placeholder = {
                app.qiwi.q2.android.ui.components.PlaceholderArt(item.key, app.qiwi.q2.android.ui.components.DomainIcons.Cube, null)
            },
        )
    }
}

/** Cartão de problema de UMA fonte (as outras continuam no feed). */
@Composable
fun SourceProblemCard(
    source: CatalogSource,
    kind: FailureKind,
    message: String?,
    onVerify: () -> Unit,
    onLogin: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = QiwiTheme.colors
    QiwiCard(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Warning, contentDescription = null, tint = c.warning)
            Spacer(Modifier.padding(start = 8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    when (kind) {
                        FailureKind.CHALLENGE -> AppText.get("{0} pede verificação", source.label)
                        FailureKind.LOGIN -> AppText.get("{0} pede login", source.label)
                        FailureKind.EMPTY -> AppText.get("{0}: nada encontrado", source.label)
                        else -> AppText.get("{0} não respondeu", source.label)
                    },
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    when (kind) {
                        FailureKind.CHALLENGE -> AppText.get("Abra o site, resolva a verificação e o feed recarrega.")
                        FailureKind.LOGIN -> AppText.get("Entre na sua conta no site; o QIWI Maker não vê nem guarda sua senha.")
                        else -> message ?: AppText.get("Tente de novo em instantes.")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textSecondary,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when (kind) {
                FailureKind.CHALLENGE -> OutlinedButton(onClick = onVerify, modifier = Modifier.heightIn(min = MinTouchTarget)) { Text(AppText.get("Abrir site")) }
                FailureKind.LOGIN -> OutlinedButton(onClick = onLogin, modifier = Modifier.heightIn(min = MinTouchTarget)) { Text(AppText.get("Entrar")) }
                else -> Unit
            }
            TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = MinTouchTarget)) { Text(AppText.get("Tentar de novo")) }
        }
    }
}

/** ⋮ do feed → Diagnóstico das fontes (para o usuário mandar print). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourceDiagnosticsSheet(onDismiss: () -> Unit) {
    val container = LocalAppContainer.current
    val diags by container.catalogFeeds.diagnostics.collectAsStateWithLifecycle()
    val statuses by container.catalogFeeds.status.collectAsStateWithLifecycle()
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = QiwiTheme.colors.surface) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(AppText.get("Diagnóstico das fontes"), style = MaterialTheme.typography.titleLarge)
            Text(
                AppText.get("Último carregamento de cada catálogo. Endereços aparecem sem parâmetros; nada de cookies ou senhas."),
                style = MaterialTheme.typography.bodySmall,
                color = QiwiTheme.colors.textSecondary,
            )
            if (app.qiwi.q2.android.BuildConfig.DEBUG) SiteTestSection()
            DownloadMapSection()
            CatalogSource.entries.forEach { s ->
                val d = diags[s]
                val st = statuses[s]
                QiwiCard {
                    Text(s.label, style = MaterialTheme.typography.titleSmall)
                    Text(AppText.get("Estado: ") + (st?.let { app.qiwi.q2.android.catalog.feed.SourceStatusRules.label(it) } ?: AppText.get("ainda não usado")), style = MaterialTheme.typography.bodySmall)
                    if (d == null) {
                        Text(AppText.get("Nenhum carregamento nesta sessão."), style = MaterialTheme.typography.bodySmall, color = QiwiTheme.colors.textSecondary)
                    } else {
                        Text(AppText.get("Quando: {0}", Formatters.dateTime(d.atMillis) ?: "–"), style = MaterialTheme.typography.bodySmall)
                        Text(AppText.get("Última URL: {0}", d.lastUrl ?: "–"), style = MaterialTheme.typography.bodySmall)
                        Text(AppText.get("Itens extraídos: {0}", d.items), style = MaterialTheme.typography.bodySmall)
                        Text(AppText.get("Duração da carga: {0}", app.qiwi.q2.android.util.Perf.label(d.loadMs)), style = MaterialTheme.typography.bodySmall)
                        Text(AppText.get("Motivo de falha: {0}", d.failure ?: "–"), style = MaterialTheme.typography.bodySmall, color = if (d.failure != null) QiwiTheme.colors.error else QiwiTheme.colors.textSecondary)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

/** Cor de cada fonte (identifica o chip e o selo; sem logos de terceiros). */
fun CatalogSource.brandColor(): androidx.compose.ui.graphics.Color = when (this) {
    CatalogSource.MAKERWORLD -> androidx.compose.ui.graphics.Color(0xFF00AE42)
    CatalogSource.PRINTABLES -> androidx.compose.ui.graphics.Color(0xFFFA6831)
    CatalogSource.CREALITY -> androidx.compose.ui.graphics.Color(0xFF3D8BFF)
    CatalogSource.THINGIVERSE -> androidx.compose.ui.graphics.Color(0xFF2196F3)
}

/** Selo pequeno da fonte no canto da foto: bolinha da cor + nome curto. */
@Composable
fun SourceDotTag(source: CatalogSource, modifier: Modifier = Modifier) {
    Row(
        // The source name must fit without the old fixed 88 dp truncation.
        modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
            .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.foundation.layout.Box(Modifier.size(7.dp).clip(androidx.compose.foundation.shape.CircleShape).background(source.brandColor()))
        Spacer(Modifier.width(5.dp))
        // Respect larger system fonts: a narrow card may need another line for the complete name.
        Text(source.shortLabel(), modifier = Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.labelSmall, color = androidx.compose.ui.graphics.Color.White)
    }
}

/** Botão ▶ circular verde "Imprimir" (sobre a imagem): um toque, sem abrir o detalhe. */
@Composable
fun PrintCircleButton(onClick: () -> Unit) {
    val c = QiwiTheme.colors
    androidx.compose.foundation.layout.Box(
        Modifier
            .size(MinTouchTarget)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .pressClickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .semantics { contentDescription = AppText.get("Imprimir na Q2") },
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.layout.Box(
            Modifier.size(40.dp).clip(androidx.compose.foundation.shape.CircleShape).background(c.accent)
                .border(2.dp, androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.25f), androidx.compose.foundation.shape.CircleShape),
            contentAlignment = Alignment.Center,
        ) { Icon(QiwiIcons.Play, contentDescription = null, tint = c.onAccent, modifier = Modifier.size(22.dp)) }
    }
}

/** Abas de fonte em chips, com a cor de cada site. */
@Composable
fun SourceChips(
    labels: List<Pair<String, androidx.compose.ui.graphics.Color?>>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    testTagPrefix: String? = null,
) {
    val c = QiwiTheme.colors
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    androidx.compose.foundation.layout.Box(modifier) {
    androidx.compose.foundation.lazy.LazyRow(Modifier.fillMaxWidth(), state = listState, horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp)) {
        items(labels.size) { i ->
            val (label, color) = labels[i]
            val selected = i == selectedIndex
            Row(
                Modifier
                    .heightIn(min = MinTouchTarget)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
                    .background(if (selected) c.textPrimary else c.surface)
                    .border(1.dp, if (selected) c.textPrimary else c.border, androidx.compose.foundation.shape.RoundedCornerShape(50))
                    .clickable { onSelect(i) }
                    .then(if (testTagPrefix != null) Modifier.testTag("$testTagPrefix$i") else Modifier)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (color != null) {
                    androidx.compose.foundation.layout.Box(Modifier.size(8.dp).clip(androidx.compose.foundation.shape.CircleShape).background(color))
                    Spacer(Modifier.width(6.dp))
                }
                Text(label, style = MaterialTheme.typography.labelLarge, color = if (selected) c.background else c.textPrimary)
            }
        }
    }
        // A faixa rola: leve esmaecimento na borda direita enquanto há mais chips.
        if (listState.canScrollForward) {
            // Decoration must not participate in measuring the chip row. fillMaxHeight directly
            // on this child consumed the entire screen and left every tab with zero height.
            androidx.compose.foundation.layout.Box(Modifier.matchParentSize()) {
                androidx.compose.foundation.layout.Box(
                    Modifier.align(Alignment.CenterEnd).width(32.dp).fillMaxHeight()
                        .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(androidx.compose.ui.graphics.Color.Transparent, c.background))),
                )
            }
        }
    }
}


/** "Testar impressão em todos os sites": baixa, valida, prepara no celular e verifica — sem enviar à impressora. */
@Composable
private fun SiteTestSection() {
    val container = LocalAppContainer.current
    val ctl = container.siteTest
    val rows by ctl.rows.collectAsStateWithLifecycle()
    val running by ctl.running.collectAsStateWithLifecycle()
    val settings by container.settings.settings.collectAsStateWithLifecycle(initialValue = null)
    var link by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf("") }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val c = QiwiTheme.colors
    QiwiCard {
        Text(AppText.get("Teste de impressão nos sites"), style = MaterialTheme.typography.titleSmall)
        Text(
            AppText.get("Para cada site ligado: baixa o 1º modelo, prepara neste celular (Q2, PLA, Equilibrada) e roda a verificação de segurança. Nada é enviado à impressora nem fica na biblioteca."),
            style = MaterialTheme.typography.bodySmall,
            color = c.textSecondary,
        )
        androidx.compose.material3.OutlinedTextField(
            value = link,
            onValueChange = { link = it.trim().take(300) },
            label = { Text(AppText.get("Link de um modelo (opcional)")) },
            singleLine = true,
            enabled = !running,
            modifier = Modifier.fillMaxWidth(),
        )
        if (running) {
            app.qiwi.q2.android.ui.components.SecondaryButton(AppText.get("Cancelar teste"), ctl::cancel, Modifier.fillMaxWidth())
        } else {
            app.qiwi.q2.android.ui.components.PrimaryButton(
                AppText.get("Testar impressão em todos os sites"),
                onClick = {
                    val off = settings?.disabledCatalogs.orEmpty()
                    ctl.start(CatalogSource.entries.filter { it.id !in off }, link.ifBlank { null })
                },
                modifier = Modifier.fillMaxWidth().testTag("site_test_start"),
            )
        }
        rows.forEach { r -> SiteTestRowView(r) }
        if (rows.isNotEmpty() && !running) {
            TextButton(
                onClick = {
                    val text = app.qiwi.q2.android.catalog.feed.SiteTestReport.format(rows, container.appVersion, Formatters.dateTime(System.currentTimeMillis()) ?: "")
                    clipboard.setText(androidx.compose.ui.text.AnnotatedString(text))
                },
                modifier = Modifier.heightIn(min = MinTouchTarget),
            ) { Text(AppText.get("Copiar relatório"), color = c.accentText) }
        }
    }
}

@Composable
private fun SiteTestRowView(r: app.qiwi.q2.android.catalog.feed.SiteTestRow) {
    val c = QiwiTheme.colors
    val tone = when (r.status) {
        app.qiwi.q2.android.catalog.feed.SiteTestStatus.OK -> app.qiwi.q2.android.ui.components.PillTone.ACCENT
        app.qiwi.q2.android.catalog.feed.SiteTestStatus.LOGIN, app.qiwi.q2.android.catalog.feed.SiteTestStatus.VERIFY -> app.qiwi.q2.android.ui.components.PillTone.WARNING
        app.qiwi.q2.android.catalog.feed.SiteTestStatus.FAILED -> app.qiwi.q2.android.ui.components.PillTone.ERROR
        else -> app.qiwi.q2.android.ui.components.PillTone.NEUTRAL
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(r.source.label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            app.qiwi.q2.android.ui.components.Pill(r.status.label, tone = tone)
        }
        r.model?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
        val meta = listOfNotNull(
            r.format,
            r.sizeBytes?.let { String.format(Formatters.locale, "%.1f MB", it / 1_048_576.0) },
            listOfNotNull(r.plates?.let { "$it placa(s)" }, r.objects?.let { "$it obj." }).joinToString("/").ifBlank { null },
            r.downloadMs?.let { "↓ ${app.qiwi.q2.android.util.Perf.label(it)}" },
            r.prepareMs?.let { AppText.get("preparo {0}", app.qiwi.q2.android.util.Perf.label(it)) },
        ).joinToString(" · ")
        if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.labelSmall, color = c.textSecondary)
        (r.stage ?: r.detail)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (r.status == app.qiwi.q2.android.catalog.feed.SiteTestStatus.FAILED) c.error else c.textSecondary, maxLines = 2) }
    }
}

/** Diagnóstico → "Capturar mapa de download": abre o link num WebView oculto (sessão do usuário) e mostra a prévia. */
@Composable
private fun DownloadMapSection() {
    val container = LocalAppContainer.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var link by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf("") }
    var busy by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var result by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var error by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    QiwiCard {
        Text(AppText.get("Mapa de download"), style = MaterialTheme.typography.titleSmall)
        Text(
            AppText.get("Cole o link de uma página de modelo. O QIWI Maker abre a página com a sua sessão e descreve só a estrutura do download (botões, campos, APIs). Você vê tudo antes de copiar."),
            style = MaterialTheme.typography.bodySmall,
            color = QiwiTheme.colors.textSecondary,
        )
        androidx.compose.material3.OutlinedTextField(
            value = link,
            onValueChange = { link = it.trim().take(300) },
            label = { Text(AppText.get("Link do modelo")) },
            singleLine = true,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        )
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = QiwiTheme.colors.error) }
        app.qiwi.q2.android.ui.components.SecondaryButton(
            if (busy) "Capturando…" else AppText.get("Capturar mapa de download"),
            {
                val url = link
                val source = CatalogSource.entries.firstOrNull {
                    app.qiwi.q2.android.catalog.feed.CatalogSites.hostAllowed(it, app.qiwi.q2.android.catalog.CatalogRules.hostOf(url))
                }
                if (!url.startsWith("https://") || source == null) {
                    error = AppText.get("Use um link https de um dos sites do catálogo.")
                } else if (!busy) {
                    error = null
                    busy = true
                    scope.launch {
                        try {
                            val raw = container.catalogLoader.session(source) {
                                open(url)
                                kotlinx.coroutines.delay(2_500)
                                eval(container.catalogScripts.captureMap)
                            }
                            result = app.qiwi.q2.android.catalog.feed.DownloadMap.render(raw)
                            if (result == null) error = AppText.get("A página não respondeu. Tente de novo.")
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = AppText.get("Não deu para abrir a página: {0}", e.message ?: AppText.get("erro"))
                        } finally {
                            busy = false
                        }
                    }
                }
            },
            Modifier.fillMaxWidth(),
        )
    }
    result?.let { text -> DownloadMapDialog(text, onCopied = { result = null }, onDismiss = { result = null }) }
}
