package app.qiwi.q2.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.qiwi.q2.android.catalog.CatalogSource

/**
 * Ícones próprios do domínio de impressão 3D: traço de 2 dp, pontas e junções arredondadas, grade de 24,
 * cor vem do tema (tint). Convivem com o Material Rounded (usado para o comum). A mesma lista alimenta a
 * imagem de contato (docs/product/icon-audit.md): uma linha por ícone, no formato `"Nome" to listOf("d", ...)`.
 */
object DomainIcons {
    /** Caminhos SVG (viewBox 24×24). O primeiro caminho é o contorno principal (recebe preenchimento suave quando selecionado). */
    val PATHS: Map<String, List<String>> = linkedMapOf(
        "Nozzle" to listOf("M7 4h10a2 2 0 0 1 2 2v4a2 2 0 0 1 -2 2H7a2 2 0 0 1 -2 -2V6a2 2 0 0 1 2 -2z", "M9 12l2 5h2l2 -5", "M12 17v3", "M9 8h6"),
        "Bed" to listOf("M4 16h16a1 1 0 0 1 1 1v1a1 1 0 0 1 -1 1H4a1 1 0 0 1 -1 -1v-1a1 1 0 0 1 1 -1z", "M7 13c-1.6 -1.5 1.6 -3.5 0 -5s1.6 -3.5 0 -4", "M12 13c-1.6 -1.5 1.6 -3.5 0 -5s1.6 -3.5 0 -4", "M17 13c-1.6 -1.5 1.6 -3.5 0 -5s1.6 -3.5 0 -4"),
        "Chamber" to listOf("M6 3h12a2 2 0 0 1 2 2v14a2 2 0 0 1 -2 2H6a2 2 0 0 1 -2 -2V5a2 2 0 0 1 2 -2z", "M12 7v6.5", "M10 16a2 2 0 1 0 4 0a2 2 0 1 0 -4 0"),
        "Spool" to listOf("M3.5 12a8.5 8.5 0 1 0 17 0a8.5 8.5 0 1 0 -17 0", "M9.5 12a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0 -5 0", "M18.2 6.2l3.3 -1.7", "M6.4 8.2c1.4 -2 3.4 -3.2 5.6 -3.2"),
        "Box" to listOf("M6 4h12a2 2 0 0 1 2 2v12a2 2 0 0 1 -2 2H6a2 2 0 0 1 -2 -2V6a2 2 0 0 1 2 -2z", "M7 9a1.6 1.6 0 1 0 3.2 0a1.6 1.6 0 1 0 -3.2 0", "M13.8 9a1.6 1.6 0 1 0 3.2 0a1.6 1.6 0 1 0 -3.2 0", "M7 15a1.6 1.6 0 1 0 3.2 0a1.6 1.6 0 1 0 -3.2 0", "M13.8 15a1.6 1.6 0 1 0 3.2 0a1.6 1.6 0 1 0 -3.2 0"),
        "Print3D" to listOf("M5 21V4h14v17", "M12 4v3.5", "M10 7.5h4l-1 2h-2z", "M8.5 18v-4h7v4", "M3 21h18"),
        "Layers" to listOf("M12 3l9 5l-9 5l-9 -5z", "M3 12.2l9 5l9 -5", "M3 16.2l9 5l9 -5"),
        "Slice" to listOf("M12 3l8 4.5v9L12 21l-8 -4.5v-9z", "M12 12l8 -4.5", "M12 12v9", "M12 12l-8 -4.5", "M2 12h20"),
        "Cube" to listOf("M12 3l8 4.5v9L12 21l-8 -4.5v-9z", "M12 12l8 -4.5", "M12 12v9", "M12 12l-8 -4.5"),
        "Cloud" to listOf("M7 18a4.5 4.5 0 0 1 -0.6 -8.96A6 6 0 0 1 17.8 10.3A3.9 3.9 0 0 1 17.5 18z"),
        "Computer" to listOf("M5 5h14a1 1 0 0 1 1 1v9a1 1 0 0 1 -1 1H5a1 1 0 0 1 -1 -1V6a1 1 0 0 1 1 -1z", "M9 20h6", "M12 16v4"),
        "Phone" to listOf("M8.5 3h7a1.5 1.5 0 0 1 1.5 1.5v15a1.5 1.5 0 0 1 -1.5 1.5h-7A1.5 1.5 0 0 1 7 19.5v-15A1.5 1.5 0 0 1 8.5 3z", "M10.8 18h2.4"),
        "Camera" to listOf("M4 8h3l1.5 -2h7L17 8h3a1 1 0 0 1 1 1v9a1 1 0 0 1 -1 1H4a1 1 0 0 1 -1 -1V9a1 1 0 0 1 1 -1z", "M8.75 13.2a3.25 3.25 0 1 0 6.5 0a3.25 3.25 0 1 0 -6.5 0"),
        "Fan" to listOf("M10.6 12a1.4 1.4 0 1 0 2.8 0a1.4 1.4 0 1 0 -2.8 0", "M12 10.6c-1.6 -3 -1.2 -6 1.4 -6.4c2 -0.3 2 2.6 -1.4 6.4", "M13.4 12c3 -1.6 6 -1.2 6.4 1.4c0.3 2 -2.6 2 -6.4 -1.4", "M12 13.4c1.6 3 1.2 6 -1.4 6.4c-2 0.3 -2 -2.6 1.4 -6.4", "M10.6 12c-3 1.6 -6 1.2 -6.4 -1.4c-0.3 -2 2.6 -2 6.4 1.4"),
        "Heat" to listOf("M12 3c3.5 4 5.5 6.2 5.5 9.5a5.5 5.5 0 0 1 -11 0C6.5 9.2 8.5 7 12 3z", "M12 19a2.5 2.5 0 0 1 -2.5 -2.5c0 -1.3 1 -2.2 2.5 -3.8c1.5 1.6 2.5 2.5 2.5 3.8A2.5 2.5 0 0 1 12 19z"),
    )

