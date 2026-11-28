package app.qiwi.q2.android.catalog.feed

import okhttp3.OkHttpClient

/** OkHttp retains manually supplied Cookie headers on redirects; bind them to the initial origin. */
internal fun originBoundFastPathClient(client: OkHttpClient): OkHttpClient = client.newBuilder()
    .addNetworkInterceptor { chain ->
        val request = chain.request()
        val original = chain.call().request().url
        val current = request.url
        val sameOrigin = original.scheme == current.scheme && original.host == current.host && original.port == current.port
        // Network interceptors run before each actual exchange, including automatic redirects.
        chain.proceed(if (sameOrigin) request else request.newBuilder()
            .removeHeader("Cookie")
            .removeHeader("Authorization")
            .build())
    }
    .build()
