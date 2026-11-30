package com.hmx.assistant.teach

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.hmx.assistant.MaxApp

/** Pause, continue, end, abandon on notifications. */
class TeachReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? MaxApp ?: return
        if (!app.teachReady) return
        when (intent.action) {
            TeachNotifier.PAUSE -> app.teach.pause()
            TeachNotifier.RESUME -> app.teach.resume()
            TeachNotifier.END -> app.teach.end()
            TeachNotifier.DISCARD -> app.teach.discard()
        }
    }
}
