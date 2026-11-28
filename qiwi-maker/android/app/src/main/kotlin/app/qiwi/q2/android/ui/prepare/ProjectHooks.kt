package app.qiwi.q2.android.ui.prepare

import app.qiwi.q2.model.AppText

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.asImageBitmap
import app.qiwi.q2.android.catalog.SafeZip
import app.qiwi.q2.android.catalog.ZipLimits
import app.qiwi.q2.android.catalog.ZipNames
import app.qiwi.q2.android.slicer.QualityKey
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile

/** Uma placa de um projeto 3MF: número, nome (se o projeto tiver) e a miniatura `plate_N.png`. */
data class LocalPlateInfo(
    val id: Int,
    val name: String?,
    val thumbnailPng: ByteArray?,
    val seconds: Long? = null,
    val grams: Double? = null,
    val filaments: List<ProjectFilament> = emptyList(),
)

/** Sugestão lida do projeto (`filament_type`, `layer_height`) para pré-selecionar material e qualidade. */
data class ProjectHints(val material: String?, val layerHeightMm: Double?, val supports: Boolean? = null,
    val filaments: List<ProjectFilament> = emptyList(),
)

/**
 * Gancho para o motor do celular (outro módulo) expor placas e sugestões do 3MF. Enquanto ele não registrar
 * nada, vale o [Default3mfInspector], que só lê o próprio pacote (miniaturas e project_settings.config).
 */
interface ProjectInspector {
    suspend fun plates(file: File): List<LocalPlateInfo>
    suspend fun hints(file: File): ProjectHints?
}

object ProjectInspectorHook {
    @Volatile var inspector: ProjectInspector = Default3mfInspector
}

/** Leitura defensiva de 3MF (limites do SafeZip; nada é extraído para disco). */
object Default3mfInspector : ProjectInspector {
    private const val MAX_PNG = 2 * 1024 * 1024
    private const val MAX_CONFIG = 4 * 1024 * 1024

    override suspend fun plates(file: File): List<LocalPlateInfo> = runCatching {
        val names = SafeZip.list(file, ZipLimits()).map { it.name }
        val pngs = names.mapNotNull { name ->
            PLATE_IMAGE.matchEntire(name)?.groupValues?.get(1)?.toIntOrNull()
                ?.takeIf { it > 0 }?.let { it to name }
        }.toMap()
        ZipFile(file).use { zf ->
            val estimates = names.firstOrNull { it.equals("Metadata/slice_info.config", ignoreCase = true) }
                ?.let { read(zf, it, MAX_CONFIG) }
                ?.let { ProjectPrintMetadata.plates(String(it, Charsets.UTF_8)) }.orEmpty()
            (pngs.keys + estimates.keys).sorted().take(MAX_PLATES).map { id ->
                val estimate = estimates[id]
                LocalPlateInfo(id, null, pngs[id]?.let { read(zf, it, MAX_PNG) },
                    estimate?.seconds, estimate?.grams, estimate?.filaments.orEmpty())
            }
        }
    }.getOrDefault(emptyList())

    override suspend fun hints(file: File): ProjectHints? = runCatching {
        val entry = SafeZip.list(file, ZipLimits()).firstOrNull { it.name.equals("Metadata/project_settings.config", ignoreCase = true) } ?: return@runCatching null
        ZipFile(file).use { zf -> read(zf, entry.name, MAX_CONFIG) }?.let { ProjectHintsParser.parse(String(it, Charsets.UTF_8)) }
    }.getOrNull()

    private fun read(zf: ZipFile, name: String, max: Int): ByteArray? {
        if (!ZipNames.isSafe(name)) return null
        val e = zf.getEntry(name) ?: return null
        zf.getInputStream(e).use { ins ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(32 * 1024)
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                if (out.size() + n > max) return null
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }

    private val PLATE_IMAGE = Regex("""(?i)^metadata/plate_(\d+)\.png$""")
    const val MAX_PLATES = 24
}

/** Sugestões do projeto (puro, testado). */
object ProjectHintsParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val MATERIALS = listOf("PLA", "PETG", "ABS", "ASA", "TPU")

    fun parse(text: String?): ProjectHints? {
        if (text.isNullOrBlank()) return null
        val o = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        fun first(k: String): String? = when (val v = o[k]) {
            is JsonArray -> (v.firstOrNull() as? JsonPrimitive)?.contentOrNull
            is JsonPrimitive -> v.contentOrNull
            else -> null
        }
        val mat = first("filament_type")?.trim()?.uppercase()?.let { raw -> MATERIALS.firstOrNull { raw.startsWith(it) } ?: MATERIALS.firstOrNull { raw.contains(it) } }
        val layer = first("layer_height")?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it in 0.04..1.0 }
        val filaments = ProjectPrintMetadata.palette(o)
        if (mat == null && layer == null && filaments.isEmpty()) return null
        val support = first("enable_support")?.let { if (it in setOf("0", "false")) false else if (it in setOf("1", "true")) true else null }
        return ProjectHints(mat, layer, support, filaments)
    }

    /** Altura de camada → qualidade: ≤ 0,12 mm Detalhada; ≥ 0,24 mm Rápida; senão Equilibrada. */
    fun qualityFor(layerHeightMm: Double?): QualityKey? = when {
        layerHeightMm == null -> null
        layerHeightMm <= 0.12 + 1e-9 -> QualityKey.DETAILED
        layerHeightMm >= 0.24 - 1e-9 -> QualityKey.FAST
        else -> QualityKey.BALANCED
    }
}

