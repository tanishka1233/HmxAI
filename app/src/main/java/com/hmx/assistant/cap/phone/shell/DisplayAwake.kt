package com.hmx.assistant.cap.phone.shell

import java.lang.reflect.Method

/**
 * Keep MAX's virtual screen on. Screens built with OWN_DISPLAY_GROUP (trusted screens starting from Android 13) form a display group of their own and have their own screen pause timing;
 * The injected input does not count as a user operation, and if left alone, the screen will go to sleep when the screen time is up: the screen is no longer synthesized, the screenshot remains unchanged, and there is no response when clicking.
 * When the screen is on, it reports a user operation every [PERIOD_MS] (much shorter than the shortest screen-off time allowed by the system), and stops when the screen is released.
 * [poke] If the report cannot be made (the system does not have an interface for reporting on the screen), do not try again and use the screen shot.
 */
internal class DisplayAwake(
    /** Report a user operation for this screen; if not reported, return false. */
    private val poke: (Int) -> Boolean,
    /** Run once immediately and every [PERIOD_MS] thereafter; return to the method of stopping it. */
    private val repeat: (Runnable) -> () -> Unit,
) {
    private val running = HashMap<Int, () -> Unit>()
    @Volatile private var unavailable = false

    fun start(displayId: Int) {
        if (unavailable) return
        val cancel = repeat(Runnable { if (!poke(displayId)) giveUp() })
        synchronized(running) { running.put(displayId, cancel) }?.invoke()
        // If you fail to register for the first time giveUp, you may finish the race earlier than registration: one additional stop
        if (unavailable) stopAll()
    }

    fun stop(displayId: Int) {
        synchronized(running) { running.remove(displayId) }?.invoke()
    }

    fun stopAll() {
        synchronized(running) { running.values.toList().also { running.clear() } }.forEach { it() }
    }

    private fun giveUp() {
        unavailable = true
        stopAll()
    }

    companion object {
        const val PERIOD_MS = 4_000L
        // PowerManager.USER_ACTIVITY_EVENT_TOUCH
        const val EVENT_TOUCH = 2
        // Display.DEFAULT_DISPLAY_GROUP (hidden constant)
        private const val DEFAULT_DISPLAY_GROUP = 0

        /**
         * Do you want to report this screen: only report it if it really forms a group of its own. Checking into the default group (the group where the user's home screen is located) will keep the user's home screen alive.
         * [groupId] cannot be read as null. In this case, it is calculated whether [ownGroupFlag] is included or not when creating the screen.
         */
        fun needed(flags: Int, ownGroupFlag: Int, groupId: Int?): Boolean =
            flags and ownGroupFlag != 0 && groupId != DEFAULT_DISPLAY_GROUP

        /**
         * IPowerManager Overload `userActivity(int displayId, long time, int event, int flags)` (from Android 12);
         * Only the old one without a screen number is null: when reloaded. It is reported to the default group and will keep the user's home screen alive.
         */
        fun userActivityMethod(cls: Class<*>): Method? = cls.methods.firstOrNull {
            it.name == "userActivity" && it.parameterTypes.contentEquals(PER_DISPLAY)
        }

        private val PER_DISPLAY = arrayOf<Class<*>>(Int::class.javaPrimitiveType!!, Long::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!)
    }
}
