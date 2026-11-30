package com.hmx.assistant.selfcheck

import com.hmx.assistant.core.selfcheck.Advice
import com.hmx.assistant.core.selfcheck.CheckOutcome

/**
 * The conclusion of "home screen undisturbed". When the virtual screen does not have its own focus (under Android 14, or the system does not give this flag),
 * Keystrokes and inputs may fall to the home screen, and the tasks at the top of the home screen will change accordingly. This is a known system limitation: write down the changed nodes truthfully,
 * However, according to the partial support report, the recommendation is the same as that of the virtual screen; it is considered a failure if it has independent focus and is still passive.
 */
internal object MainScreenOutcome {
    fun of(changed: List<String>, focusShared: Boolean, who: String): CheckOutcome {
        if (changed.isEmpty()) return CheckOutcome.pass("top task unchanged ($who stayed on top)")
        val detail = "top task changed during: ${changed.joinToString()}"
        return if (focusShared) CheckOutcome.partial("$detail (virtual display has no own focus)", Advice.FocusShared)
        else CheckOutcome.fail(detail, Advice.MainScreenChanged)
    }
}
