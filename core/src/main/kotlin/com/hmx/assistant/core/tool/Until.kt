package com.hmx.assistant.core.tool

/**
 * After completing a certain step in a batch of actions, you have to wait before doing the next step; several items must be established at the same time. The code only performs literal comparison and does not understand the meaning:
 * [appears] The name of an element on the screen contains this character; [gone] There is no element on the screen that contains this character; [place] The front-end App package name (mobile phone) or page address, site (webpage) contains this character;
 * [stable] The interface stops and does not change. Wait until [timeoutMs] at most.
 */
data class Until(
    val appears: String? = null,
    val gone: String? = null,
    val place: String? = null,
    val stable: Boolean = false,
    val timeoutMs: Long = DEFAULT_MS,
) {
    companion object {
        const val DEFAULT_MS = 8_000L
        const val MAX_MS = 20_000L
    }
}

/**
 * The ending of waiting: [met] When the condition is established; when it is not established [stopped] Explain why you don’t wait anymore - [TIMEOUT] When the time limit is reached, or an accident is seen in advance:
 * [POPUP] The same App has an extra window (pop-up box) or the page has a pop-up box, [SYSTEM_DIALOG] The windows of other packages are covered (permissions, system dialog boxes),
 * [APP_SWITCHED] The front desk was replaced by someone else App, [NEW_MESSAGE] The user interrupted. [waitedMs] is how long we have been waiting.
 */
data class UntilOutcome(val met: Boolean, val stopped: String?, val waitedMs: Long) {
    companion object {
        const val TIMEOUT = "timeout"
        const val POPUP = "popup"
        const val SYSTEM_DIALOG = "system_dialog"
        const val APP_SWITCHED = "app_switched"
        const val NEW_MESSAGE = "new_message"
    }
}
