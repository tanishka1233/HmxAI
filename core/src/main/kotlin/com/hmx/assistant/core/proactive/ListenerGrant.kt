package com.hmx.assistant.core.proactive

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/** The result of "Authorized by MAX Assistant". The interface only gives one sentence by category and does not show the original output of the command. */
sealed interface GrantResult {
    data object Granted : GrantResult
    /** Neither the assistant nor the paired connection is used (the command doesn't run at all). */
    data object HelperUnavailable : GrantResult
    /** The command ran, but there is still no usage rights in the system; [output] is a truncated command output, only for log use. */
    data class Refused(val output: String) : GrantResult
    /** The command did not finish running within the time limit. */
    data object TimedOut : GrantResult
}

/**
 * As shell, enable "notification usage rights" for MAX's notification monitor: it will only run once after the user clicks the button and confirms, and will not run automatically in the background.
 * Pure logic: when running commands and waiting for the system to take effect, parameters are passed in, making it easy to use fake tests.
 */
object ListenerGrant {
    const val EXEC_TIMEOUT_MS = 10_000L
    const val WAIT_MS = 2_000L
    const val POLL_MS = 200L
    const val OUTPUT_LOG_LIMIT = 120

    /**
     * Spell out the authorization command. The package name and class name are first verified according to the strict character set (only ASCII letters, numbers, `_`, `.` are recognized, and class names are recognized `$`).
     * If it is unqualified, throw [IllegalArgumentException] and never put unverified strings into the shell command.
     * Add single quotes to the component name as a whole: `$` in the class name will not be expanded as a variable by sh (verification has ensured that there are no single quotes in it).
     */
    fun command(packageName: String, className: String): String {
        require(validPackage(packageName)) { "bad package name" }
        require(validClass(className)) { "bad class name" }
        return "cmd notification allow_listener '$packageName/$className'"
    }

    fun validPackage(s: String): Boolean = valid(s, allowDollar = false)
    fun validClass(s: String): Boolean = valid(s, allowDollar = true)

    // Judge character by character, without using regular rules: not affected by the regular dialects of each platform (such as \w, whether ASCII letters, $ can match before the end of the line break)
    private fun valid(s: String, allowDollar: Boolean): Boolean {
        if (s.isEmpty() || s.length > 255) return false
        if (s.first() == '.' || s.last() == '.') return false
        return s.all { c ->
            c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_' || c == '.' || (allowDollar && c == '$')
        }
    }

    /**
     * The whole process of authorization: If you already have the right to use it, it will be considered successful; otherwise, make sure that the monitoring component is enabled first (authorization of disabled components will also be revoked by the system).
     * After running the command within [EXEC_TIMEOUT_MS], check every [POLL_MS] within [WAIT_MS] to see if it has taken effect on the system; if it has taken effect, adjust [onGranted].
     * [exec] throws an exception (except when the caller itself is canceled) and cannot be used as an assistant.
     */
    suspend fun run(
        command: String,
        exec: suspend (String) -> String,
        authorized: () -> Boolean,
        ensureEnabled: () -> Unit,
        onGranted: () -> Unit,
    ): GrantResult {
        if (authorized()) {
            onGranted()
            return GrantResult.Granted
        }
        ensureEnabled()
        val output = try {
            withTimeoutOrNull(EXEC_TIMEOUT_MS) { exec(command) } ?: return GrantResult.TimedOut
        } catch (e: CancellationException) {
            // Only when the caller itself is canceled will it be thrown out; the timeout inside the command channel (also CancellationException) is not used by the assistant.
            currentCoroutineContext().ensureActive()
            return GrantResult.HelperUnavailable
        } catch (e: Exception) {
            return GrantResult.HelperUnavailable
        }
        var waited = 0L
        while (true) {
            if (authorized()) {
                onGranted()
                return GrantResult.Granted
            }
            if (waited >= WAIT_MS) break
            delay(POLL_MS)
            waited += POLL_MS
        }
        return GrantResult.Refused(shorten(output))
    }

    /** Leave only one line of the command output, truncate it, and use it for logging. */
    fun shorten(output: String): String {
        val one = output.trim().replace(Regex("\\s+"), " ")
        return if (one.length <= OUTPUT_LOG_LIMIT) one else one.take(OUTPUT_LOG_LIMIT) + "…"
    }
}
