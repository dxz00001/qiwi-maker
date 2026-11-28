package app.qiwi.q2.android.printer

import app.qiwi.q2.domain.slicing.SliceEngine

/** Cópia da assinatura de android/app/.../printer/EngineRegistry.kt, só para a checagem de tipos. */
object LocalEngineHook {
    @Volatile var provider: (suspend () -> SliceEngine?)? = null
}
