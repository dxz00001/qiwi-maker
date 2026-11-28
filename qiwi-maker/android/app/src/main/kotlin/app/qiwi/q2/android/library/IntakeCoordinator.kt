package app.qiwi.q2.android.library

import app.qiwi.q2.model.AppText

import android.net.Uri
import app.qiwi.q2.android.data.repo.LibraryRepository
import app.qiwi.q2.android.data.repo.SaveLinkResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

/** Aviso global exibido como snackbar/diálogo; [modelId] permite "Abrir". */
data class UserNotice(
    val id: Long,
    val message: String,
    val isError: Boolean,
    val modelId: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis(),
)

/** Regras do aviso (snackbar): some sozinho, nunca reaparece velho em outra tela (puro, testado). */
object NoticeRules {
    const val SHORT_MS = 4_000L
    const val LONG_MS = 8_000L

    /** Aviso que não chegou a ser mostrado em até 15 s (ex.: tela recriada) é descartado. */
    const val MAX_AGE_MS = 15_000L

    fun visibleMillis(n: UserNotice): Long = if (n.isError || n.message.length > 80) LONG_MS else SHORT_MS

    fun isStale(n: UserNotice, now: Long): Boolean = now - n.createdAtMillis > MAX_AGE_MS
}

/**
 * Recebe compartilhamentos/colagens/arquivos de qualquer ponto (Activity, telas) e processa no
 * escopo da aplicação, para não perder a importação se a tela for recriada.
 */
