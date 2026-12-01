package com.hmx.assistant.core.device.shell

/**
 * Replies from su on root's phone. [Granted]: Agreed, and ran the command as the user; [Denied]: Rejected (or su exited without running the command);
 * [NoAnswer]: There is no reply when the time limit expires (no one clicks on the authorization pop-up box, or the root manager is stuck); [WrongUid]: Agree, but the required identity cannot be changed (this su does not support designated users).
 */
enum class SuAnswer { Granted, Denied, NoAnswer, WrongUid }

/** Find su and read its reply: Just judge based on ability (whether there is this file, how many uid ran out), not which company it belongs to root. */
object SuProbe {
    /** su Common locations: several places in the system PATH, and root where programs are often placed. You can also find others in PATH. */
    val DIRS = listOf("/system/bin", "/system/xbin", "/sbin", "/su/bin", "/system/sbin", "/vendor/bin", "/odm/bin", "/debug_ramdisk")

    /** The full path to the first existing su; there is none for null. [path] is PATH environment variable, [exists] to see if this file exists (replace it in the test). */
    fun find(path: String?, exists: (String) -> Boolean): String? =
        (path.orEmpty().split(':').map { it.trim().trimEnd('/') }.filter { it.startsWith("/") } + DIRS)
            .distinct().map { "$it/su" }.firstOrNull(exists)

    private val UID = Regex("""uid=(\d+)""")

    /** uid in the output of `id` or `id -u`; cannot be read as null. su There may be a few more lines of prompts in front, so look for them line by line. */
    fun uid(output: String): Int? =
        UID.find(output)?.groupValues?.get(1)?.toIntOrNull()
            ?: output.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() && it.all(Char::isDigit) }?.toIntOrNull()

    /**
     * Reply after running `su … -c id` a class of commands. [output] is the output given by su (it exits as an empty string without giving any output);
     * [timedOut]: No reply within the time limit; [expectUid]: The requested identity. Reading uid does not count as [SuAnswer.WrongUid], and failure to read uid counts as rejection.
     */
    fun answer(output: String, timedOut: Boolean, expectUid: Int): SuAnswer {
        val uid = uid(output)
        return when {
            uid == expectUid -> SuAnswer.Granted
            uid != null -> SuAnswer.WrongUid
            timedOut -> SuAnswer.NoAnswer
            else -> SuAnswer.Denied
        }
    }

    /** Parameters for running a command with root: `su -c <command>` (all companies su recognize this way of writing, and the command is given to sh as a parameter as it is). */
    fun rootArgs(su: String, command: String): List<String> = listOf(su, "-c", command)

    /**
     * Parameters for running a command as shell (uid 2000: `su 2000 -c <command>`. su user parameters are written in front of the options,
     * Some su treat the parameters after -c as commands. The su that cannot be cut can be seen from the uid that runs out (see [answer]).
     */
    fun shellArgs(su: String, command: String): List<String> = listOf(su, HelperHandoff.SHELL_UID.toString(), "-c", command)
}

/**
 * Can "Automatically launch mobile assistant with root" be used at this time? [Off]: The user has not requested it, or the authorization result has not been clear;
 * [Ready]: The user has requested, there is su, and su has been confirmed to be able to switch to the shell identity; the rest cannot be used after authorization, each give the user a sentence.
 * [Gone] There is no more su on the phone;[Denied] su Rejected;[NoAnswer] su No reply;[NoShellUid] su Unable to switch to shell identity.
 * The latter three require the user to click Retry before asking su (without repeatedly popping up the authorization box).
 */
enum class RootStart {
    Off, Ready, Gone, Denied, NoAnswer, NoShellUid;

    /** When it is opened but cannot be used, the failure is reported in the status; [Off] and [Ready] are null. */ val failure: BuiltinShellFailure?
        get() = when (this) {
            Off, Ready -> null
            Gone -> BuiltinShellFailure.RootUnavailable
            Denied -> BuiltinShellFailure.RootDenied
            NoAnswer -> BuiltinShellFailure.RootNoAnswer
            NoShellUid -> BuiltinShellFailure.RootNoShellUid
        }

    companion object {
        /** [enabled]: Whether the user has requested automatic startup; [suPresent]: Can find su; [last]: su has given a clear answer. */
        fun of(enabled: Boolean, suPresent: Boolean, last: SuAnswer?): RootStart = when {
            !enabled || last == null -> Off
            !suPresent -> Gone
            last == SuAnswer.Denied -> Denied
            last == SuAnswer.NoAnswer -> NoAnswer
            last == SuAnswer.WrongUid -> NoShellUid
            else -> Ready
        }
    }
}

/**
 * The root item in the settings looks like it at the moment (pure state machine): without su, it will not be displayed at all; when asking su, it will be [Pending],
 * After asking, the answer becomes [Granted] / [Denied] / [NoAnswer] / [NoShellUid]; if not asked, it becomes [Unknown].
 */
enum class RootGrant {
    Unknown, Pending, Granted, Denied, NoAnswer, NoShellUid;

    companion object {
        fun of(answer: SuAnswer?): RootGrant = when (answer) {
            null -> Unknown
            SuAnswer.Granted -> Granted
            SuAnswer.Denied -> Denied
            SuAnswer.NoAnswer -> NoAnswer
            SuAnswer.WrongUid -> NoShellUid
        }
    }
}
