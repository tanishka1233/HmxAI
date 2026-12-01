package com.hmx.assistant.core.cap.phone

/**
 * The "operation rhythm" parsed at the beginning of a task: global gear + list covered by application in settings (uncovered App follows the global).
 * The App of the built-in App knowledge mark careful is preset to [OperatingPace.HUMAN](see the app settings side) when the list is first initialized, and only this parsing is looked at during runtime.
 */
class AppPacePlan(
    /** Global gear (Settings › Working › Operation rhythm; when the evaluation hook is set to a gear, it is the hook value and the coverage is empty). */
    val global: OperatingPace,
    /** Press application coverage: package name → gear. */
    val overrides: Map<String, OperatingPace> = emptyMap(),
) {
    /** The actual gear of [pkg] is: if there is coverage, use override, otherwise it is global; I don’t know that the package name (null) is global. */
    fun of(pkg: String?): OperatingPace = overrides[pkg] ?: global

    /** [pkg] Whether to limit the browsing speed (screen count, upper limit): only look at the "like people" explicitly set by the user, and the global likeness does not come with an upper limit (consistent with the old version: the upper limit is only given to careful App). */
    fun capped(pkg: String?): Boolean = pkg != null && overrides[pkg] == OperatingPace.HUMAN

    /** All App are pressed "fast" (global fast and no slower overrides): Dwell can be turned off entirely ([AppPacing.Off]). */
    val allFast: Boolean get() = global == OperatingPace.FAST && overrides.values.all { it == OperatingPace.FAST }

    /** The rhythm of the step-by-step operation of this task is in App: when there is coverage, you cannot press the global gear to completely transform. Unify the two sets limits, and press App for speed. */
    fun appPacing(random: kotlin.random.Random = kotlin.random.Random.Default): AppPacing =
        if (allFast) AppPacing.Off else AppPacing.human(random)
}
