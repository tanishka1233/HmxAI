package com.hmx.assistant.core.net

import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import java.io.IOException
import java.lang.ref.WeakReference
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.PasswordAuthentication
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.util.concurrent.CopyOnWriteArrayList
import java.net.Authenticator as JavaAuthenticator
import okhttp3.Authenticator as OkAuthenticator

/** The mistakes made when using an online agency are separate from the mistakes made by the service provider. */
enum class ProxyFailure {
    /** Unable to connect to the proxy, or the proxy did not forward the request. */
    Unreachable,
    /** The agent asked for an account and password, but the one given was wrong (or not given). */
    AuthFailed,
}

/**
 * MAX The network proxy used for your own network connection (model adjustment, column model, account login and token exchange, downloading updates, built-in browser download).
 * [source] Each time the proxy address stored at the moment is given (the empty string is not used); cache the parsing results according to the original text, and adjust [changed] after changing the settings.
 *
 * - The OkHttp client built by [client] asks [selector] for each request: local machine, LAN address ([LocalHosts.bypassesProxy]) for direct connection, and others go through a proxy;
 * Direct connection when there is no proxy or the proxy is not applicable ([ProxyAddress.forApp] is false). Streaming replies are still read piece by piece without buffering.
 * - HTTP The agent's account and password should be brought with `Proxy-Authorization` when requested by the agent (and before building a tunnel); if the same request is rejected, it will not be retried.
 * - SOCKS The agent's account password can only be given to the one installed by [java.net.Authenticator] in the whole process: [installSocksAuth]
 * Only answer inquiries sent to the current SOCKS agent (the host and port are both correct), and nothing else will be answered.
 */
class NetProxy(private val source: () -> String) {
    private class Parsed(val raw: String, val address: ProxyAddress?)

    @Volatile private var parsed: Parsed? = null
    private val pools = CopyOnWriteArrayList<WeakReference<okhttp3.ConnectionPool>>()

    /** At this moment MAX is the proxy that your own connection is going to go through; if it is not set, written incorrectly or is not applicable, it is null. */
    fun current(): ProxyAddress? {
        val raw = runCatching(source).getOrDefault("")
        parsed?.takeIf { it.raw == raw }?.let { return it.address }
        val address = ProxyAddress.parse(raw)?.takeIf { it.forApp }
        parsed = Parsed(raw, address)
        return address
    }

    /** The proxy to connect to this host; the local machine and LAN address are directly connected (null). */
    fun proxyFor(host: String): ProxyAddress? = current()?.takeUnless { LocalHosts.bypassesProxy(host) }

    val selector: ProxySelector = Selector()

    val authenticator: OkAuthenticator = OkAuthenticator { route, response -> authenticate(route, response) }

    private fun authenticate(route: Route?, response: Response): Request? {
        // After providing the account and password, it was still rejected: No more attempts, and the caller reported "The agent's account or password is incorrect."
        if (response.request.header(PROXY_AUTHORIZATION) != null) return null
        val proxy = current() ?: return null
        if (proxy.socks || !proxy.hasCredentials) return null
        if (route != null && route.proxy.type() != Proxy.Type.HTTP) return null
        return response.request.newBuilder().header(PROXY_AUTHORIZATION, Credentials.basic(proxy.user, proxy.password)).build()
    }

    /** Press [builder] to create a client that uses the proxy settings here; its connection pool will clear idle connections when the settings are changed. */
    fun client(builder: OkHttpClient.Builder = OkHttpClient.Builder()): OkHttpClient =
        builder.proxySelector(selector).proxyAuthenticator(authenticator).build().also { pools += WeakReference(it.connectionPool) }

    /** The settings have been changed: re-parse, all idle connections are disconnected, and the next request is connected according to the new settings (ongoing requests are still completed). */
    fun changed() {
        parsed = null
        pools.removeAll { it.get() == null }
        pools.forEach { it.get()?.evictAll() }
    }

    /** SOCKS Agent's account password: Only answer inquiries sent to the current SOCKS agent. */
    val socksAuthenticator: JavaAuthenticator = object : JavaAuthenticator() {
        override fun getPasswordAuthentication(): PasswordAuthentication? =
            socksCredentials(requestingProtocol, requestingHost, requestingPort)
    }

    internal fun socksCredentials(protocol: String?, host: String?, port: Int): PasswordAuthentication? {
        val proxy = current() ?: return null
        if (!proxy.socks || !proxy.hasCredentials) return null
        if (protocol?.startsWith("SOCKS", ignoreCase = true) != true) return null
        if (host == null || !host.removeSurrounding("[", "]").equals(proxy.host, ignoreCase = true) || port != proxy.port) return null
        return PasswordAuthentication(proxy.user, proxy.password.toCharArray())
    }

    /** Install [socksAuthenticator](one per process);App and call it once at startup. */
    fun installSocksAuth() = JavaAuthenticator.setDefault(socksAuthenticator)

    private inner class Selector : ProxySelector() {
        val owner: NetProxy get() = this@NetProxy

        override fun select(uri: URI?): List<Proxy> {
            val host = uri?.host ?: return listOf(Proxy.NO_PROXY)
            return listOf(proxyFor(host)?.javaProxy() ?: Proxy.NO_PROXY)
        }

        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) = Unit
    }

    companion object {
        private const val PROXY_AUTHORIZATION = "Proxy-Authorization"

        /** The one in the product: App Connect [sharedSource] to the saved settings when starting. */
        @Volatile var sharedSource: () -> String = { "" }
        val shared: NetProxy = NetProxy { sharedSource() }

        /** The copy corresponding to the client built by [client]; other clients are null. */
        fun of(http: OkHttpClient): NetProxy? = (http.proxySelector as? Selector)?.owner

        /** Is this failure a problem with the agent: [http] left the agent when connecting to [url], and the error was in the part of connecting to the agent and passing the agent. */
        fun failure(http: OkHttpClient, url: HttpUrl, e: IOException): ProxyFailure? {
            of(http)?.proxyFor(url.host) ?: return null
            return classify(e)
        }

        /**
         * Categories of network errors when using a proxy: The proxy rejected the account and password as [ProxyFailure.AuthFailed]; Unable to connect to the proxy (rejected connection, host not found, connection timed out),
         * The proxy failed to establish a tunnel, SOCKS handshake was miscalculated [ProxyFailure.Unreachable]; problems such as interruption when reading the reply are not considered proxy problems (null).
         */
        fun classify(e: IOException): ProxyFailure? {
            val chain = generateSequence(e as Throwable) { it.cause }.take(6).toList()
            val messages = chain.map { it.message.orEmpty() }
            if (messages.any { it.contains("authenticate with proxy", true) || (it.contains("SOCKS", true) && it.contains("auth", true)) }) {
                return ProxyFailure.AuthFailed
            }
            if (messages.any { it.contains("for CONNECT", true) || it.contains("SOCKS", true) }) return ProxyFailure.Unreachable
            val connecting = chain.any {
                it is ConnectException || it is NoRouteToHostException || it is UnknownHostException ||
                    (it is SocketTimeoutException && it.message.orEmpty().contains("connect", true))
            }
            return if (connecting) ProxyFailure.Unreachable else null
        }
    }
}
