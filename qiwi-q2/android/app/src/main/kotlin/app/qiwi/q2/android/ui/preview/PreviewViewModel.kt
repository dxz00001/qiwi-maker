package app.qiwi.q2.android.ui.preview

import app.qiwi.q2.model.AppText

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.qiwi.q2.domain.gcode.GCodeToolpathParser
import app.qiwi.q2.domain.gcode.Toolpath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed class PreviewState {
    data object Loading : PreviewState()
    data class Loaded(val toolpath: Toolpath) : PreviewState()
    data class Failed(val message: String) : PreviewState()
}

/** Lê o G-code em Dispatchers.IO. Só abre arquivos dentro do armazenamento privado do app. */
class PreviewViewModel(private val path: String, private val appFilesDir: File) : ViewModel() {
    private val _state = MutableStateFlow<PreviewState>(PreviewState.Loading)
    val state: StateFlow<PreviewState> = _state.asStateFlow()
    private var job: Job? = null

    init {
        load()
    }

    fun load() {
        job?.cancel()
        _state.value = PreviewState.Loading
        job = viewModelScope.launch {
            _state.value = try {
                val toolpath = withContext(Dispatchers.IO) {
                    val file = PreviewFiles.checkInside(File(path), appFilesDir)
                    file.inputStream().buffered(256 * 1024).use { GCodeToolpathParser.parse(it, MAX_SEGMENTS) }
                }
                PreviewState.Loaded(toolpath)
            } catch (e: CancellationException) {
                throw e
            } catch (e: OutOfMemoryError) {
                PreviewState.Failed(AppText.get("Arquivo grande demais para a prévia neste aparelho."))
            } catch (e: Throwable) {
                PreviewState.Failed(AppText.get("Não foi possível ler o arquivo: {0}", e.message ?: AppText.get("erro de leitura")))
            }
        }
    }

    private companion object {
        const val MAX_SEGMENTS = 1_500_000
    }
}

object PreviewFiles {
    /** Recusa caminhos fora de [root] (a rota recebe o caminho como texto). */
    fun checkInside(file: File, root: File): File {
        val f = file.canonicalFile
        val r = root.canonicalFile
        if (!f.path.startsWith(r.path + File.separator)) throw SecurityException(AppText.get("arquivo fora do armazenamento do app"))
        if (!f.isFile) throw java.io.FileNotFoundException(AppText.get("arquivo não encontrado"))
        return f
    }
}
