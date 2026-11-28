package app.qiwi.q2.android.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.qiwi.q2.android.library.UserWorkRegistry
import app.qiwi.q2.android.util.Formatters
import app.qiwi.q2.model.AppText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

@Composable
internal fun UpdateNotice(online: Boolean, canShow: Boolean, snackbar: SnackbarHostState, onOpen: () -> Unit) {
    if (!AppUpdates.enabled) return
    val context = LocalContext.current
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val inForeground = lifecycle == Lifecycle.State.RESUMED
    val open by rememberUpdatedState(onOpen)
    var offer by remember { mutableStateOf<ReleaseOffer?>(null) }
    LaunchedEffect(online, inForeground) {
        if (!online || !inForeground) return@LaunchedEffect
        delay(2500)
        try {
            offer = AppUpdates.findAvailable(manual = false)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A check may fail while offline or while the release channel is unavailable.
        }
    }
    LaunchedEffect(offer, canShow, online, inForeground) {
        val available = offer ?: return@LaunchedEffect
        if (!canShow || !online || !inForeground || !AppUpdates.markNoticeOnce(context, available)) return@LaunchedEffect
        val result = withTimeoutOrNull(12_000) {
            snackbar.showSnackbar(
                AppText.get("Atualização disponível: {0}", available.version),
                actionLabel = AppText.get("Abrir"),
                withDismissAction = true,
                duration = SnackbarDuration.Long,
            )
        }
        if (result == SnackbarResult.ActionPerformed) open()
    }
}

@Composable
internal fun UpdateControls() {
    if (!AppUpdates.enabled) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    DisposableEffect(scope) {
        scope.coroutineContext[Job]?.let(UserWorkRegistry::register)
        onDispose { }
    }
    var offer by remember { mutableStateOf<ReleaseOffer?>(null) }
    var ready by remember { mutableStateOf<File?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    fun check(manual: Boolean) {
        busy = true
        message = null
        scope.launch {
            try {
                offer = AppUpdates.findAvailable(manual)
                if (manual && offer == null) message = AppText.get("Nenhuma atualização disponível")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (manual) message = AppText.get("Não foi possível consultar as atualizações.")
            } finally {
                busy = false
            }
        }
    }
    LaunchedEffect(Unit) { check(manual = false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val available = offer
        val file = ready
        if (available != null) Text(AppText.get("Atualização disponível: {0}", available.version))
        if (busy) LinearProgressIndicator()
        when {
            file != null -> TextButton(onClick = {
                if (!file.isFile) {
                    ready = null
                    return@TextButton
                }
                try {
                    if (!context.packageManager.canRequestPackageInstalls())
                        message = AppText.get("Permita instalar pelo QIWI Maker e toque em Instalar novamente.")
                    AppUpdates.openInstaller(context, file)
                } catch (_: Exception) {
                    message = AppText.get("Não foi possível instalar a atualização.")
                }
            }, enabled = !busy) { Text(AppText.get("Instalar")) }
            available != null -> TextButton(onClick = {
                busy = true
                message = null
                scope.launch {
                    try {
                        ready = AppUpdates.fetch(context, available)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        message = AppText.get("Não foi possível baixar a atualização.")
                    } finally {
                        busy = false
                    }
                }
            }, enabled = !busy) {
                Text(AppText.get("Baixar") + " · " + Formatters.bytes(available.size))
            }
            else -> TextButton(onClick = { check(manual = true) }, enabled = !busy) {
                Text(AppText.get("Verificar atualizações"))
            }
        }
        message?.let { Text(it) }
    }
}
