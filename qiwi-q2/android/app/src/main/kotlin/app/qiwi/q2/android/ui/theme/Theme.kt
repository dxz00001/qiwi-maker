package app.qiwi.q2.android.ui.theme

import androidx.activity.enableEdgeToEdge

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.qiwi.q2.android.data.settings.ThemeMode

/**
 * Design system v3 "Kiwi Graphite Premium": grafite quase preto, superfícies em camadas com borda
 * fina de 1 dp (sem sombras pesadas), verde-kiwi só para ação principal/estado ativo/progresso e um
 * acento quente para calor e temperatura. Escuro por padrão; o claro usa os mesmos tokens.
 */
@Immutable
data class QiwiColors(
    val background: Color,
    /** Superfície base (cards, camada 1). */
    val surface: Color,
    /** Superfície elevada (cards internos, campos, camada 2). */
    val surfaceRaised: Color,
    /** Superfície mais alta (chips, trilhas, placeholders). */
    val neutralContainer: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color,
    val onAccent: Color,
    val accentText: Color,
    val accentSoft: Color,
    val error: Color,
    val onError: Color,
    val errorContainer: Color,
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val success: Color,
    val successContainer: Color,
    val info: Color,
    val infoContainer: Color,
    val outline: Color,
    val focus: Color,
    /** Segundo acento suave ("semente") para destaques. */
    val seed: Color,
    /** Borda fina dos cards (1 dp). Mesmo valor de [border]; mantido por compatibilidade. */
    val glow: Color,
    /** Cor do brilho radial do topo do fundo. */
    val backdropTint: Color,
    val isDark: Boolean,
    /** Borda fina (1 dp) de superfícies e controles. */
    val border: Color = glow,
    /** Acento quente: calor, temperatura, aquecimento. */
    val warm: Color = Color(0xFFFF8A4C),
    val warmSoft: Color = Color(0xFF3A2216),
    /** Véu translúcido para chips sobre imagem/câmera. */
    val scrim: Color = Color(0x99000000),
)

/** Paleta base (tokens brutos). Use sempre [QiwiTheme.colors] nas telas. */
object QiwiPalette {
    val Graphite = Color(0xFF0D0E10)
    val Layer1 = Color(0xFF15171A)
    val Layer2 = Color(0xFF1C1F23)
    val Layer3 = Color(0xFF24282D)
    val Hairline = Color(0xFF262A2F)
    val Kiwi = Color(0xFFA6E35A)
    val KiwiDeep = Color(0xFF4E7A12)
    val Ember = Color(0xFFFF8A4C)
    val Ink = Color(0xFFF2F4F5)
    val Mist = Color(0xFF9AA1A9)
}

val KiwiGreen = QiwiPalette.Kiwi

val DarkQiwiColors = QiwiColors(
    background = QiwiPalette.Graphite,
    surface = QiwiPalette.Layer1,
    surfaceRaised = QiwiPalette.Layer2,
    neutralContainer = QiwiPalette.Layer3,
    textPrimary = QiwiPalette.Ink,
    textSecondary = QiwiPalette.Mist,
    accent = QiwiPalette.Kiwi,
    onAccent = Color(0xFF0F1A02),
    accentText = QiwiPalette.Kiwi,
    accentSoft = Color(0xFF1F2A14),
    error = Color(0xFFFF6B60),
    onError = Color(0xFF2A0603),
    errorContainer = Color(0xFF2E1513),
    warning = Color(0xFFFFB547),
    onWarning = Color(0xFF2A1A00),
    warningContainer = Color(0xFF2E2414),
    success = Color(0xFF8CD98F),
    successContainer = Color(0xFF16291A),
    info = Color(0xFF7CC4FF),
    infoContainer = Color(0xFF14222F),
    outline = Color(0xFF353A40),
    focus = QiwiPalette.Kiwi,
    seed = Color(0xFFF4FCE3),
    glow = QiwiPalette.Hairline,
    backdropTint = Color(0xFF16200E),
    isDark = true,
    border = QiwiPalette.Hairline,
    warm = QiwiPalette.Ember,
    warmSoft = Color(0xFF33201A),
    scrim = Color(0x8C0D0E10),
)

val LightQiwiColors = QiwiColors(
    background = Color(0xFFF5F6F4),
    surface = Color(0xFFFFFFFF),
    surfaceRaised = Color(0xFFF0F2EF),
    neutralContainer = Color(0xFFE4E7E3),
    textPrimary = Color(0xFF121416),
    textSecondary = Color(0xFF5B636B),
    accent = Color(0xFF8CCB3A),
    onAccent = Color(0xFF0F1A02),
    accentText = QiwiPalette.KiwiDeep,
    accentSoft = Color(0xFFEAF6DA),
    error = Color(0xFFC62828),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFBE3E1),
    warning = Color(0xFF9A5B00),
    onWarning = Color(0xFFFFFFFF),
    warningContainer = Color(0xFFFFEBCC),
    success = Color(0xFF2E7D32),
    successContainer = Color(0xFFDDF3D8),
    info = Color(0xFF1565C0),
    infoContainer = Color(0xFFDCEBFA),
    outline = Color(0xFFCDD2CC),
    focus = QiwiPalette.KiwiDeep,
    seed = Color(0xFFF4FCE3),
    glow = Color(0xFFE2E5E1),
    backdropTint = Color(0xFFE6F3D3),
    isDark = false,
    border = Color(0xFFE2E5E1),
    warm = Color(0xFFC2541A),
    warmSoft = Color(0xFFFCE6DA),
    scrim = Color(0x8C0D0E10),
)

