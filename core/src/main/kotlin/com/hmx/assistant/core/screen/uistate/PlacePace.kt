package com.hmx.assistant.core.screen.uistate

/** Site knowledge, App knowledge `pace` talks about this website or App requirements for browsing speed (for the rhythm in App, see [com.hmx.assistant.core.cap.phone.AppPacing]). */
enum class PlacePace {
    /** There is no special statement. */
    NORMAL,
    /** This website or App limits the browsing speed (you will be blocked if you browse too fast or too much): each page will be paused longer, pages viewed in one task, and the screen will be smaller. */
    CAREFUL;

    companion object {
        /** The value of the site knowledge header (`careful`; not written as null). */
        fun of(value: String?): PlacePace = if (value == "careful") CAREFUL else NORMAL
    }
}