class IntakeCoordinator(
    private val scope: CoroutineScope,
    private val library: LibraryRepository,
    private val importer: ModelImporter,
) {
    private val work = PausableWork(scope)
    private val seq = AtomicLong(1)
    private val _notices = MutableStateFlow<List<UserNotice>>(emptyList())
    val notices: StateFlow<List<UserNotice>> = _notices.asStateFlow()

    /** Modelo recém-chegado para a folha "Imprimir na Q2" (fluxo um toque). */
    private val _quickPrint = MutableStateFlow<String?>(null)
    val quickPrint: StateFlow<String?> = _quickPrint.asStateFlow()

    /** Fila de "Imprimir na Q2": vários modelos podem chegar; a folha mostra um por vez. */
    private val queue = ArrayDeque<String>()
    private val _queued = MutableStateFlow(0)
    val queued: StateFlow<Int> = _queued.asStateFlow()

    private val sheet = QuickPrintQueue()

    /**
     * Pede a folha "Imprimir na Q2" para [modelId]. Se a folha atual não está NA TELA (a Activity foi fechada e o
     * pedido antigo ficou pendurado), o novo pedido a substitui; com a folha visível, entra na fila.
     */
    @Synchronized
    fun requestQuickPrint(modelId: String) {
        if (!work.isAccepting) return
        sheet.request(modelId)
        publish()
        // Pedido antigo de um modelo que foi apagado não pode segurar a folha do novo.
        work.launch { pruneMissing() }
    }

    private suspend fun pruneMissing() {
        val ids = synchronized(this) { sheet.ids() }
        val missing = ids.filter { runCatching { library.getModel(it) == null }.getOrDefault(false) }
        if (missing.isEmpty()) return
        synchronized(this) {
            missing.forEach(sheet::drop)
            publish()
        }
    }

    @Synchronized
    fun clearQuickPrint() {
        sheet.clear()
        publish()
    }

    /** A folha do [modelId] apareceu/saiu da tela (chamado pela raiz da UI). */
    @Synchronized fun sheetShown(modelId: String) { sheet.shown(modelId); publish() }
    @Synchronized fun sheetHidden(modelId: String) { sheet.hidden(modelId); publish() }

    private fun publish() {
        _quickPrint.value = sheet.current
        _queued.value = sheet.queued
    }

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    fun dismiss(id: Long) = _notices.update { list -> list.filterNot { it.id == id } }

    fun post(message: String, isError: Boolean, modelId: String? = null) {
        if (!work.isAccepting) return
        _notices.update { it + UserNotice(seq.getAndIncrement(), message, isError, modelId) }
    }

    /** Texto compartilhado (ACTION_SEND text/plain) ou colado no diálogo "Colar link". */
    fun handleText(text: String?, subject: String? = null) {
        when (val r = ShareIntakeParser.parseText(text, subject)) {
            is TextIntake.Rejected -> post(AppText.get("Link não reconhecido: {0}", r.reason), isError = true)
            is TextIntake.Link -> work.launch {
                when (val saved = library.saveLink(r.link, r.title)) {
                    is SaveLinkResult.Created -> post(
                        AppText.get("Link salvo na biblioteca ({0}). Baixe o arquivo no site e use Compartilhar → QIWI Maker.", r.link.source.label),
                        isError = false, modelId = saved.modelId,
                    )
                    is SaveLinkResult.AlreadyExists -> post(
                        AppText.get("Este link já está na biblioteca: \"{0}\".", saved.title), isError = false, modelId = saved.modelId,
                    )
                }
            }
        }
    }

    /** Arquivos (SAF, ACTION_SEND/SEND_MULTIPLE com EXTRA_STREAM, ACTION_VIEW content://). */
    fun importFiles(uris: List<Uri>, attachToModelId: String? = null) {
        if (uris.isEmpty()) return
        work.launch {
            _busy.value = true
            try {
                val results = importer.importAll(uris, attachToModelId)
                // Um único arquivo com geometria/G-code: abre a folha "Imprimir na Q2".
                if (results.size == 1) {
                    when (val r = results.first()) {
                        is ImportOutcome.Imported -> _quickPrint.value = r.modelId
                        is ImportOutcome.Duplicate -> _quickPrint.value = r.existingModelId
                        is ImportOutcome.Failed -> Unit
                    }
                }
                results.forEach { r ->
                    when (r) {
                        is ImportOutcome.Imported -> post(
                            buildString {
                                append("Importado: ${r.title}.")
                                if (r.warnings.isNotEmpty()) append(AppText.get(" Atenção: {0}", r.warnings.first()))
                            },
                            isError = false, modelId = r.modelId,
                        )
                        is ImportOutcome.Duplicate -> post(
                            AppText.get("\"{0}\" já está na biblioteca como \"{1}\" (mesmo SHA-256).", r.fileName, r.existingTitle),
                            isError = false, modelId = r.existingModelId,
                        )
                        is ImportOutcome.Failed -> post(AppText.get("Não foi possível importar \"{0}\": {1}", r.fileName, r.reason), isError = true)
                    }
                }
            } finally {
                _busy.value = false
            }
        }
    }

    suspend fun pauseForWipe() {
        work.pauseAndJoin()
        synchronized(this) { sheet.clearAll(); publish() }
        _notices.value = emptyList()
        _busy.value = false
    }

    fun resumeAfterWipe() = work.resume()
}

/** Fila da folha "Imprimir na Q2" (pura, testada): um modelo por vez, sem pedido antigo pendurado. */
class QuickPrintQueue {
    var current: String? = null
        private set
    private val queue = ArrayDeque<String>()
    private var visible = false
    val queued: Int get() = queue.size

    fun request(id: String) {
        when {
            current == null || current == id -> current = id
            // A folha atual não está na tela (Activity fechada, id antigo): o pedido novo assume.
            !visible -> { queue.remove(id); current = id }
            id !in queue -> queue.addLast(id)
        }
    }

    fun clear() {
        visible = false
        current = queue.removeFirstOrNull()
    }

    fun clearAll() { visible = false; current = null; queue.clear() }

    /** Ids pendentes (o atual primeiro). */
    fun ids(): List<String> = listOfNotNull(current) + queue

    /** Remove um modelo que não existe mais; se era o atual, passa para o próximo. */
    fun drop(id: String) {
        queue.remove(id)
        if (current == id) clear()
    }

    fun shown(id: String) { if (id == current) visible = true }
    fun hidden(id: String) { if (id == current) visible = false }
}
