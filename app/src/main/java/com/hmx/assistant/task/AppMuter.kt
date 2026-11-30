package com.hmx.assistant.task

import com.hmx.assistant.cap.phone.shell.AppAudioKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Silences App on the MAX screen during the mission. PLAY_AUDIO Click "Package + User" settings ([AppAudioKey]), and the original copy will be separated from the other copy (clone, work information).
 *
 * - [beforeOpen]:MAX When you want to start a certain App, silence it before issuing a start. There will be no sound for the first few seconds. If this step fails, do not report it for now, wait until it is actually turned on and try again.
 * - [opened]:MAX A App pops up on the screen (activated target, or clicked from other App, another copy on top): If it is not silent, it will be silent. If it is not silent, it will be recorded as "may make a sound".
 * - [notOpened]: The startup is refused (not installed, the user is using...), the one that has been silenced in advance but not started will be restored immediately to prevent it from being silent during the task.
 * - [release]: When the user takes over, the sound of App will be returned; after that, [opened] will be silent again.
 * - [unmute]: The user explicitly restores the sound; it will no longer automatically mute it after this task, and the sound will remain even if it is handed over.
 * - [muteAgain]: The user explicitly mutes again (the reverse of [unmute]; does not go through the automatic mute judgment, and returns to automatic management after muting.
 *
 * Not to touch: MAX itself; system packages without desktop entry (system interface, selection boxes, permission boxes, etc., will cause system sounds when silent);
 * What the user can see on the home screen at the moment (the mute function is activated by pressing the package button, and there will be no sound when the user's hand is muted). When mute is turned off in settings, no one is silent.
 * At the end, they will be restored together by [AudioMute.restoreAll], including those that were silently added in the middle of the mission.
 */
class AppMuter(
    private val audio: AudioMute,
    /** Settings › "Turn on App mute" for task running; every time you read it now, turning it off in the middle of the task also counts. */
    private val enabled: () -> Boolean,
    /** Whether this package can be static (see the first two items of "Untouchable" in the class description). */
    private val mutable: (packageName: String) -> Boolean,
    /** This package (the [user] version, null is the original version) is now visible on the home screen. */
    private val onMainScreen: (packageName: String, user: Int?) -> Boolean,
    /** It should be quiet but it is not: the task progress prompts "This App may make a sound". */
    private val failed: (packageName: String) -> Unit,
) {
    /** The keys that have been silenced (not yet restored) in this mission. */
    private val muted = HashSet<String>()

    /** Quiet before starting, and you haven't seen the key that comes out yet: restore accordingly when the startup is refused. */
    private val early = HashSet<String>()

    /** The user explicitly restored the sound key; it is no longer automatically muted in this task. */
    private val unmuted = HashSet<String>()

    /** The user has clearly restored the sound and has not yet pressed the key; the sound button in the small window displays the direction accordingly, and only reflects the real audio record. */
    private val _userUnmuted = MutableStateFlow<Set<String>>(emptySet())
    val userUnmuted: StateFlow<Set<String>> = _userUnmuted.asStateFlow()

    @Synchronized
    fun beforeOpen(packageName: String, user: Int?) {
        val key = AppAudioKey.of(packageName, user)
        if (key in muted || key in unmuted || !wanted(packageName) || onMainScreen(packageName, user)) return
        if (audio.mute(key)) {
            muted += key
            early += key
        }
    }

    @Synchronized
    fun opened(packageName: String, user: Int?) {
        val key = AppAudioKey.of(packageName, user)
        early -= key
        if (key in muted || key in unmuted || !wanted(packageName)) return
        // The user is using it on the home screen: it is not silent, to be honest it may make a sound
        if (onMainScreen(packageName, user) || !audio.mute(key)) {
            failed(packageName)
            return
        }
        muted += key
    }

    @Synchronized
    fun notOpened(packageName: String, user: Int?) {
        val key = AppAudioKey.of(packageName, user)
        if (!early.remove(key)) return
        if (audio.restore(key)) muted -= key
    }

    /** Restore a App sound (user takes over); if it cannot be restored, return false, leave it in the record and try again at the end. */
    @Synchronized
    fun release(packageName: String, user: Int?): Boolean {
        val key = AppAudioKey.of(packageName, user)
        early -= key
        if (!audio.restore(key)) return false
        muted -= key
        return true
    }

    /**
     * User explicitly restores sound. After success, this task will no longer automatically silence it; upon failure, the silence and persistence records will be retained.
     * You can retry by clicking repeatedly, and the restoreAll at the end of the task can still be restored.
     */
    @Synchronized
    fun unmute(packageName: String, user: Int?): Boolean {
        val key = AppAudioKey.of(packageName, user)
        if (!audio.restore(key)) return false
        early -= key
        muted -= key
        unmuted += key
        _userUnmuted.value = unmuted.toSet()
        return true
    }

    /**
     * The user clears and then goes up (the reverse operation of the small window). Judgment of not automatically muting: explicit intention takes precedence, and what is visible on the home screen is also muted.
     * After success, it will return to automatic management, consistent with the silent ledger, and the ending will be restored as usual; if it fails, the recovery status will be retained and you can try again.
     */
    @Synchronized
    fun muteAgain(packageName: String, user: Int?): Boolean {
        val key = AppAudioKey.of(packageName, user)
        if (!audio.mute(key)) return false
        early -= key
        unmuted -= key
        muted += key
        _userUnmuted.value = unmuted.toSet()
        return true
    }

    private fun wanted(packageName: String) = enabled() && mutable(packageName)
}
