package app.qiwi.q2.android.printer

import app.qiwi.q2.model.AppText

import app.qiwi.q2.model.Endpoint
import java.net.URI

/** Regras de rede puras (Plano §18.3): LAN-only por padrão, sem credenciais em URL. */
object NetworkPolicy {

    /** IPs/nomes que sabidamente ficam na rede local. Não faz DNS. */
    fun isLocalHost(rawHost: String): Boolean {
        val h = rawHost.trim().removePrefix("[").removeSuffix("]").lowercase()
        if (h.isEmpty()) return false
        if (h == "localhost" || h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home.arpa")) return true
        val v4 = h.split('.')
        if (v4.size == 4 && v4.all { p -> p.toIntOrNull()?.let { it in 0..255 } == true }) {
            val a = v4[0].toInt()
            val b = v4[1].toInt()
            return a == 10 || a == 127 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254) ||
                (a == 100 && b in 64..127) // CGNAT/Tailscale
        }
        if (h.contains(':')) {
            return h == "::1" || h.startsWith("fe80:") || h.startsWith("fc") || h.startsWith("fd")
        }
        return false
    }

    /**
     * Endereços que NUNCA devem ser alcançados por conteúdo web (WebView, downloads, miniaturas):
     * loopback, redes privadas, CGNAT, link-local, ULA IPv6, `.local`/localhost e formas numéricas
     * abreviadas de IPv4 ("3232235521", "0x7f.1"). Não faz DNS: nomes públicos que resolvem para a
     * LAN (DNS rebinding) não são cobertos por esta regra.
     */
    fun isLanOrLoopback(rawHost: String): Boolean {
        val h = rawHost.trim().removePrefix("[").removeSuffix("]").trimEnd('.').lowercase()
        if (h.isEmpty()) return true
        if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local")) return true
        if (h.contains(':')) return isLanIpv6(h)
        val parts = h.split('.')
        if (parts.size == 4 && parts.all { p -> p.isNotEmpty() && p.all { it.isDigit() } }) {
            val o = parts.map { it.toIntOrNull() ?: 999 }
            if (o.any { it !in 0..255 }) return true
            return isLanIpv4(o[0], o[1])
        }
        // IPv4 em forma decimal/hex/octal abreviada: navegadores aceitam; aqui é sempre recusado.
        if (parts.all { p -> p.isNotEmpty() && (p.all { it.isDigit() } || HEX_PART.matches(p)) }) return true
        return false
    }

    private val HEX_PART = Regex("0x[0-9a-f]*")
    private val MAPPED_V4 = Regex("^::ffff:(\\d+)\\.(\\d+)\\.(\\d+)\\.(\\d+)$")

    private fun isLanIpv4(a: Int, b: Int): Boolean =
        a == 0 || a == 10 || a == 127 || (a == 172 && b in 16..31) || (a == 192 && b == 168) ||
            (a == 169 && b == 254) || (a == 100 && b in 64..127)

    private fun isLanIpv6(h: String): Boolean {
        val addr = h.substringBefore('%')
        if (addr == "::1" || addr == "::") return true
        MAPPED_V4.matchEntire(addr)?.let { m ->
            return isLanIpv4(m.groupValues[1].toIntOrNull() ?: 0, m.groupValues[2].toIntOrNull() ?: 0)
        }
        if (addr.startsWith("::ffff:")) return true // outras formas de IPv4 mapeado: recusar
        val first = addr.substringBefore(':').ifEmpty { "0" }.toIntOrNull(16) ?: return true
        return (first and 0xffc0) == 0xfe80 || // link-local fe80::/10
            (first and 0xfe00) == 0xfc00 // ULA fc00::/7
    }

    /** Servidor de fatiamento: http em claro só dentro da LAN (IP privado ou .local). */
    fun slicerUrlProblem(scheme: String, host: String): String? =
        if (scheme.equals("http", ignoreCase = true) && !isLanOrLoopback(host)) {
            AppText.get("Fora da rede local o servidor precisa de https (o token não pode trafegar em claro). ") +
                AppText.get("Use o IP do PC na LAN, um nome .local ou um endereço https.")
        } else {
            null
        }

    fun isIpLiteral(rawHost: String): Boolean {
        val h = rawHost.trim().removePrefix("[").removeSuffix("]")
        val v4 = h.split('.')
        return (v4.size == 4 && v4.all { it.toIntOrNull() != null }) || h.contains(':')
    }

    /**
     * Motivo de bloqueio para conectar a [host] com LAN-only ligado; null = permitido.
     * Nomes (q2.local, minha-q2) são aceitos: só IPs públicos explícitos são recusados.
     */
    fun lanOnlyViolation(host: String, lanOnly: Boolean): String? {
        if (!lanOnly) return null
        if (isIpLiteral(host) && !isLocalHost(host)) {
            return AppText.get("O endereço {0} está fora da rede local. O QIWI Maker está em \"Somente rede local\"; use VPN privada e desative a opção em Configurações se souber o que está fazendo.", host)
        }
        return null
    }
}

/** Resolve a URL de snapshot da câmera com segurança. */
object CameraUrlResolver {
    sealed class Resolved {
        data class Ok(val url: String, val sameHost: Boolean) : Resolved()
        data class Refused(val reason: String) : Resolved()
    }

    /**
     * URLs absolutas (o adaptador já resolve) são usadas como estão; relativas
     * ("/webcam/?action=snapshot") são resolvidas contra [Endpoint.webUiBaseUrl] (porta 80).
     */
    fun resolve(endpoint: Endpoint, raw: String?, lanOnly: Boolean): Resolved {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return Resolved.Refused(AppText.get("A impressora não informou URL de snapshot."))
        val uri = try {
            if (s.startsWith("http://", ignoreCase = true) || s.startsWith("https://", ignoreCase = true)) URI(s)
            else URI(endpoint.webUiBaseUrl + "/").resolve(s)
        } catch (e: Exception) {
            return Resolved.Refused(AppText.get("URL de câmera inválida."))
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return Resolved.Refused(AppText.get("Só câmeras http(s) são suportadas."))
        if (uri.rawUserInfo != null) return Resolved.Refused(AppText.get("URL de câmera com credenciais embutidas não é aceita."))
        val host = uri.host?.removePrefix("[")?.removeSuffix("]") ?: return Resolved.Refused(AppText.get("URL de câmera sem host."))
        val same = host.equals(endpoint.host.removePrefix("[").removeSuffix("]"), ignoreCase = true)
        if (lanOnly && !same && !NetworkPolicy.isLocalHost(host)) {
            return Resolved.Refused(AppText.get("Câmera fora da rede local bloqueada pela opção \"Somente rede local\"."))
        }
        return Resolved.Ok(uri.toString(), same)
    }

    /**
     * A chave de API só acompanha o snapshot se: o host for o MESMO da impressora e, quando a
     * impressora usa TLS, a URL também for https (nunca rebaixar a chave para http em claro).
     */
    fun mayAttachApiKey(endpoint: Endpoint, url: String): Boolean {
        val uri = try { URI(url) } catch (e: Exception) { return false }
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false
        if (uri.rawUserInfo != null) return false
        val host = uri.host?.removePrefix("[")?.removeSuffix("]") ?: return false
        if (!host.equals(endpoint.host.removePrefix("[").removeSuffix("]"), ignoreCase = true)) return false
        if (endpoint.useTls && scheme != "https") return false
        return true
    }
}
