package com.hmx.assistant.voicecall

/** Which conversation should a call hang on: each time it is opened, it must fall into the same conversation, so that the previous call can be answered. */
object VoiceCallConversation {
    /**
     * [showing] is the conversation currently open on the chat page. The task session sent by the foreground ([parentOf] is the one that derives the foreground session) does not answer the call and picks up its foreground session;
     * When the chat page is blank and the new conversation [claim] occupies the next one (the chat page also stops at this one), it will still be the same one when it is opened next time, and a new one will not be opened every time.
     */
    fun pick(showing: String?, parentOf: (String) -> String?, claim: () -> String): String =
        showing?.let { parentOf(it) ?: it } ?: claim()
}
