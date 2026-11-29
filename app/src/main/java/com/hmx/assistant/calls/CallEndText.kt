package com.hmx.assistant.calls

/**
 * 通话怎么结束的固定说法:写进通话记录的 `result`,记录页按它换成界面语言(见 `localizedCallResult`)。
 * 写的地方和认的地方共用这些常量,改字不会让记录页悄悄认不出来;已存的旧记录也是这些原文,所以文字不要随意改。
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
