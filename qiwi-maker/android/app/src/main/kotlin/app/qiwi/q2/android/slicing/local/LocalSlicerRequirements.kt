package app.qiwi.q2.android.slicing.local

import app.qiwi.q2.model.AppText

/** Resultado da checagem do motor local. */
data class LocalSlicerStatus(val available: Boolean, val reason: String?, val webViewVersion: String?)

/**
 * Regras puras de disponibilidade (testáveis na JVM). A coleta dos dados do aparelho fica em
 * [LocalSlicerAvailability].
 */
object LocalSlicerRequirements {
    /**
     * O bundle é ES2022 (alvo do esbuild) com workers de módulo e métodos privados de classe.
     * Piso conservador: Chromium 94 (o primeiro com todo o ES2022 de classes). Só foi testado
     * no Chromium do Playwright; abaixo do piso, o motor fica indisponível com o motivo.
     */
    const val MIN_CHROMIUM_MAJOR = 94
    const val MIN_SDK = 26
    const val ASSET_DIR = "slicer-local"

    /** Arquivos obrigatórios em assets/slicer-local. */
    val REQUIRED_ASSETS = listOf(
        "qiwi-slice.html", "qiwi-boot.js", "qiwi-slice.js", "LICENSE-NOTICE.txt",
        "kiri/kiri-eng.js", "kiri/kiri-work.js", "kiri/kiri-pool.js",
    )

    /** "131.0.6778.39" → 131; null se não der para ler. */
    fun chromiumMajor(versionName: String?): Int? =
        versionName?.trim()?.substringBefore('.')?.toIntOrNull()

    fun evaluate(sdkInt: Int, webViewPackage: String?, webViewVersion: String?, missingAssets: List<String>): LocalSlicerStatus {
        val reason = when {
            sdkInt < MIN_SDK -> AppText.get("Android antigo demais para o fatiador do celular")
            missingAssets.isNotEmpty() -> AppText.get("Fatiador do celular incompleto nesta versão do app (faltam {0})", missingAssets.joinToString())
            webViewPackage == null -> AppText.get("Android System WebView não está instalado ou está desativado")
            (chromiumMajor(webViewVersion) ?: 0) < MIN_CHROMIUM_MAJOR ->
                AppText.get("Atualize o Android System WebView (versão {0}; precisa da {1} ou mais nova)", webViewVersion ?: AppText.get("desconhecida"), MIN_CHROMIUM_MAJOR)
            else -> null
        }
        return LocalSlicerStatus(reason == null, reason, webViewVersion)
    }
}