    private fun build(name: String, selected: Boolean): ImageVector {
        val b = ImageVector.Builder("Qiwi.$name", 24.dp, 24.dp, 24f, 24f)
        PATHS.getValue(name).forEachIndexed { i, d ->
            val fill = if (selected && i == 0) SolidColor(Color.Black.copy(alpha = 0.28f)) else null
            b.addPath(
                pathData = addPathNodes(d), fill = fill, stroke = SolidColor(Color.Black), strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
            )
        }
        return b.build()
    }

    private val cache = HashMap<String, ImageVector>()
    private fun get(name: String, selected: Boolean = false): ImageVector = synchronized(cache) { cache.getOrPut("$name|$selected") { build(name, selected) } }

    val Nozzle: ImageVector get() = get("Nozzle")
    val Bed: ImageVector get() = get("Bed")
    val Chamber: ImageVector get() = get("Chamber")
    val Spool: ImageVector get() = get("Spool")
    val Box: ImageVector get() = get("Box")
    val Layers: ImageVector get() = get("Layers")
    val Slice: ImageVector get() = get("Slice")
    val Cube: ImageVector get() = get("Cube")
    val Cloud: ImageVector get() = get("Cloud")
    val Computer: ImageVector get() = get("Computer")
    val Phone: ImageVector get() = get("Phone")
    val Camera: ImageVector get() = get("Camera")
    val Fan: ImageVector get() = get("Fan")
    val Heat: ImageVector get() = get("Heat")
    fun print3d(selected: Boolean): ImageVector = get("Print3D", selected)
}

/** Marca discreta de cada site: só a cor e a inicial (não copia logotipos). */
@Composable
fun SourceMark(source: CatalogSource, modifier: Modifier = Modifier, size: Dp = 20.dp) {
    val color = when (source) {
        CatalogSource.MAKERWORLD -> Color(0xFF00AE42)
        CatalogSource.PRINTABLES -> Color(0xFFFA6831)
        CatalogSource.CREALITY -> Color(0xFF3D8BFF)
        CatalogSource.THINGIVERSE -> Color(0xFF2196F3)
    }
    Box(modifier.size(size).clip(RoundedCornerShape(size * 0.28f)).background(color), contentAlignment = Alignment.Center) {
        Text(source.label.first().uppercase(), color = Color.White, fontSize = (size.value * 0.55f).sp, fontWeight = FontWeight.Bold)
    }
}
