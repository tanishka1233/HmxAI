package com.hmx.assistant.task

import android.util.Log
import com.hmx.assistant.cap.phone.shell.AppsAfterTask
import com.hmx.assistant.core.screen.uistate.AfterTaskMarks
import com.hmx.assistant.shell.IMikaShell

/**
 * What to do if MAX appears App on the screen at the end of the task: Leave the marked part of the model to the built-in assistant ([IMikaShell.finishDisplay]),
 * It leaves or turns off the virtual screen according to the rules ([AppsAfterTask], and then releases the virtual screen. Adjust before restoring to mute: turn off the ones that are making sounds first, so that the remaining ones will not suddenly sound when restoring.
 * When the assistant is not completed (an error occurs, the screen is not recognized), the screen is still released at the end, and the App above is turned off along with the screen.
 */
internal object AppsAfterTaskEnd {
    private const val TAG = "AppsAfterTask"

    /** The result at the end of the latest task in this process (a line of diagnostic information, only the number); it has not been null. */
    @Volatile var lastLine: String? = null
        private set

    data class Outcome(val kept: List<String>, val closed: List<String>, val note: String?) {
        /** A sentence in the running record: the keys and reasons for leaving and turning off. */
        val detail: String
            get() = listOfNotNull(
                "kept ${kept.joinToString(",").ifEmpty { "-" }}",
                "closed ${closed.joinToString(",").ifEmpty { "-" }}",
                note,
            ).joinToString("; ")

        val diagnostics: String get() = AppsAfterTask.diagnosticsLine(kept.size, closed, note)
    }

    fun finish(shell: IMikaShell, displayId: Int, marks: AfterTaskMarks?): Outcome {
        val keep = marks?.keepKeys().orEmpty().toTypedArray()
        val close = marks?.closeKeys().orEmpty().toTypedArray()
        val result = try {
            shell.finishDisplay(displayId, keep, close)
        } catch (t: Throwable) {
            Log.w(TAG, "finishDisplay failed; apps close with the display", t)
            null
        }
        val outcome = if (result == null) Outcome(emptyList(), emptyList(), "closed with the display (helper did not sort them)")
        else Outcome(
            result.getStringArray(AppsAfterTask.KEY_KEPT)?.toList().orEmpty(),
            result.getStringArray(AppsAfterTask.KEY_CLOSED)?.toList().orEmpty(),
            result.getString(AppsAfterTask.KEY_NOTE),
        )
        lastLine = outcome.diagnostics
        return outcome
    }
}
