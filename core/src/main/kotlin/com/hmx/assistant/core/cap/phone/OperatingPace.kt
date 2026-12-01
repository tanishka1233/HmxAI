package com.hmx.assistant.core.cap.phone

import com.hmx.assistant.core.screen.uistate.PlacePace
import kotlin.random.Random

/**
 * "Operation rhythm" in settings: Is the operation fast or human-like in App? The gesture itself (finger-drop pause, hold duration, landing point deviation, arc) are all human-like, see [GesturePacing].
 *
 * - [FAST]: No stopping between actions, typing once to write the full text, no upper limit on the number of screens (previous practice);
 * - [STANDARD](default): Type one paragraph at a time, pausing for a short time between actions (about 0.5–1.2 seconds for the same screen, about 1–2 seconds for a new screen),
 * Limit browsing speed App The slow one (pause longer, read by the number of words, have an upper limit on the number of screens, and type slower);
 * - [HUMAN]: All App stay and type according to the slow one; the upper limit on the number of screens is still only limited to App which limits the browsing speed.
 *
 * The global gear and the per-app override ([AppPacePlan]) together determine the actual cadence for each App.
 */
enum class OperatingPace {
    FAST, STANDARD, HUMAN;

    /** The rhythm of the step-by-step operation of this task is in App (without applying overlay; with overlay, see [AppPacePlan]). */
    fun appPacing(random: Random = Random.Default): AppPacing = when (this) {
        FAST -> AppPacing.Off
        STANDARD -> AppPacing.human(random)
        HUMAN -> AppPacing.human(random, limits = AppPacing.Limits.CAREFUL)
    }

    /** Which rhythm to operate in App in this gear (stay and type; see [AppTempo]). */
    val tempo: AppTempo
        get() = when (this) {
            FAST -> AppTempo.FAST
            STANDARD -> AppTempo.NORMAL
            HUMAN -> AppTempo.CAREFUL
        }

    /** The rhythm of typing in App Knowledge says [pace] in App. */
    fun typing(pace: PlacePace, random: Random = Random.Default): TypingPacing = when {
        this == FAST -> TypingPacing.Instant
        this == HUMAN || pace == PlacePace.CAREFUL -> TypingPacing.human(random, TypingPacing.Limits.CAREFUL)
        else -> TypingPacing.human(random)
    }

    /** The rhythm of typing in App in the rhythm of [tempo] (faster to type once, careful to type slower). */
    fun typing(tempo: AppTempo, random: Random = Random.Default): TypingPacing = when (tempo) {
        AppTempo.FAST -> TypingPacing.Instant
        AppTempo.CAREFUL -> TypingPacing.human(random, TypingPacing.Limits.CAREFUL)
        AppTempo.NORMAL -> TypingPacing.human(random)
    }

    /** The rhythm of typing in App in this gear (faster than writing once, like human/careful is slower; press the gear after applying overwrite to use it). */
    fun typing(random: Random = Random.Default): TypingPacing = typing(tempo, random)

    companion object {
        val DEFAULT = STANDARD

        /** The saved name (regardless of case); is not recognized as null. */
        fun parse(value: String?): OperatingPace? = entries.firstOrNull { it.name.equals(value?.trim(), ignoreCase = true) }
    }
}
