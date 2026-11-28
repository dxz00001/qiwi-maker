package app.qiwi.q2.android.ui.prepare

import java.io.File

// Cópia das assinaturas de android/app/.../ui/prepare/ProjectHooks.kt, só para a checagem de tipos.
data class LocalPlateInfo(val id: Int, val name: String?, val thumbnailPng: ByteArray?)
data class ProjectHints(val material: String?, val layerHeightMm: Double?, val supports: Boolean? = null)
interface ProjectInspector {
    suspend fun plates(file: File): List<LocalPlateInfo>
    suspend fun hints(file: File): ProjectHints?
}
object ProjectInspectorHook { @Volatile var inspector: ProjectInspector = Default3mfInspector }
object Default3mfInspector : ProjectInspector {
    override suspend fun plates(file: File): List<LocalPlateInfo> = emptyList()
    override suspend fun hints(file: File): ProjectHints? = null
}