val LocalQiwiColors = staticCompositionLocalOf { DarkQiwiColors }

/** Alvo mínimo de toque (≥ 48dp). */
val MinTouchTarget = 48.dp

/** Raios: 24 nos cards grandes, 20 no mosaico, 16 nos médios, pílula nos botões. */
object QiwiShapes {
    val cardLarge = RoundedCornerShape(20.dp)
    val card = RoundedCornerShape(16.dp)
    val tile = RoundedCornerShape(16.dp)
    val pill = RoundedCornerShape(50)
    val chip = RoundedCornerShape(12.dp)
}

/** Espaçamentos (grade de 4 dp). */
object QiwiSpacing {
    val xxs = 4.dp
    val xs = 8.dp
    val sm = 12.dp
    val md = 16.dp
    val lg = 20.dp
    val xl = 24.dp
    val xxl = 32.dp
    /** Margem lateral das telas. */
    val gutter = 16.dp
    /** Espaço reservado sob o conteúdo para a barra flutuante. */
    val navClearance = 96.dp
}

/** Durações do movimento sutil. */
object QiwiMotion {
    const val ENTER_MS = 200
    const val PROGRESS_MS = 600
    const val PRESS_SCALE = 0.97f
}

private fun QiwiColors.toColorScheme(): ColorScheme = if (isDark) {
    darkColorScheme(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = accentSoft,
        onPrimaryContainer = accentText,
        secondary = textSecondary,
        onSecondary = background,
        secondaryContainer = neutralContainer,
        onSecondaryContainer = textPrimary,
        tertiary = info,
        background = Color.Transparent,
        onBackground = textPrimary,
        surface = Color.Transparent,
        onSurface = textPrimary,
        surfaceVariant = surfaceRaised,
        onSurfaceVariant = textSecondary,
        surfaceContainerLowest = background,
        surfaceContainerLow = surface,
        surfaceContainer = surface,
        surfaceContainerHigh = surfaceRaised,
        surfaceContainerHighest = neutralContainer,
        error = error,
        onError = onError,
        errorContainer = errorContainer,
        outline = outline,
        outlineVariant = border,
    )
} else {
    lightColorScheme(
        primary = accentText,
        onPrimary = Color.White,
        primaryContainer = accentSoft,
        onPrimaryContainer = accentText,
        secondary = textSecondary,
        onSecondary = Color.White,
        secondaryContainer = neutralContainer,
        onSecondaryContainer = textPrimary,
        tertiary = info,
        background = Color.Transparent,
        onBackground = textPrimary,
        surface = Color.Transparent,
        onSurface = textPrimary,
        surfaceVariant = surfaceRaised,
        onSurfaceVariant = textSecondary,
        surfaceContainerLowest = background,
        surfaceContainerLow = surface,
        surfaceContainer = surface,
        surfaceContainerHigh = surfaceRaised,
        surfaceContainerHighest = neutralContainer,
        error = error,
        onError = onError,
        errorContainer = errorContainer,
        outline = outline,
        outlineVariant = border,
    )
}

private fun qiwiTypography(): Typography {
    val base = Typography()
    return base.copy(
        displayLarge = base.displayLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-1).sp),
        displayMedium = base.displayMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.8).sp),
        displaySmall = base.displaySmall.copy(fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.6).sp),
        headlineLarge = base.headlineLarge.copy(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
        headlineMedium = base.headlineMedium.copy(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp),
        headlineSmall = base.headlineSmall.copy(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold),
        labelMedium = base.labelMedium.copy(fontWeight = FontWeight.Medium),
        labelSmall = base.labelSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp),
        bodySmall = base.bodySmall.copy(lineHeight = 18.sp),
    )
}

/** Estilos extras da hierarquia (rótulo em caixa-alta e números grandes tabulares). */
object QiwiType {
    /** Rótulo pequeno em caixa-alta com tracking (use com texto já em maiúsculas). */
    val overline = androidx.compose.ui.text.TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp)
    /** Número grande (tempo, temperatura). */
    val metricLarge = androidx.compose.ui.text.TextStyle(fontSize = 40.sp, lineHeight = 44.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-1).sp, fontFeatureSettings = "tnum")
    val metric = androidx.compose.ui.text.TextStyle(fontSize = 26.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp, fontFeatureSettings = "tnum")
    val metricSmall = androidx.compose.ui.text.TextStyle(fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")
}

private val qiwiShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun QiwiTheme(mode: ThemeMode = ThemeMode.DARK, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val colors = if (dark) DarkQiwiColors else LightQiwiColors
    val context = androidx.compose.ui.platform.LocalContext.current
    val activity = generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
        .filterIsInstance<androidx.activity.ComponentActivity>().firstOrNull()
    // SystemBarStyle.auto follows the device; the app can independently be light or dark.
    androidx.compose.runtime.SideEffect {
        val style = if (dark) androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            else androidx.activity.SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        activity?.enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }
    CompositionLocalProvider(LocalQiwiColors provides colors) {
        MaterialTheme(
            colorScheme = colors.toColorScheme(),
            typography = qiwiTypography(),
            shapes = qiwiShapes,
            content = content,
        )
    }
}

object QiwiTheme {
    val colors: QiwiColors
        @Composable get() = LocalQiwiColors.current
}


/** Fonte de números tabulares para métricas (larguras iguais, não "pulam" ao atualizar). */
val TabularNumbers = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum")
