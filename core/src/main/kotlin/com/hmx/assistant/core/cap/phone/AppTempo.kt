package com.hmx.assistant.core.cap.phone

/**
 * Which rhythm does a App actually operate in the task: the global gear of "Operation Rhythm" in the settings and the results analyzed by application coverage
 * (See the By-App list in [OperatingPace] and app settings). And App two-state [com.hmx.assistant.core.screen.uistate.PlacePace] in knowledge
 * Separate: The knowledge only says "this App limits the browsing speed" ([AppTempo.CAREFUL]), there is no "fast" - the speed comes from the user's settings.
 */
enum class AppTempo {
    /** Fast: In this App, there is no pause between actions, typing is done once, and there is no upper limit on the number of screens. */
    FAST,
    /** Standard: Stay on the same screen for a short while, change screens for a little longer, and type paragraph by paragraph. */
    NORMAL,
    /** Like people/limit browsing speed: pause longer, read by word count, type slower. */
    CAREFUL;

    companion object {
        /** App The pace value of the knowledge header (`careful`; not written or recognized as [NORMAL]). */
        fun of(value: String?): AppTempo = if (value == "careful") CAREFUL else NORMAL
    }
}
