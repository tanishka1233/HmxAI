package com.hmx.assistant.proactive

/**
 * Please do something else if the monitoring is still not connected after rebinding the system. Pure logic, [ProactiveRuntime] just do it.
 *
 * "Please system rebind" is only effective for monitors whose system remembers "pause", that is, MAX has asked it to unbind itself (lock screen, completely exit).
 * The system itself is not bound, and this request has no effect: some systems refuse to bind the listener when App is not running and does not allow it to start automatically, and will not try again.
 * (This is the case after booting and after the process is forcibly stopped); after the user opens MAX, the monitoring is authorized, not connected, and is not in "pause", and cannot be connected no matter how hard it is requested.
 * At this time, first press the component name to ask the system to unbind it once - it will enter "pause" - and then rebind it, and the system will actually bind it; MAX It is running at the moment and can be bound.
 *
 * Only do it when these are true: under guard, not locked (it should not be connected when locked), not connected, and the notification rights are still there;
 * And the system has an interface for unbinding by component name (starting from [SDK_BY_NAME]. There is no solution for earlier systems, so we have to wait for the system to bind itself.
 * It doesn't hurt to do this one more time when the system is just tying slowly: the time it is tying is completed as usual; the callback that has already been tied but is just connected will come later.
 * It will be disconnected and reconnected multiple times, and the repeated blocks will be removed and reconnected during recollection.
 */
object ListenerReconnect {
    /** Please wait this long before reconnecting; it takes less than a second to connect normally. */
    const val WAIT_MS = 3_000L
    /** The interface to unbind by component name is available starting from this system version. */
    const val SDK_BY_NAME = 34

    enum class Step {
        /** Do nothing. */
        None,
        /** Please press the component name to unbind the system, and then rebind it. */
        Reregister,
    }

    fun next(watching: Boolean, locked: Boolean, connected: Boolean, authorized: Boolean, sdk: Int): Step =
        if (watching && !locked && !connected && authorized && sdk >= SDK_BY_NAME) Step.Reregister else Step.None
}
