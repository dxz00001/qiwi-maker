package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.SafeDownloader
import okhttp3.Dns
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException

class PublicDownloadDnsTest {
    private fun address(vararg bytes: Int) = InetAddress.getByAddress(bytes.map(Int::toByte).toByteArray())
    private val public = address(8, 8, 8, 8)
    private fun resolver(lookup: (String) -> List<InetAddress>) = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> = lookup.invoke(hostname)
    }

    private fun assertRefused(vararg answers: InetAddress) {
        val dns = SafeDownloader.publicDns(resolver { answers.toList() })
        try {
            dns.lookup("public-download.example")
            fail("Private or mixed DNS answers must be refused before connecting")
        } catch (_: UnknownHostException) { }
    }

    @Test fun privateAndMixedAnswersCannotBypassTheUrlHostCheck() {
        val private = listOf(address(127, 0, 0, 1), address(10, 0, 0, 7), address(172, 16, 0, 1),
            address(192, 168, 1, 10), address(169, 254, 169, 254), address(100, 64, 0, 1),
            address(0, 0, 0, 0), address(224, 0, 0, 1), address(255, 255, 255, 255))
        private.forEach { assertRefused(it); assertRefused(public, it) }
        assertRefused()
    }

    @Test fun publicAnswersAreReturnedWithoutASecondDnsLookup() {
        var lookups = 0
        val ipv6 = address(0x26, 0x06, 0x47, 0, 0x47, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0x11, 0x11)
        val answers = listOf(public, ipv6)
        val dns = SafeDownloader.publicDns(resolver { lookups++; answers })
        assertSame(answers, dns.lookup("public-download.example"))
        assertEquals(1, lookups)
    }

    @Test fun literalLocalHostsDoNotEvenReachTheResolver() {
        val dns = SafeDownloader.publicDns(resolver { fail("Local hosts must be rejected before resolution"); emptyList() })
        for (host in listOf("localhost", "printer.local", "127.1", "0x7f.1", "192.168.1.1")) {
            try { dns.lookup(host); fail(host) } catch (_: UnknownHostException) { }
        }
    }

    @Test fun ipv6LocalAndPrivateNat64AnswersAreBlockedWithoutBreakingPublicNat64() {
        assertRefused(address(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1))
        assertRefused(address(0xfc, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1))
        val prefix = listOf(0x00, 0x64, 0xff, 0x9b, 0, 0, 0, 0, 0, 0, 0, 0)
        val private = address(*(prefix + listOf(192, 168, 1, 1)).toIntArray())
        val public = address(*(prefix + listOf(8, 8, 8, 8)).toIntArray())
        assertRefused(private)
        assertEquals(listOf(public), SafeDownloader.publicDns(resolver { listOf(public) }).lookup("public-download.example"))
    }
}
