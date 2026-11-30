package com.hmx.assistant.cap.phone.setup

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The task requires using a mobile phone and the built-in assistant is not running. Raise your hand: the conversation page puts a line "Go to settings" below the question and answer round.
 * Web page and file tasks will not encounter this. Create a copy by [com.hmx.assistant.cap.phone.PhoneServices], shared between tasks and conversation pages.
 */
class PhoneSetupPrompt(context: Context) {
    /** The run where the phone is found to be not ready: the conversation it is in, and (when the running record can be opened) its number; the conversation page will hang the prompt under that wheel accordingly. */
    data class Need(val conversationId: String?, val runId: String?)

    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _needed = MutableStateFlow<Need?>(null)
    val needed: StateFlow<Need?> = _needed.asStateFlow()

    fun request(conversationId: String?, runId: String?) {
        _needed.value = Need(conversationId, runId)
    }

    fun clear() {
        _needed.value = null
    }

    /** It will automatically enter the boot when you open it for the first time; it will no longer automatically enter after viewing it (completed or clicking "Later"). */
    fun guideSeen(): Boolean = prefs.getBoolean(SEEN, false)

    fun markGuideSeen() {
        prefs.edit().putBoolean(SEEN, true).apply()
    }

    private companion object {
        const val PREFS = "phone_setup"
        const val SEEN = "guide_seen"
    }
}
