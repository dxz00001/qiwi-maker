package app.qiwi.q2.android.catalog

import app.qiwi.q2.model.AppText

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.qiwi.q2.android.library.ImportOrigin
import app.qiwi.q2.android.library.ImportOutcome
import app.qiwi.q2.android.library.ModelImporter
import app.qiwi.q2.android.library.ShareIntakeParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

sealed class CatalogStatus {
    data object Idle : CatalogStatus()
    data class Downloading(val fileName: String) : CatalogStatus()
    data class Imported(val modelId: String, val message: String) : CatalogStatus()
    data class Failed(val message: String) : CatalogStatus()
}

/**
 * Downloads capturados no WebView do catálogo. O Cookie da sessão do site é usado SÓ na requisição
 * do arquivo (mesmo host da página) e nunca é gravado ou registrado pelo QIWI.
 */
class CatalogBrowserViewModel(
    private val importer: ModelImporter,
    private val downloader: SafeDownloader,
    private val downloadDir: File,
    private val blobTimeoutMs: Long = BLOB_TIMEOUT_MS,
) : ViewModel() {
    private val _status = MutableStateFlow<CatalogStatus>(CatalogStatus.Idle)
    val status: StateFlow<CatalogStatus> = _status.asStateFlow()

    private var job: Job? = null
    private var blobTimeout: Job? = null

    private data class PendingBlob(val nonce: String, val fileName: String, val origin: ImportOrigin)

    @Volatile private var pendingBlob: PendingBlob? = null

    val busy: Boolean get() = _status.value is CatalogStatus.Downloading

    fun consume() {
        if (_status.value !is CatalogStatus.Downloading) _status.value = CatalogStatus.Idle
    }

    fun fail(message: String) {
        _status.value = CatalogStatus.Failed(message)
    }

    /** Botão "Cancelar" e onRelease do WebView: para download/blob pendente. */
    fun cancel() {
        pendingBlob = null
        blobTimeout?.cancel()
        job?.cancel()
        if (_status.value is CatalogStatus.Downloading) _status.value = CatalogStatus.Idle
    }

    /**
     * Download https (setDownloadListener ou esquema "abrir no fatiador" já confirmado pelo usuário).
     * O nome final prefere o Content-Disposition da resposta FINAL quando ele tem extensão suportada.
     */
    fun downloadHttps(url: String, userAgent: String?, cookie: String?, fileName: String, origin: ImportOrigin) {
        if (busy) return
        if (!CatalogRules.isAllowedDownloadUrl(url)) {
            _status.value = CatalogStatus.Failed(AppText.get("Só downloads https de endereços públicos são aceitos. {0}", CatalogRules.BLOCKED_DOWNLOAD_MESSAGE))
            return
        }
        _status.value = CatalogStatus.Downloading(fileName)
        job = viewModelScope.launch {
            val dest = File(downloadDir.apply { mkdirs() }, "dl-${UUID.randomUUID()}.part.bin")
            try {
                val result = downloader.download(
                    url = url,
                    dest = dest,
                    maxBytes = CatalogRules.MAX_DOWNLOAD_BYTES,
                    plainHeaders = userAgent?.let { mapOf("User-Agent" to it) } ?: emptyMap(),
                    sensitiveHeaders = cookie?.takeIf { it.isNotBlank() }?.let { mapOf("Cookie" to it) } ?: emptyMap(),
                )
                val cdName = result.contentDispositionName?.let { CatalogRules.safeFileName(it, result.finalUrl) }
                val name = cdName?.takeIf { ShareIntakeParser.isSupportedFileName(it) } ?: fileName
                // Confere o CONTEÚDO antes de importar (página de erro/login, 3MF sem modelo, ZIP com vários arquivos).
                when (val v = withContext(Dispatchers.IO) { DownloadValidator.validate(result.file, name, result.contentType, File(downloadDir, "zip-work")) }) {
                    is DownloadVerdict.Rejected -> _status.value = CatalogStatus.Failed(
                        if (v.needsLogin) AppText.get("O site pediu login para entregar o arquivo. Entre na sua conta e toque em baixar de novo.") else v.reason,
                    )
                    is DownloadVerdict.Ok -> try {
                        importDownloaded(v.file, v.fileName.takeIf { !v.extractedFromZip } ?: FileNames.withExtension(name, v.fileName.substringAfterLast('.')), origin)
                    } finally {
                        if (v.extractedFromZip) withContext(NonCancellable + Dispatchers.IO) { v.file.delete() }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _status.value = CatalogStatus.Failed(AppText.get("Falha no download: {0}. {1}", e.message ?: AppText.get("erro"), CatalogRules.BLOCKED_DOWNLOAD_MESSAGE))
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { dest.delete() }
            }
        }
    }

    /** Registra um blob pendente e devolve o nonce que o JS precisa devolver. Expira em ~60 s. */
    fun prepareBlob(fileName: String, origin: ImportOrigin): String? {
        if (busy) return null
        val nonce = UUID.randomUUID().toString()
        pendingBlob = PendingBlob(nonce, fileName, origin)
        _status.value = CatalogStatus.Downloading(fileName)
        blobTimeout?.cancel()
        blobTimeout = viewModelScope.launch {
            delay(blobTimeoutMs)
            if (pendingBlob?.nonce == nonce) {
                pendingBlob = null
                _status.value = CatalogStatus.Failed(CatalogRules.BLOCKED_DOWNLOAD_MESSAGE)
            }
        }
        return nonce
    }

    /** Chamado pelo bridge JS (thread do WebView). Aceita só o nonce pendente, uma vez. */
    fun onBlobDelivered(nonce: String, dataUrl: String) {
        val p = pendingBlob
        if (p == null || p.nonce != nonce) return
        pendingBlob = null
        blobTimeout?.cancel()
        job = viewModelScope.launch {
            val dest = File(downloadDir.apply { mkdirs() }, "blob-${UUID.randomUUID()}.bin")
            try {
                val ok = withContext(Dispatchers.IO) {
                    val bytes = CatalogRules.decodeDataUrl(dataUrl) ?: return@withContext false
                    dest.writeBytes(bytes)
                    true
                }
                if (!ok) {
                    _status.value = CatalogStatus.Failed(CatalogRules.BLOCKED_DOWNLOAD_MESSAGE)
                    return@launch
                }
                importDownloaded(dest, p.fileName, p.origin)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _status.value = CatalogStatus.Failed(CatalogRules.BLOCKED_DOWNLOAD_MESSAGE)
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { dest.delete() }
            }
        }
    }

    fun onBlobFailed(nonce: String) {
        val p = pendingBlob
        if (p == null || p.nonce != nonce) return
        pendingBlob = null
        blobTimeout?.cancel()
        _status.value = CatalogStatus.Failed(CatalogRules.BLOCKED_DOWNLOAD_MESSAGE)
    }

    private suspend fun importDownloaded(file: File, fileName: String, origin: ImportOrigin) {
        _status.value = when (val r = importer.importFile(file, fileName, origin)) {
            is ImportOutcome.Imported -> CatalogStatus.Imported(r.modelId, "Importado: ${r.title}.")
            is ImportOutcome.Duplicate -> CatalogStatus.Imported(r.existingModelId, AppText.get("Já estava na biblioteca: {0}.", r.existingTitle))
            is ImportOutcome.Failed -> CatalogStatus.Failed(AppText.get("Não foi possível importar \"{0}\": {1}", r.fileName, r.reason))
        }
    }

    override fun onCleared() {
        pendingBlob = null
        super.onCleared()
    }

    companion object {
        const val BLOB_TIMEOUT_MS = 60_000L
    }
}
