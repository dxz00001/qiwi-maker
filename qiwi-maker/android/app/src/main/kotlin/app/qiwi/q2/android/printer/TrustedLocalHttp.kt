package app.qiwi.q2.android.printer

import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException

/**
 * The OS permits cleartext for one non-resolving logical name, not every Internet host.
 * Only clients explicitly created for a user-selected origin can map it to a LAN address.
 * URLs used by identity checks, receipts, callers and Host routing remain the original URLs.
 */
object TrustedLocalHttp {
    const val ROUTING_HOST = "qiwi-device.invalid"

    fun clientFor(originUrl: String, base: OkHttpClient): OkHttpClient {
        val origin = originUrl.toHttpUrl()
        if (origin.isHttps) return base // TLS hostname, trust and any pinning stay untouched.
        require(origin.scheme == "http" && origin.username.isEmpty() && origin.password.isEmpty())
        val delegate = base.dns
        return base.newBuilder()
            .proxy(Proxy.NO_PROXY) // Local API keys must not be forwarded to an Internet proxy.
            // A distinct DNS object scopes pooled connections to this selected origin.
            // Preserve the caller's pool and retry policy (commands use a zero-idle pool).
            .followRedirects(false).followSslRedirects(false)
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    if (hostname != ROUTING_HOST) throw UnknownHostException("Unexpected local transport host")
                    return delegate.lookup(origin.host).filter(::isLocalAddress).ifEmpty {
                        throw UnknownHostException("Cleartext transport requires a local address")
                    }
                }
            })
            .addInterceptor { chain ->
                val request = chain.request()
                val url = request.url
                if (url.scheme != origin.scheme || url.host != origin.host || url.port != origin.port ||
                    url.username.isNotEmpty() || url.password.isNotEmpty()) {
                    throw IOException("Local transport cannot change its selected origin")
                }
                val routed = request.newBuilder().url(url.newBuilder().host(ROUTING_HOST).build())
                    .header("Host", url.toUri().rawAuthority).build()
                chain.proceed(routed).newBuilder().request(request).build()
            }.build()
    }

    private fun isLocalAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isMulticastAddress) return false
        if (address.isLoopbackAddress || address.isSiteLocalAddress || address.isLinkLocalAddress ||
            NetworkPolicy.isLocalHost(address.hostAddress.orEmpty())) return true
        val b = address.address
        // Standard NAT64 can represent a private IPv4 target on IPv6-only networks.
        if (b.size == 16 && b.take(12) == NAT64_PREFIX) return isLocalAddress(InetAddress.getByAddress(b.copyOfRange(12, 16)))
        return false
    }
    private val NAT64_PREFIX = listOf(0, 0x64, 0xff, 0x9b, 0, 0, 0, 0, 0, 0, 0, 0).map(Int::toByte)
}
