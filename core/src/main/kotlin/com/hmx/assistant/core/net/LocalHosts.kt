package com.hmx.assistant.core.net

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Is the address on the local machine or local area network? Only look at the address itself, without domain name resolution.
 * - [isLocal](strict): This machine (localhost, 127.0.0.0/8, ::1), private network segment (10/8, 172.16/12, 192.168/16, IPv6's fc00::/7),
 * Link-local (169.254/16, fe80::/10) and `.local` names. Used to determine whether the plain text http is safe or not.
 * - [bypassesProxy](looser): The direct connection address is still the same when using a network proxy - [isLocal] In addition to [isLocal], there are also host names without dots (machine names in the LAN),
 * Commonly used suffixes for LAN (`.lan`, `.home.arpa`, `.internal`) and carrier-grade NAT shared network segment 100.64/10 (networking tools often divide devices into this segment).
 * Most of the model service agents running on this machine and LAN cannot reach them, so they are connected directly.
 */
object LocalHosts {
    fun isLocal(host: String): Boolean {
        val h = normalize(host)
        if (h.isEmpty()) return false
        if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local")) return true
        ipv4(h)?.let { (a, b) -> return privateIpv4(a, b) }
        if (':' in h) {
            // The complete way of writing ::1 is also a native loopback
            if (h == "::1" || h == "0:0:0:0:0:0:0:1") return true
            // ::ffff:a.b.c.d is IPv4-mapped IPv6, judge by the section IPv4 inside; native model services are often written like this
            if (h.startsWith("::ffff:")) {
                val (a, b) = ipv4(h.removePrefix("::ffff:")) ?: return false
                return privateIpv4(a, b)
            }
            val first = h.substringBefore(':').toIntOrNull(16) ?: return false
            return first and 0xfe00 == 0xfc00 || first and 0xffc0 == 0xfe80
        }
        return false
    }

    private fun privateIpv4(a: Int, b: Int) =
        a == 127 || a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254)

    /**
     * Is it the CGNAT network segment 100.64/10 commonly used by this machine, LAN, or networking tools?
     * Tailscale This kind of VPN assigns this address to the device, the traffic has been encrypted at the network layer, and the plain text http is also safe;
     * Therefore, judgments such as "whether plaintext http is acceptable" treat it as a private address. Recognize this paragraph more than [isLocal].
     */
    fun isPrivateOrMesh(host: String): Boolean {
        if (isLocal(host)) return true
        val h = normalize(host)
        if (h.isEmpty()) return false
        ipv4(h)?.let { (a, b) -> return a == 100 && b in 64..127 }
        if (h.startsWith("::ffff:")) {
            val (a, b) = ipv4(h.removePrefix("::ffff:")) ?: return false
            return a == 100 && b in 64..127
        }
        return false
    }

    /** When using a network proxy, the host is still directly connected. */
    fun bypassesProxy(host: String): Boolean {
        if (isLocal(host)) return true
        val h = normalize(host)
        if (h.isEmpty()) return false
        if (PROXY_SUFFIXES.any { h.endsWith(it) }) return true
        ipv4(h)?.let { (a, b) -> return a == 100 && b in 64..127 }
        if (':' in h) return false
        return '.' !in h
    }

    /** Plain text http, address that is not on the local machine or LAN: Key, and conversations will be transmitted unencrypted on the Internet. Addresses you don't recognize don't count. */
    fun unencryptedRemote(url: String): Boolean {
        val u = url.trim().toHttpUrlOrNull() ?: return false
        return !u.isHttps && !isLocal(u.host)
    }

    private val PROXY_SUFFIXES = listOf(".lan", ".home.arpa", ".internal")

    /**
     * The browser's direct connection rules (the same set of [bypassesProxy], written in a format recognized by the browser kernel); the local address kernel is inherently directly connected,
     * Hostnames without dots are managed by Simple Hostname Direct.
     */
    val BYPASS_RULES: List<String> = listOf(
        "localhost", "*.localhost", "*.local", "*.lan", "*.home.arpa", "*.internal",
        "127.0.0.0/8", "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16", "100.64.0.0/10",
        "fc00::/7", "fe80::/10",
    )

    /** no_proxy: Comma-separated host, suffix, and network segment for the command line tool (tools that do not recognize network segments will recognize at least the first three). */
    const val NO_PROXY = "localhost,127.0.0.1,::1,127.0.0.0/8,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,169.254.0.0/16,100.64.0.0/10," +
        "fc00::/7,fe80::/10,.localhost,.local,.lan,.home.arpa,.internal"

    private fun normalize(host: String) = host.trim().trimStart('[').trimEnd(']').trimEnd('.').lowercase()

    /** Dot the first two segments of a four-segment IPv4; instead of IPv4 it is null. */
    private fun ipv4(h: String): Pair<Int, Int>? {
        val parts = h.split('.')
        if (parts.size != 4) return null
        val n = parts.map { p -> p.toIntOrNull()?.takeIf { p.isNotEmpty() && p.all(Char::isDigit) && it in 0..255 } ?: return null }
        return n[0] to n[1]
    }
}
