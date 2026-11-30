package com.hmx.assistant.calls

import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.hmx.assistant.MaxApp

/** The location of the "reply" in the owner's notification: Register in the list and not export; the original reply text is given to [OwnerAskNotifier.deliver]. */
class OwnerReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != OwnerAskNotifier.ACTION_REPLY) return
        val app = context.applicationContext as? MaxApp ?: return
        val reply = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(OwnerAskNotifier.KEY_REPLY)?.toString()
        OwnerAskNotifier.deliver(app, app.ownerQuestions, intent.getStringExtra(OwnerAskNotifier.EXTRA_TOKEN), reply,
            intent.getStringExtra(OwnerAskNotifier.EXTRA_CONVERSATION))
    }
}