/** Avisos do fatiador em chips curtos (puro, testado). */
object EngineWarnings {
    fun chips(warnings: List<String>): List<String> = warnings.mapNotNull { w ->
        val t = AppText.original(w).lowercase()
        when {
            t.isBlank() -> null
            Regex("multicor|multi-?color|várias cores|cores? (foram|virou|viraram)|uma cor").containsMatchIn(t) -> AppText.get("Multicor → 1 cor")
            Regex("volume negativo|negative volume|negativ").containsMatchIn(t) -> AppText.get("Volume negativo ignorado")
            Regex("não cabe|nao cabe|excede|exceed|fora da mesa|out of bed|too (big|large)").containsMatchIn(t) -> AppText.get("Placa não cabe na mesa")
            Regex("suporte|support").containsMatchIn(t) -> AppText.get("Suportes: confira")
            Regex("modificador|modifier").containsMatchIn(t) -> "Modificadores ignorados"
            else -> w.replace(Regex("\\s+"), " ").trim().let { if (it.length > 40) it.take(38).trimEnd() + "…" else it }
        }
    }.distinct().take(4)
}

/** Seletor compacto de placa com miniaturas (quando o 3MF tem mais de uma; padrão placa 1). */
@androidx.compose.runtime.Composable
// The producer below explicitly assigns value; current Compose lint misses this assignment.
@android.annotation.SuppressLint("ProduceStateDoesNotAssignValue")
fun PlatePicker(plates: List<LocalPlateInfo>, selected: Int, enabled: Boolean, onSelect: (Int) -> Unit) {
    val c = app.qiwi.q2.android.ui.theme.QiwiTheme.colors
    androidx.compose.foundation.lazy.LazyRow(modifier = androidx.compose.ui.Modifier.fillMaxWidth(),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
        items(plates.size, key = { plates[it].id }) { i ->
            val p = plates[i]
            val sel = p.id == selected
            val img = androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, p.id, p.thumbnailPng) {
                value = p.thumbnailPng?.let { bytes ->
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching { android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
                    }
                }
            }.value
            androidx.compose.foundation.layout.Column(
                androidx.compose.ui.Modifier.width(134.dp)
                    .clip(app.qiwi.q2.android.ui.theme.QiwiShapes.tile)
                    .border(if (sel) 2.dp else 1.dp, if (sel) c.accent else c.border, app.qiwi.q2.android.ui.theme.QiwiShapes.tile)
                    .selectable(selected = sel, enabled = enabled, role = androidx.compose.ui.semantics.Role.RadioButton) { onSelect(p.id) }
                    .semantics { contentDescription = AppText.get("Placa {0}", p.id) }
                    .padding(4.dp),
                horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
            ) {
                androidx.compose.foundation.layout.Box(
                    androidx.compose.ui.Modifier.size(72.dp).clip(app.qiwi.q2.android.ui.theme.QiwiShapes.chip).background(c.surfaceRaised),
                    contentAlignment = androidx.compose.ui.Alignment.Center,
                ) {
                    if (img != null) androidx.compose.foundation.Image(img, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Fit, modifier = androidx.compose.ui.Modifier.fillMaxSize())
                    else androidx.compose.material3.Text("${p.id}", style = androidx.compose.material3.MaterialTheme.typography.titleLarge, color = c.textSecondary)
                }
                androidx.compose.material3.Text(
                    AppText.get("Placa {0}", p.id),
                    style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                    color = if (sel) c.accentText else c.textPrimary,
                    maxLines = 1,
                )
                p.name?.let {
                    androidx.compose.material3.Text(it, style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                        maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
                val duration = app.qiwi.q2.android.ui.components.PrintEstimateText.duration(p.seconds)
                val weight = app.qiwi.q2.android.ui.components.PrintEstimateText.filament(p.grams)
                androidx.compose.material3.Text(listOfNotNull(duration, weight).joinToString(" · ").ifEmpty { "—" },
                    style = androidx.compose.material3.MaterialTheme.typography.labelSmall, color = c.textSecondary)
            }
        }
    }
}

/** Chips curtos com os avisos do fatiador (acima do botão principal). */
@androidx.compose.runtime.Composable
fun EngineWarningChips(warnings: List<String>) {
    val chips = EngineWarnings.chips(warnings)
    if (chips.isEmpty()) return
    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
        items(chips.size) { i ->
            app.qiwi.q2.android.ui.components.Pill(chips[i], icon = androidx.compose.material.icons.Icons.Rounded.Warning, tone = app.qiwi.q2.android.ui.components.PillTone.WARNING)
        }
    }
}
