package com.hmx.assistant.about

import android.net.Network
import com.hmx.assistant.download.DownloadFile
import com.hmx.assistant.download.VerifiedDownload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import javax.net.SocketFactory

/**
 * In-app update downloads, automatic downloads for binding Wi-Fi and manual downloads using the app proxy.
 * It is a thin wrapper that fixes a task key on [VerifiedDownload]: first write to `<target>.part`, then complete it and then rename it into the target file.
 * So "the target file is here" means downloading it. There is only one copy in the process (only the next one at the same time, `start` will cancel the previous one);
 * If the download is not completed after the process is killed, it will be considered a failure, and the user can try again. Voice packs and other other downloads use other key, and they will not cancel each other.
 */
class ProxiedApkDownload(
    private val http: OkHttpClient,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val downloads = VerifiedDownload(http, scope)
    @Volatile private var target: File? = null

    /**
     * Download in the order of [sources], if the previous one fails, change to the next one; after downloading from each source, go through [verify](size, digest) first,
     * Failure to pass also considers this source to have failed. When all fails, no target file will be left in the process, and the status will return to Failed. The user can try again.
     */
    @Synchronized
    fun start(
        sources: List<String>,
        file: File,
        wifi: Network? = null,
        verify: (File) -> Unit = {},
    ) {
        require(sources.isNotEmpty()) { "no download source" }
        cancel()
        target = file
        // Using Wi-Fi own DNS and socket, the connection fails after disconnection and the mobile data will not be switched to continue downloading.
        val client = wifi?.let { network ->
            wifiBoundClient(http, network.socketFactory, object : Dns {
                override fun lookup(hostname: String): List<InetAddress> = network.getAllByName(hostname).toList()
            })
        }
        // Update packages are always downloaded again: the original method is to overwrite or delete files with the same name, unlike voice packages that skip the verified ones.
        file.delete()
        downloads.start(KEY, listOf(DownloadFile(file, sources, verify)), client)
    }

    /** [file] The status of this copy: is being downloaded, has been downloaded, or failed (not downloaded, and does not have a complete file). */
    @Synchronized
    fun state(file: File): ApkDownloadState {
        val progress = downloads.progress(KEY).value
        return when {
            progress.phase == DownloadPhase.Downloading && target == file ->
                ApkDownloadState(DownloadPhase.Downloading, progress.doneBytes, progress.totalBytes)
            file.isFile -> ApkDownloadState(DownloadPhase.Ready, file.length(), file.length())
            else -> ApkDownloadState(DownloadPhase.Failed)
        }
    }

    @Synchronized
    fun cancel() {
        // Cut off the connection together and wait until you finish reading this section.
        downloads.cancel(KEY)
        target?.let { File(it.path + PART).delete() }
    }

    companion object {
        private const val PART = ".part"
        private const val KEY = "app-update"

        /** Each route (including redirection) selects a proxy based on the target, and it is prohibited to bypass Wi-Fi socket factory SOCKS. */
        internal fun wifiBoundClient(http: OkHttpClient, sockets: SocketFactory, dns: Dns): OkHttpClient {
            val delegate = http.proxySelector
            val selector = object : ProxySelector() {
                override fun select(uri: URI): List<Proxy> {
                    val proxies = http.proxy?.let { listOf(it) } ?: delegate.select(uri)
                    if (proxies.any { it.type() == Proxy.Type.SOCKS }) {
                        // IOException is retried by OkHttp during route selection, so fail without retrying.
                        throw IllegalStateException("SOCKS proxy cannot be bound to Wi-Fi")
                    }
                    return proxies
                }

                override fun connectFailed(uri: URI, address: SocketAddress, error: IOException) {
                    delegate.connectFailed(uri, address, error)
                }
            }
            return http.newBuilder().proxy(null).proxySelector(selector).socketFactory(sockets).dns(dns)
                .connectionPool(ConnectionPool()).build()
        }

        /** Download [url] to [file]: report the progress while downloading (downloaded, total, not sure the total is -1); if it is not 2xx, or the download is not complete, an error will be thrown, and the target file will not be left. */
        suspend fun fetch(http: OkHttpClient, url: String, file: File, onCall: (Call) -> Unit = {}, progress: (Long, Long) -> Unit) =
            VerifiedDownload.fetch(http, url, file, onCall, progress)
    }
}
