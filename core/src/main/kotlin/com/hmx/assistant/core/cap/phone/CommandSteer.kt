package com.hmx.assistant.core.cap.phone

/**
 * When the system command does something that the specialized tool does (click, slide, type, press keys, open App), the result will remind you to switch back to that tool: the specialized tool does it on the screen of MAX,
 * The effect will be verified after completion. The input sent by shell will not be verified. The first time you are reminded, it will still be executed; after this task is reminded, commands to do these types of things will not be executed.
 * Just reply to that reminder ([refuses]). Sharing text with shell will never be executed, pointing to the tool for sharing text. Commands such as checking status and reading settings are not affected.
 *
 * Typing ([Purpose.Type]) exception: Flutter/WebView and other self-drawn interface hidden input boxes, accessible node actions cannot be written in, only shell `input text`
 * Can be written; typing itself is also the safest and can be read back for verification, so multiple executions are allowed and will not be rejected due to [steered] (#371).
 */
internal object CommandSteer {
    enum class Purpose(val feedbackKey: String) {
        Gesture("system_command.use_tap"), Type("system_command.use_type"), Key("system_command.use_key"), Launch("system_command.use_launch"),
        Share("system_command.use_share"),
    }

    /** The commands of [purpose] will not be executed this time: sharing will not be executed; the rest will not be executed after this task has been reminded ([steered]) - the exception is typing ([Type]), multiple times are allowed. */
    fun refuses(purpose: Purpose?, steered: Boolean): Boolean =
        purpose == Purpose.Share || (purpose != null && purpose != Purpose.Type && steered)

    /** Each subcommand of `input …` in the command (can be preceded by input source and -d screen number). */
    private val INPUT = Regex("""(?:^|[;&|(\s])input\s+(?:(?:touchscreen|touchpad|keyboard|mouse|stylus|trackball|dpad|gamepad|joystick|rotaryencoder|touchnavigation)\s+)?(?:-d\s+\S+\s+)?([a-z]+)""")
    private val LAUNCH = Regex("""(?:^|[;&|(\s])(?:am\s+(?:start|start-activity)\b|cmd\s+activity\s+start(?:-activity)?\b|monkey\s+(?:.*\s)?-p\s)""")
    private val GESTURES = setOf("tap", "swipe", "draganddrop", "motionevent", "press", "roll")
    /** What is enabled is sharing: action write all (android.intent.action.SEND) or just write -a SEND. */
    private val SHARE = Regex("""(?:android\.intent\.action\.SEND|-a\s+["']?SEND)(?![A-Za-z_])""")
    /** What is being shared is a file (with STREAM): the tool for sharing text cannot be used, and it will be counted as a normal startup. */
    private const val STREAM = "android.intent.extra.STREAM"

    /**
     * What kind of specialized tool does the command emulate; neither is null. When typing and clicking are in the same command, they are counted as typing (what I want to talk about is what to use when typing);
     * Share text comes first: it is never executed.
     */
    fun purpose(command: String): Purpose? {
        val subs = INPUT.findAll(command).map { it.groupValues[1] }.toSet()
        val launches = LAUNCH.containsMatchIn(command)
        return when {
            launches && SHARE.containsMatchIn(command) && STREAM !in command -> Purpose.Share
            "text" in subs -> Purpose.Type
            subs.any { it in GESTURES } -> Purpose.Gesture
            subs.any { it == "keyevent" || it == "keycombination" } -> Purpose.Key
            launches -> Purpose.Launch
            else -> null
        }
    }
}
