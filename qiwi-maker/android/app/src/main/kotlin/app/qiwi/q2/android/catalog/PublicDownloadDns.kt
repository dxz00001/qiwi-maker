package app.qiwi.q2.android.catalog

import app.qiwi.q2.android.printer.NetworkPolicy
import okhttp3.Dns
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * URL spelling alone cannot stop a public name from resolving to the LAN. OkHttp uses these
 * exact addresses for direct routes, so check the answer before any TCP/TLS connection.
 * A user-configured HTTP proxy resolves origins itself and must enforce its own egress policy.
 */
internal class PublicDownloadDns(private val delegate: Dns) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        if (NetworkPolicy.isLanOrLoopback(hostname)) throw UnknownHostException("Refused local download host")
        val addresses = delegate.lookup(hostname)
        if (addresses.isEmpty() || addresses.any { !publicAddress(it) }) {
            throw UnknownHostException("Refused non-public DNS answer for download host")
        }
        return addresses
    }

    private fun publicAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress ||
            NetworkPolicy.isLanOrLoopback(address.hostAddress.orEmpty())) return false
        val bytes = address.address
        if (bytes.size == 4) return (bytes[0].toInt() and 255) < 224
        // The standard NAT64 prefix may embed IPv4 private addresses. Preserve public NAT64
        // answers so IPv6-only mobile networks continue to work.
        if (bytes.size == 16 && bytes.take(12) == NAT64_PREFIX) {
            return publicAddress(InetAddress.getByAddress(bytes.copyOfRange(12, 16)))
        }
        return true
    }

    private companion object {
        val NAT64_PREFIX = listOf(0x00, 0x64, 0xff, 0x9b, 0, 0, 0, 0, 0, 0, 0, 0).map(Int::toByte)
    }
}
