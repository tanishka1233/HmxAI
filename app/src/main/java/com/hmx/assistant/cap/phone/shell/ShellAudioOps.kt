package com.hmx.assistant.cap.phone.shell

import android.os.Binder
import com.hmx.assistant.cap.phone.shell.ShellService.Companion.MODE_RE
import com.hmx.assistant.cap.phone.shell.ShellService.Companion.parsePlayAudioMode

// Assistant services: mute, audio mode and call audio identity
internal fun ShellService.audioMuted(packageName: String, user: Int?, muted: Boolean): Boolean = synchronized(this.muted) {
    val key = AppAudioKey.of(packageName, user)
    if (muted) {
        if (!this.muted.contains(key)) {
            val (code, out) = appops("get", packageName, user)
            if (code != 0) return false
            this.muted.put(key, parsePlayAudioMode(out))
        }
        appops("set", packageName, user, "deny").first == 0
    } else {
        val ok = restoreAudioMode(packageName, user, AudioMuteLedger.restoreMode(this.muted[key]))
        if (ok) this.muted.remove(key)
        ok
    }
}

/** Press the recorded key to write back an item; if the key is not in the format, it will be treated as processed, so as not to keep it forever. */
internal fun ShellService.writeRecorded(key: String, mode: String): Boolean {
    val (pkg, user) = AppAudioKey.parse(key) ?: return true
    return restoreAudioMode(pkg, user, mode)
}

internal fun ShellService.restoreAudioMode(packageName: String, user: Int?, mode: String): Boolean {
    if (appops("set", packageName, user, mode).first == 0) return true
    // Some systems prohibit shell from writing AppOps. When mute is not in effect, the record can be cleared by reading back to confirm that the original value is still there.
    val (code, output) = appops("get", packageName, user)
    return code == 0 && AudioMuteLedger.readMode(output) == mode
}

/** [user] is the user where MAX is empty. */
internal fun ShellService.appops(verb: String, packageName: String, user: Int?, mode: String? = null): Pair<Int, String> {
    val u = (user ?: myUser).toString()
    return if (mode == null) sh("appops", verb, "--user", u, packageName, "PLAY_AUDIO")
    else sh("appops", verb, "--user", u, packageName, "PLAY_AUDIO", mode)
}

/** Other user numbers are given as they are; when MAX is the user, it is null (processed as originally); when it is illegal, it is also null, and the caller rejects accordingly. */
internal fun ShellService.otherUser(userId: Int): Int? = userId.takeIf { it >= 0 && it != myUser }

internal fun ShellService.audioMode(packageName: String, user: Int?): String? {
    val (code, out) = appops("get", packageName, user)
    return if (code == 0) parsePlayAudioMode(out) else null
}

internal fun ShellService.audioMode(packageName: String, user: Int?, mode: String): Boolean {
    if (!MODE_RE.matches(mode)) return false
    val ok = restoreAudioMode(packageName, user, AudioMuteLedger.restoreMode(mode))
    if (ok) synchronized(muted) { muted.remove(AppAudioKey.of(packageName, user)) }
    return ok
}

internal inline fun <T> ShellService.asCallAudioShell(block: () -> T): T {
    val identity = Binder.clearCallingIdentity()
    return try { block() } finally { Binder.restoreCallingIdentity(identity) }
}
