package com.hmx.assistant.cap.phone.shell

/**
 * Can the process be terminated when launch_app cold=true? Ending the process will also clear the status of this App on any screen.
 * So as long as it has tasks outside the MAX screen (even in the background), it will not end and will start normally.
 */
enum class ColdStart {
    RESTART, WARM, IN_USE;

    companion object {
        fun decide(taskDisplays: List<Int>, agentDisplay: Int, visibleOnMain: Boolean): ColdStart = when {
            visibleOnMain -> IN_USE
            taskDisplays.any { it != agentDisplay } -> WARM
            else -> RESTART
        }
    }
}
