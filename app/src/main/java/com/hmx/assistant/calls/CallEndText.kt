package com.hmx.assistant.calls

/**
 * The fixed explanation of how the call ends: write `result` into the call record, and press it on the record page to change the interface language (see `localizedCallResult`).
 * The writing place and the recognizing place share these constants. Changing the words will not make the record page unrecognizable; the old records that have been saved also have these original texts, so do not change the text at will.
 */
internal object CallEndText {
    const val ENDED = "The call has ended"
    const val BUSY = "The other line was busy; the call ended"
    const val FAILED = "Android reported a call failure"
    const val MISSED = "Incoming call not answered"
    const val USER_HANGUP = "Hung up by the user"
    const val ANDROID_CONFIRMED = "Android confirmed the call ended"
    const val FAREWELL_ENDED = "Call wrapped up; Android hung up"
    const val MAX_DURATION_ENDED = "Time limit reached; Android hung up"
    const val HANDED_OFF_TO_DIALER = "AI stopped; the call was handed to the system dialer"
    const val ANSWER_CANCELED = "This AI answer was canceled"
}
