package com.hmx.assistant.core.net

import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.net.URLDecoder

/**
 * A network proxy address, in the form `scheme://[user:password@]host:port`: the protocol is one of http, https, socks5, socks5h, without a path after it.
 * [toString] Without the account password, it will not be leaked when written in the log or displayed on the interface.
 */
class ProxyAddress private constructor(
    val scheme: String,
    /** Hostname or IP;IPv6 without square brackets. */
    val host: String,
    val port: Int,
    val user: String,
    val password: String,
) {
    val socks: Boolean get() = scheme == "socks5" || scheme == "socks5h"
    val hasCredentials: Boolean get() = user.isNotEmpty()

    /**
     * MAX Can my own connection (model adjustment, update, built-in browser) be able to use it? https The agent must first contact the agent itself TLS,
     * The network library used for these connections does not support it, only the commands in the container (curl, etc.) can be used.
     */
    val forApp: Boolean get() = scheme != "https"

    fun javaProxy(): Proxy = Proxy(if (socks) Proxy.Type.SOCKS else Proxy.Type.HTTP, InetSocketAddress.createUnresolved(host, port))

    /** Written for people to see: protocol, host, port, without account and password. */
    val display: String get() = "$scheme://${if (host.contains(':')) "[$host]" else host}:$port"

    override fun toString(): String = display

    companion object {
        val SCHEMES = setOf("http", "https", "socks5", "socks5h")

        /** Parse the proxy address; empty string or incorrectly written as null. */
        fun parse(text: String): ProxyAddress? {
            val v = text.trim()
            if (v.isEmpty() || v.any { it.isWhitespace() }) return null
            val u = runCatching { URI(v) }.getOrNull() ?: return null
            val scheme = u.scheme?.lowercase() ?: return null
            if (scheme !in SCHEMES) return null
            val host = u.host?.removeSurrounding("[", "]")?.takeIf { it.isNotEmpty() } ?: return null
            if (u.port !in 1..65535) return null
            if (!(u.rawPath.isNullOrEmpty() || u.rawPath == "/") || u.rawQuery != null || u.rawFragment != null) return null
            val info = u.rawUserInfo.orEmpty()
            val user = decodeCredential(info.substringBefore(':'))
            val password = decodeCredential(info.substringAfter(':', ""))
            return ProxyAddress(scheme, host, u.port, user, password)
        }

        // The plus sign in URI is a literal character and is retained during decoding.
        private fun decodeCredential(value: String): String = URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")

        /** Empty string (no proxy), or a proxy address that can be resolved. */
        fun valid(text: String): Boolean = text.isBlank() || parse(text) != null
    }
}
