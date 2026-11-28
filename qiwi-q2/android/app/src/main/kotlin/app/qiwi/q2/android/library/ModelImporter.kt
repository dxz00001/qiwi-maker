package app.qiwi.q2.android.library

import app.qiwi.q2.model.AppText

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import app.qiwi.q2.android.data.db.ModelEntity
import app.qiwi.q2.android.data.repo.LibraryRepository
import app.qiwi.q2.domain.files.ModelFileInspector
import app.qiwi.q2.domain.files.UnsafeFileException
import app.qiwi.q2.model.ModelFormat
import app.qiwi.q2.model.ModelSourceType
import app.qiwi.q2.model.TargetPrinterProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID

/** De onde veio um arquivo baixado pelo app (catálogo/Thingiverse). */
data class ImportOrigin(
    val source: ModelSourceType,
    val canonicalUrl: String? = null,
    val externalId: String? = null,
    val profileId: String? = null,
    val author: String? = null,
    val license: String? = null,
    val title: String? = null,
)

sealed class ImportOutcome {
    abstract val fileName: String
    data class Imported(override val fileName: String, val modelId: String, val title: String, val warnings: List<String>) : ImportOutcome()
    data class Duplicate(override val fileName: String, val existingModelId: String, val existingTitle: String) : ImportOutcome()
    data class Failed(override val fileName: String, val reason: String) : ImportOutcome()
}

/**
 * Importação de arquivos (ADR-04): copia para filesDir/models/<uuid>.<ext> com limite de 300 MB,
 * calcula SHA-256, detecta duplicata, roda o ModelFileInspector e grava o relatório em JSON.
 */
