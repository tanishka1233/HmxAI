package com.hmx.assistant.voice

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.speech.RecognitionService

/**
 * Maintain an open service connection during identification so that the identification service can use the caller's foreground capabilities.
 * Here we only wait for the connection notification and do not call the Binder protocol of the service; the identification itself is still handed over to SpeechRecognizer.
 */
internal class SpeechServiceLease(
    private val binder: Binder,
    private val onReady: () -> Unit,
    private val onUnavailable: () -> Unit,
) : AutoCloseable {
    /** Thin interface to platform connectivity; lifecycle can be tested without relying on system objects. */
    interface Binder {
        fun bind(onConnected: () -> Unit, onUnavailable: () -> Unit): Boolean
        fun unbind()
    }

    private val lock = Any()
    private var started = false
    private var binding = false
    private var accepted = false
    private var closed = false
    private var unbound = false
    private var ready = false
    private var pendingReady = false
    private var pendingUnavailable = false

    /**
     * Each connection is initiated only once. false means it is not bound, the caller uses the normal identification path, and no additional invalidation notification is sent here.
     * bind The callback that arrives synchronously waits for it to return successfully before handing it over to the caller, so as to avoid starting the identification of failed binding first.
     */
    fun start(): Boolean {
        synchronized(lock) {
            if (closed) return false
            if (started) return binding || accepted
            started = true
            binding = true
        }
        val bound = try {
            binder.bind(::connected, ::unavailable)
        } catch (_: Exception) {
            false
        }
        val cleanup = synchronized(lock) {
            binding = false
            accepted = bound
            if (!bound) closed = true
            closed && takeUnbind()
        }
        if (cleanup) unbindQuietly()
        if (bound) {
            val failed = synchronized(lock) { pendingUnavailable }
            if (failed) unavailable() else {
                val notifyReady = synchronized(lock) { pendingReady }
                if (notifyReady) connected()
            }
        }
        return bound
    }

    private fun connected() = synchronized(lock) {
        if (closed || pendingUnavailable || ready) return@synchronized
        if (binding) {
            pendingReady = true
            return@synchronized
        }
        ready = true
        // Callbacks and close are serialized; the caller can also reentrant within the callback close.
        try {
            onReady()
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    private fun unavailable() {
        val cleanup = synchronized(lock) {
            if (closed) return
            if (binding) {
                pendingUnavailable = true
                return
            }
            closed = true
            takeUnbind()
        }
        if (cleanup) unbindQuietly()
        onUnavailable()
    }

    override fun close() {
        val cleanup = synchronized(lock) {
            if (closed) return
            closed = true
            // bind cannot unbind in advance before returning: it may not have registered the connection yet. It will be done by start after returning.
            takeUnbind()
        }
        if (cleanup) unbindQuietly()
    }

    /** Only called within the lock; even if the initial binding returns false or throws an error, the connection registration will be cleared once. */
    private fun takeUnbind(): Boolean {
        if (!started || binding || unbound) return false
        unbound = true
        return true
    }

    private fun unbindQuietly() {
        try {
            binder.unbind()
        } catch (_: Exception) {
            // If the registration is not successful, the service has disappeared, etc., it is considered to have been dealt with, and there will be no repeated unbundling.
        }
    }

    companion object {
        /** Only holds connections to public services that the caller has the right to bind; does not apply for permissions and does not change system configuration. */
        fun forService(
            context: Context,
            service: ComponentName,
            onReady: () -> Unit,
            onUnavailable: () -> Unit,
        ): SpeechServiceLease? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
            return try {
                val app = context.applicationContext
                val info = app.packageManager.getServiceInfo(service, 0)
                if (!info.exported) return null
                val permission = info.permission
                if (!permission.isNullOrEmpty() && app.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) return null
                SpeechServiceLease(ServiceBinder(app, service), onReady, onUnavailable)
            } catch (_: Exception) {
                null
            }
        }
    }

    @android.annotation.TargetApi(Build.VERSION_CODES.R)
    private class ServiceBinder(private val context: Context, private val service: ComponentName) : Binder {
        private var connected: (() -> Unit)? = null
        private var unavailable: (() -> Unit)? = null
        private val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) { connected?.invoke() }
            override fun onServiceDisconnected(name: ComponentName?) { unavailable?.invoke() }
            override fun onNullBinding(name: ComponentName?) { unavailable?.invoke() }
            override fun onBindingDied(name: ComponentName?) { unavailable?.invoke() }
        }

        override fun bind(onConnected: () -> Unit, onUnavailable: () -> Unit): Boolean {
            connected = onConnected
            unavailable = onUnavailable
            return context.bindService(Intent(RecognitionService.SERVICE_INTERFACE).setComponent(service), connection,
                Context.BIND_AUTO_CREATE or Context.BIND_INCLUDE_CAPABILITIES)
        }

        override fun unbind() {
            // Even if the system's unbinding throws an error, the late callback will not be allowed to hold the session again.
            connected = null
            unavailable = null
            context.unbindService(connection)
        }
    }
}
