package com.hmx.assistant.cap.phone.shell

/**
 * What should I do if MAX displays App on the screen at the end of the task (rules on the shell side, do not touch the system interface, unit test directly measures).
 *
 * Leave it by default: moved to the home screen and placed at the end. In recent tasks, the user can see that it stops on the page where MAX is completed. Next time MAX opens it, it will also continue to this page.
 * The current sound (playing audio and video) is turned off by default to prevent it from suddenly sounding when the task is completed and the mute is restored. The model is labeled according to the user's words ([keep] / [close])
 * Takes precedence over default. MAX Your own pages and those that are not ordinary App pages (desktop, recent tasks, etc.) will be closed with the screen.
 */
object AppsAfterTask {
    /** Why is a task determined in this way? [wire] Write the results and running records. */
    enum class Why(val wire: String) {
        /** Model marked. */
        Marked("marked"),
        /** Making a sound now. */
        Playing("playing"),
        /** It cannot be read whether it is making a sound, and it is being muted by MAX: it may suddenly sound when it is restored to mute, and it counts as making a sound. */
        PlaybackUnknown("playback_unknown"),
        /** Default: Leave. */
        Default("default"),
        /** MAX own page. */
        Own("mika"),
        /** Not a normal App page. */
        NotApp("not_app"),
        /** This system cannot move tasks and is still turned off with the screen. */
        MoveUnsupported("move_not_supported"),
        /** After moving to the home screen, it can still be seen after timeout: it cannot stay in front of the user's eyes, and the screen moved back to MAX will be turned off with the screen. */
        StillInFront("still_in_front"),
    }

    /**
     * A task on the screen: [keys] is the key replaced by the package to which its page belongs (see [keyOf]), [playing] when it cannot be read, it is null,
     * [muted] is that it is currently being quieted by MAX (it will be restored at the end).
     */
    data class Task(val id: Int, val keys: List<String>, val standard: Boolean, val own: Boolean, val playing: Boolean?, val muted: Boolean = false)

    data class Fate(val task: Task, val keep: Boolean, val why: Why) {
        val key: String get() = task.keys.firstOrNull().orEmpty()
    }

    /** Key: The original copy (the user where MAX is located) is the package name, and the other copy is package name@user, which is written in the same way as the silent record ([AppAudioKey]). */
    fun keyOf(packageName: String, userId: Int, myUser: Int): String =
        AppAudioKey.of(packageName, userId.takeIf { it != myUser && it >= 0 })

    /** The model object key is written in the same way: written as MAX, the other copy of the user is equal to the original copy; the inappropriate format is discarded. */
    fun normalize(keys: Array<String>?, myUser: Int): Set<String> = keys.orEmpty().mapNotNull { k ->
        AppAudioKey.parse(k)?.let { (pkg, user) -> AppAudioKey.of(pkg, user?.takeIf { it != myUser }) }
    }.toSet()

    fun decide(tasks: List<Task>, keep: Set<String>, close: Set<String>): List<Fate> = tasks.map { t ->
        when {
            t.own -> Fate(t, false, Why.Own)
            !t.standard -> Fate(t, false, Why.NotApp)
            t.keys.any { it in close } -> Fate(t, false, Why.Marked)
            t.keys.any { it in keep } -> Fate(t, true, Why.Marked)
            t.playing == true -> Fate(t, false, Why.Playing)
            // It cannot be read whether it is making a sound or not: it is not left silently (it has already made a sound if it wants to make a sound, and the ending does not change anything); it counts if it is pressed silently to avoid a sudden sound when restoring.
            t.playing == null && t.muted -> Fate(t, false, Why.PlaybackUnknown)
            else -> Fate(t, true, Why.Default)
        }
    }

    /**
     * After moving over, take another look: it is not marked keep, and if it starts making sound now, change it to off (it will sound as soon as the mute is restored). Photos tagged keep.
     */
    fun recheck(fate: Fate, playingNow: Boolean?): Fate =
        if (fate.keep && fate.why != Why.Marked && playingNow == true) fate.copy(keep = false, why = Why.Playing) else fate

    /**
     * `dumpsys audio` One line per player `AudioPlaybackConfiguration piid:.. u/pid:<uid>/<pid> state:started ..` for those currently playing uid:.
     * If the output of the audio service cannot be recognized (the segment that is not played and recorded) is null, the caller will treat it as "cannot read".
     */
    fun playingUids(dumpsys: String): Set<Int>? {
        if (!dumpsys.contains(PLAYBACK_SECTION)) return null
        return dumpsys.lineSequence().filter { "AudioPlaybackConfiguration" in it }
            .mapNotNull { PLAYER.find(it) }
            .filter { it.groupValues[2] == "started" }
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .filter { it >= 0 }
            .toSet()
    }

    /** The item turned off in the result: key: reason. */
    fun closedEntry(f: Fate): String = "${f.key}:${f.why.wire}"

    /**
     * One line in the diagnostic information: only counts the number, does not list the package name (the diagnostic information does not include what is installed or opened).
     * For example, "kept 1, closed 1 (playing 1)" "closed 2 (move not supported)" "none".
     */
    fun diagnosticsLine(kept: Int, closed: List<String>, note: String?): String {
        if (kept == 0 && closed.isEmpty()) return note?.let { "none ($it)" } ?: "none"
        val reasons = closed.map { it.substringAfterLast(':') }.groupingBy { it }.eachCount()
            .entries.sortedBy { it.key }.joinToString(", ") { "${it.key.replace('_', ' ')} ${it.value}" }
        val parts = listOfNotNull(
            "kept $kept".takeIf { kept > 0 },
            if (closed.isEmpty()) null else "closed ${closed.size}" + (if (reasons.isEmpty()) "" else " ($reasons)"),
        )
        return parts.joinToString(", ") + (note?.let { "; $it" } ?: "")
    }

    // finishDisplay of Bundle
    const val KEY_KEPT = "kept"
    const val KEY_CLOSED = "closed"
    const val KEY_NOTE = "note"

    /** If it cannot be moved, write note. */
    const val NOTE_MOVE_UNSUPPORTED = "move not supported"
    const val NOTE_PLAYBACK_UNKNOWN = "playback unknown"
    /** After the tasks were moved, they were always visible and were not left behind. */
    const val NOTE_STILL_IN_FRONT = "still visible on main, closed"
    /** There is a number in front: I moved it but failed to unhide it. It cannot be seen in the recent tasks. I will move it back and make up for it the next time I open the same copy. */
    const val NOTE_LEFT_HIDDEN = "left hidden on main"
    /** I can't read the task list on the home screen, and I haven't checked whether the tasks left on it have been moved to the back. */
    const val NOTE_SETTLE_UNKNOWN = "behind check unavailable"

    // AudioPlaybackConfiguration.PLAYER_STATE_STARTED
    const val PLAYER_STATE_STARTED = 2
    private const val PLAYBACK_SECTION = "PlaybackActivityMonitor"
    private val PLAYER = Regex("""u/pid:(-?\d+)/-?\d+\s+state:(\w+)""")
}