class ModelImporter(
    private val context: Context,
    private val library: LibraryRepository,
    private val target: TargetPrinterProfile = TargetPrinterProfile.QIDI_Q2,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val modelsDir: File get() = File(context.filesDir, "models").apply { mkdirs() }
    private val importMutex = Mutex()

    suspend fun importAll(uris: List<Uri>, attachToModelId: String? = null): List<ImportOutcome> =
        uris.mapIndexed { i, uri -> import(uri, if (i == 0) attachToModelId else null) }

    /**
     * Importa um arquivo. Se [attachToModelId] apontar para um modelo LINK_ONLY, o arquivo é
     * anexado a ele (preserva origem e link canônico) em vez de criar um novo modelo.
     */
    suspend fun import(uri: Uri, attachToModelId: String? = null): ImportOutcome = withContext(Dispatchers.IO) {
        if (!isContentUri(uri)) {
            return@withContext ImportOutcome.Failed(uri.lastPathSegment ?: "arquivo", NON_CONTENT_MESSAGE)
        }
        val (displayName, declaredSize) = queryNameAndSize(uri)
        val name = displayName ?: uri.lastPathSegment?.substringAfterLast('/') ?: "arquivo"
        importStream(name, declaredSize, { context.contentResolver.openInputStream(uri) }, attachToModelId, null)
    }

    /**
     * Importa um arquivo já baixado pelo próprio app (catálogo no WebView, Thingiverse).
     * [origin] registra fonte, link canônico, autor e licença; se já existir um modelo LINK_ONLY
     * com o mesmo link canônico, o arquivo é anexado a ele.
     */
    suspend fun importFile(file: File, displayName: String, origin: ImportOrigin?): ImportOutcome = withContext(Dispatchers.IO) {
        val attachTo = origin?.canonicalUrl?.let { url ->
            library.findEntityByCanonicalUrl(url)?.takeIf { it.format == ModelFormat.LINK_ONLY.name }?.id
        }
        importStream(displayName, file.length(), { file.inputStream() }, attachTo, origin)
    }

    private suspend fun importStream(
        name: String,
        declaredSize: Long?,
        open: () -> InputStream?,
        attachToModelId: String?,
        origin: ImportOrigin?,
    ): ImportOutcome = importMutex.withLock {
        importStreamLocked(name, declaredSize, open, attachToModelId, origin)
    }

    private suspend fun importStreamLocked(
        name: String,
        declaredSize: Long?,
        open: () -> InputStream?,
        attachToModelId: String?,
        origin: ImportOrigin?,
    ): ImportOutcome = withContext(Dispatchers.IO) {
        if (!ShareIntakeParser.isSupportedFileName(name)) {
            return@withContext ImportOutcome.Failed(name, ShareIntakeParser.unsupportedMessage(name))
        }
        if (declaredSize != null && declaredSize > ShareIntakeParser.MAX_IMPORT_BYTES) {
            return@withContext ImportOutcome.Failed(name, AppText.get("Arquivo maior que 300 MB. Reduza o arquivo ou fatie no computador."))
        }
        val dir = modelsDir
        val needed = (declaredSize ?: 0L) + SPACE_MARGIN
        val available = runCatching {
            val storage = context.getSystemService(android.os.storage.StorageManager::class.java)
            storage?.getAllocatableBytes(storage.getUuidForPath(dir)) ?: android.os.StatFs(dir.absolutePath).availableBytes
        }.getOrDefault(0L)
        if (available in 1 until needed) {
            return@withContext ImportOutcome.Failed(name, AppText.get("Pouco espaço no aparelho. Libere espaço e tente novamente."))
        }

        val ext = ShareIntakeParser.extensionOf(name)
        val tmp = File(dir, "import-${UUID.randomUUID()}.part")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            val input = open()
                ?: return@withContext ImportOutcome.Failed(name, AppText.get("Não foi possível abrir o arquivo compartilhado."))
            input.use { ins ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val r = ins.read(buf)
                        if (r < 0) break
                        total += r
                        if (total > ShareIntakeParser.MAX_IMPORT_BYTES) {
                            throw TooLargeException()
                        }
                        digest.update(buf, 0, r)
                        out.write(buf, 0, r)
                    }
                }
            }
            if (total == 0L) {
                tmp.delete()
                return@withContext ImportOutcome.Failed(name, AppText.get("Arquivo vazio."))
            }
            val sha = digest.digest().joinToString("") { "%02x".format(it) }
            library.findBySha256(sha)?.let { existing ->
                tmp.delete()
                return@withContext ImportOutcome.Duplicate(name, existing.id, existing.title)
            }

            val head = tmp.inputStream().use { ins ->
                val b = ByteArray(8)
                val n = ins.read(b)
                if (n <= 0) ByteArray(0) else b.copyOf(n)
            }
            val format = ModelFileInspector.detectFormat(name, head)
            val now = clock()
            val summary: InspectionSummary = when (format) {
                ModelFormat.STL -> InspectionJson.fromStl(
                    tmp.inputStream().use { ModelFileInspector.inspectStl(it, tmp.length(), target) }, target, now,
                )
                ModelFormat.THREE_MF -> InspectionJson.fromThreeMf(
                    tmp.inputStream().use { ModelFileInspector.inspect3mf(it, tmp.length(), target) }, target, now,
                )
                ModelFormat.OBJ -> InspectionJson.noteOnly("obj", target,
                    AppText.get("Inspeção de OBJ ainda não disponível: dimensões e escala serão conferidas pelo fatiador."), now)
                ModelFormat.GCODE -> InspectionJson.noteOnly("gcode", target,
                    AppText.get("Arquivo G-code pronto. Toque em \"Imprimir na Q2\" para a verificação de segurança antes de enviar."), now)
                else -> {
                    tmp.delete()
                    val msg = if (ext == "3mf") AppText.get("Arquivo corrompido: este 3MF não é um pacote ZIP válido.")
                    else AppText.get("Não foi possível reconhecer o conteúdo de \"{0}\".", name)
                    return@withContext ImportOutcome.Failed(name, msg)
                }
            }

            val id = attachToModelId ?: UUID.randomUUID().toString()
            val existing = attachToModelId?.let { library.getEntity(it) }
            val title = existing?.title ?: origin?.title?.trim()?.takeIf { it.isNotEmpty() }?.take(160)
                ?: ShareIntakeParser.titleFromFileName(name)
            publishImportedModelFile(tmp, dir, ext, existing?.localPath?.let(::File)) { finalFile ->
              if (existing != null) {
                library.update(
                    existing.copy(
                        author = existing.author ?: origin?.author,
                        license = existing.license ?: origin?.license,
                        format = format.name,
                        localPath = finalFile.absolutePath,
                        sha256 = sha,
                        sizeBytes = total,
                        inspectionJson = InspectionJson.encode(summary),
                        lastAccessedAt = now,
                    ),
                )
              } else {
                library.insert(
                    ModelEntity(
                        id = id,
                        title = title,
                        sourceType = (origin?.source ?: ModelSourceType.LOCAL).name,
                        canonicalUrl = origin?.canonicalUrl,
                        externalId = origin?.externalId,
                        profileId = origin?.profileId,
                        author = origin?.author,
                        license = origin?.license,
                        format = format.name,
                        localPath = finalFile.absolutePath,
                        sha256 = sha,
                        sizeBytes = total,
                        inspectionJson = InspectionJson.encode(summary),
                        isDemo = false,
                        notes = "",
                        createdAt = now,
                        lastAccessedAt = now,
                    ),
                )
              }
            }
            ImportOutcome.Imported(name, id, title, summary.warnings)
        } catch (e: TooLargeException) {
            tmp.delete()
            ImportOutcome.Failed(name, AppText.get("Arquivo maior que 300 MB. Reduza o arquivo ou fatie no computador."))
        } catch (e: UnsafeFileException) {
            tmp.delete()
            ImportOutcome.Failed(name, e.reason)
        } catch (e: FileNotFoundException) {
            tmp.delete()
            ImportOutcome.Failed(name, AppText.get("O arquivo não está mais disponível. Compartilhe ou selecione de novo."))
        } catch (e: SecurityException) {
            tmp.delete()
            ImportOutcome.Failed(name, AppText.get("Sem permissão para ler o arquivo. Selecione-o de novo pelo botão Importar."))
        } catch (e: IOException) {
            tmp.delete()
            val lowSpace = e.message?.contains("ENOSPC") == true || e.message?.contains("No space", ignoreCase = true) == true
            ImportOutcome.Failed(
                name,
                if (lowSpace) AppText.get("Pouco espaço no aparelho. Libere espaço e tente novamente.")
                else AppText.get("Falha ao ler o arquivo (pode estar corrompido ou incompleto)."),
            )
        } catch (e: CancellationException) {
            tmp.delete()
            throw e
        } catch (e: OutOfMemoryError) {
            tmp.delete()
            ImportOutcome.Failed(name, AppText.get("Arquivo grande demais para a memória do aparelho."))
        } catch (e: Throwable) {
            tmp.delete()
            ImportOutcome.Failed(name, AppText.get("Arquivo corrompido ou em formato inesperado."))
        }
    }

    /**
     * Copia um G-code escolhido no SAF para filesDir/gcode (para o pré-voo e envio).
     * Só aceita content://; em qualquer falha a cópia parcial é apagada.
     */
    suspend fun copyGcodeForPreflight(uri: Uri): Pair<File, String> = withContext(Dispatchers.IO) {
        if (!isContentUri(uri)) throw IOException(NON_CONTENT_MESSAGE)
        val (displayName, declaredSize) = queryNameAndSize(uri)
        val name = displayName ?: "arquivo.gcode"
        if (declaredSize != null && declaredSize > MAX_GCODE_BYTES) throw IOException(AppText.get("G-code maior que 512 MB."))
        val dir = File(context.filesDir, "gcode").apply { mkdirs() }
        val out = File(dir, "${UUID.randomUUID()}.gcode")
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw FileNotFoundException(name)
            var total = 0L
            input.use { ins ->
                out.outputStream().use { os ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val r = ins.read(buf)
                        if (r < 0) break
                        total += r
                        if (total > MAX_GCODE_BYTES) throw IOException(AppText.get("G-code maior que 512 MB."))
                        os.write(buf, 0, r)
                    }
                }
            }
            out to name
        } catch (e: Throwable) {
            out.delete()
            throw e
        }
    }

    /** Apaga uma cópia temporária de G-code feita por [copyGcodeForPreflight] (nunca arquivos da biblioteca). */
    fun deleteTemporaryGcode(file: File) {
        val dir = File(context.filesDir, "gcode").canonicalFile
        val f = file.canonicalFile
        if (f.parentFile == dir) f.delete()
    }

    /** Apaga cópias temporárias de G-code esquecidas (ex.: app morto durante um envio). */
    fun cleanupStaleTemporaryGcode(nowMillis: Long, maxAgeMs: Long = STALE_TEMP_MS): Int =
        deleteStaleFiles(File(context.filesDir, "gcode"), nowMillis, maxAgeMs)

    fun deleteAllFiles() {
        for (name in listOf("models", "gcode")) {
            val directory = File(context.filesDir, name)
            if (directory.exists() && !directory.deleteRecursively()) throw IOException("Model file cleanup failed")
        }
    }

    private fun isContentUri(uri: Uri): Boolean = uri.scheme.equals("content", ignoreCase = true)

    private fun queryNameAndSize(uri: Uri): Pair<String?, Long?> {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (!c.moveToFirst()) return@use Pair(null, null)
                val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val si = c.getColumnIndex(OpenableColumns.SIZE)
                val n = if (ni >= 0 && !c.isNull(ni)) c.getString(ni) else null
                val s = if (si >= 0 && !c.isNull(si)) c.getLong(si) else null
                n to s
            } ?: Pair(null, null)
        } catch (e: Exception) {
            null to null
        }
    }

    private class TooLargeException : IOException()

    companion object {
        val NON_CONTENT_MESSAGE: String get() = AppText.get("Só arquivos entregues pelo Android (content://) são aceitos. Use o botão Importar ou Compartilhar → QIWI Maker.")

        const val STALE_TEMP_MS = 60L * 60 * 1000

        /**
         * Apaga somente arquivos comuns DIRETAMENTE dentro de [dir] e mais velhos que [maxAgeMs].
         * Nunca segue subpastas nem links para fora. Retorna quantos apagou.
         */
        fun deleteStaleFiles(dir: File, nowMillis: Long, maxAgeMs: Long): Int {
            val root = runCatching { dir.canonicalFile }.getOrNull() ?: return 0
            if (!root.isDirectory) return 0
            var n = 0
            root.listFiles()?.forEach { f ->
                val c = runCatching { f.canonicalFile }.getOrNull() ?: return@forEach
                if (c.parentFile == root && c.isFile && nowMillis - c.lastModified() > maxAgeMs && c.delete()) n++
            }
            return n
        }

        const val SPACE_MARGIN = 50L * 1024 * 1024
        const val MAX_GCODE_BYTES = 512L * 1024 * 1024
    }
}
