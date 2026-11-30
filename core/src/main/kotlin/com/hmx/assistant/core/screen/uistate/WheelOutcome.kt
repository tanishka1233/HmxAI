package com.hmx.assistant.core.screen.uistate

/**
 * The result of turning the wheel to a value. [reached] arrived; [value] The value displayed at the moment (cannot be read as null), [from] The value displayed at the beginning; [attempts] How many actions have been performed
 * (Input, scroll, and drag each count once); [method] The last method used: text (direct input), actions (barrier-free scrolling), drag (drag);
 * [error] Reasons for not arriving (ref_expired, not_a_wheel, unknown_value, at_end, not_moving, not_reached...), [hint] Supplementary description of the port.
 */
data class WheelOutcome(
    val reached: Boolean,
    val value: String?,
    val from: String?,
    val attempts: Int,
    val method: String,
    val error: String? = null,
    val hint: String? = null,
)
