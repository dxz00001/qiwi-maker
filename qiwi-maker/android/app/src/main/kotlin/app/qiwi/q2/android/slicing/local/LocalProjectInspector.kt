package app.qiwi.q2.android.slicing.local

import app.qiwi.q2.android.ui.prepare.Default3mfInspector
import app.qiwi.q2.android.ui.prepare.LocalPlateInfo
import app.qiwi.q2.android.ui.prepare.ProjectHints
import app.qiwi.q2.android.ui.prepare.ProjectInspector
import java.io.File

/**
 * Preenche o `ProjectInspectorHook` da tela Preparar com o [MeshInput.inspect] do motor local:
 * placas de Bambu/Orca/Creality (com nome e miniatura) e arquivos de um ZIP; sugestão de material e
 * altura de camada de Bambu/Orca/Creality (`project_settings.config`) E PrusaSlicer (`Slic3r_PE.config`).
 * Se a inspeção falhar (arquivo que o motor recusa), cai no [Default3mfInspector].
 */
object LocalProjectInspector : ProjectInspector {
    private const val MAX_PNG = 2L * 1024 * 1024
    private const val MAX_PLATES = 24

    override suspend fun plates(file: File): List<LocalPlateInfo> {
        val ins = runCatching { MeshInput.inspect(file, file.name) }.getOrNull() ?: return Default3mfInspector.plates(file)
        val metadata = Default3mfInspector.plates(file).associateBy { it.id }
        return ins.plates.take(MAX_PLATES).map { p ->
            val original = metadata[p.id] ?: LocalPlateInfo(p.id, null, null)
            original.copy(name = p.name, thumbnailPng = original.thumbnailPng ?: thumbnail(file, p))
        }
    }

    override suspend fun hints(file: File): ProjectHints? {
        val s = runCatching { MeshInput.inspect(file, file.name).suggestion }.getOrNull() ?: return Default3mfInspector.hints(file)
        // Material reconhecido pelo motor local (PLA/PETG/ABS/ASA/TPU) ou o nome original do projeto.
        val filaments = Default3mfInspector.hints(file)?.filaments.orEmpty()
        return ProjectHints(s.material?.name ?: s.sourceFilament, s.sourceLayerHeightMm, s.process?.supports, filaments)
    }

    private fun thumbnail(file: File, plate: PlateInfo): ByteArray? {
        if (plate.thumbnailEntry == null) return null
        val tmp = File.createTempFile("qiwi-plate", ".png")
        return try {
            if (MeshInput.extractThumbnail(file, plate, tmp, MAX_PNG)) tmp.readBytes() else null
        } finally {
            tmp.delete()
        }
    }
}
