package app.qiwi.q2.android.slicing.local

import android.content.Context
import app.qiwi.q2.android.printer.LocalEngineHook
import app.qiwi.q2.android.ui.prepare.Default3mfInspector
import app.qiwi.q2.android.ui.prepare.ProjectInspectorHook
import app.qiwi.q2.domain.slicing.SliceEngine

/**
 * Registra o motor do celular no [LocalEngineHook] (lido pelo EngineRegistry). Chamar uma vez,
 * em `QiwiApp.onCreate()`. O motor é criado sob demanda e reaproveitado; se o aparelho não
 * atender aos requisitos, ele aparece como indisponível com o motivo (não some).
 */
object LocalSlicerRegistrar {
    @Volatile private var engine: SliceEngine? = null

    fun register(context: Context) {
        val app = context.applicationContext
        LocalEngineHook.provider = {
            engine ?: synchronized(this) { engine ?: LocalSliceEngine(app).also { engine = it } }
        }
        // Placas (nome, miniatura) e sugestão de material/qualidade na tela Preparar.
        ProjectInspectorHook.inspector = LocalProjectInspector
    }

    /** Remove o registro (testes / desligar o recurso). */
    fun unregister() {
        LocalEngineHook.provider = null
        ProjectInspectorHook.inspector = Default3mfInspector
        engine = null
    }
}
