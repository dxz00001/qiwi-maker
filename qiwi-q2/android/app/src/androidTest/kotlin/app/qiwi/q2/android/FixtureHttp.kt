package app.qiwi.q2.android

import app.qiwi.q2.android.printer.TrustedLocalHttp
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/** Test fixture traffic follows production LAN policy, without a permissive test manifest. */
internal fun fixtureHttp(method: String, url: String): String {
    val base = OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false).build()
    val body = if (method == "GET" || method == "HEAD") null else "".toRequestBody()
    val request = Request.Builder().url(url).method(method, body).build()
    return TrustedLocalHttp.clientFor(url, base).newCall(request).execute().use {
        check(it.isSuccessful) { "Fixture HTTP ${it.code}" }
        requireNotNull(it.body).string()
    }
}
