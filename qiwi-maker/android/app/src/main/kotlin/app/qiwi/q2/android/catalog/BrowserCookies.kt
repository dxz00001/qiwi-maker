package app.qiwi.q2.android.catalog

import android.webkit.CookieManager
import android.webkit.WebView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Reading cookies must never be what starts Chromium for a public HTTP request. */
internal class BrowserCookieAccess(
    private val mainDispatcher: CoroutineDispatcher,
    private val readCookie: (String) -> String?,
) {
    @Volatile private var initialized = false

    // Destroying a WebView does not unload its process-wide provider. Do not reset this on logout;
    // reads must continue consulting the live CookieManager, including after cookies are cleared.
    fun onProviderInitialized() { initialized = true }

    suspend fun forRequest(url: String): String? {
        if (!initialized) return null
        return withContext(mainDispatcher) {
            if (!initialized) null else readCookie(url)
        }
    }
}

internal object BrowserCookies {
    private val access = BrowserCookieAccess(Dispatchers.Main.immediate) { url ->
        CookieManager.getInstance().getCookie(url)
    }

    /** Call on Main only after a real requested WebView has successfully been constructed. */
    fun onWebViewCreated(view: WebView) {
        access.onProviderInitialized()
        ThumbnailLoader.browserUserAgent = view.settings.userAgentString
    }

    suspend fun forRequest(url: String): String? = try {
        access.forRequest(url)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null // Public native requests remain usable if a provider's cookie read fails.
    }
}
