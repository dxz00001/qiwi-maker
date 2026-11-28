package app.qiwi.q2.android.slicing.local

import android.content.Context
import android.os.Build
import android.webkit.WebView

/** Lê do aparelho o que [LocalSlicerRequirements] precisa: versão do WebView e assets empacotados. */
object LocalSlicerAvailability {
    const val ASSET_DIR = LocalSlicerRequirements.ASSET_DIR

    fun check(context: Context): LocalSlicerStatus {
        val sdk = Build.VERSION.SDK_INT
        val pkg = if (sdk >= 26) runCatching { WebView.getCurrentWebViewPackage() }.getOrNull() else null
        val missing = LocalSlicerRequirements.REQUIRED_ASSETS.filter { path ->
            runCatching { context.assets.open("$ASSET_DIR/$path").close() }.isFailure
        }
        return LocalSlicerRequirements.evaluate(sdk, pkg?.packageName, pkg?.versionName, missing)
    }
}
