package app.qiwi.q2.android.catalog

import android.graphics.Color
import android.os.Build
import android.webkit.WebSettings
import android.webkit.WebView

/**
 * Aparência dos WebViews de catálogo (visível e oculto). O tema do app é ESCURO (parent android:Theme.Material),
 * e a partir do Android 10 o WebView em modo automático ESCURECE/INVERTE páginas sem suporte a tema escuro
 * (FORCE_DARK_AUTO segue o tema do app): texto escuro sobre fundo escuro = "tela preta". Aqui: fundo branco opaco,
 * sem escurecimento forçado e sem inversão, e a página enxerga prefers-color-scheme: light.
 */
object WebAppearance {
    const val BACKGROUND = Color.WHITE

    @Suppress("DEPRECATION")
    fun apply(wv: WebView) {
        wv.setBackgroundColor(BACKGROUND)
        if (Build.VERSION.SDK_INT >= 29) {
            runCatching { wv.settings.forceDark = WebSettings.FORCE_DARK_OFF }
        }
    }
}
