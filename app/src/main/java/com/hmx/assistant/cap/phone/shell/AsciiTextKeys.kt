package com.hmx.assistant.cap.phone.shell

/** Synchronizes the results of keyboard injection with the ASCII range; control characters may trigger other actions in the editor and are not entered as text. */
internal object AsciiTextKeys {
    const val NOT_SENT = 0
    const val DISPATCHED = 1
    const val UNCONFIRMED = 2

    fun supports(text: String): Boolean = text.length in 1..256 && text.all { it in ' '..'~' }
}
