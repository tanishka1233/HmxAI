package com.hmx.assistant.core.learn.memory

import com.hmx.assistant.core.screen.observation.ObsKind
import com.hmx.assistant.core.screen.observation.PlaceKind
import com.hmx.assistant.core.run.record.RunEvent
import com.hmx.assistant.core.tool.PACKAGE_NAME_RE

/**
 * Compress the events of a run into a cross-session summary. Pure function, no model required: [label] Replace the tool name with the interface, [appLabel] Replace the package name with App.
 * Fragmented tasks that only read the screen a few times and did not perform any actions are not recorded ([record] return null). App The package name is stored and the website host name is a stable fact. Filter and trace based on it.
 */
object TaskMemoryRecorder {

    fun record(
        goal: String,
        events: List<RunEvent>,
        now: Long,
        id: String,
        label: (String) -> String = { it },
        appLabel: (String) -> String = { it },
    ): TaskMemory? {
        val acts = events.filterIsInstance<RunEvent.Activity>()
        // Didn't take any action (control actions have been excluded from recording), or just glanced at it briefly: don't remember
        if (acts.none { it.kind != "observe" } && acts.size < 2) return null

        val reads = events.filterIsInstance<RunEvent.Observed>().filter { it.kind == ObsKind.Read.wire && it.text.isNotBlank() }
        val readByStep: Map<Int, String> = reads.groupBy { it.step }.mapValues { (_, xs) -> xs.joinToString("\n") { it.text } }

        val steps = mutableListOf<TaskMemoryStep>()
        var lastObserve: String? = null
        for (a in acts.sortedBy { it.step }) {
            val what = listOfNotNull(label(a.label), where(a.target, appLabel), a.title?.takeIf(String::isNotBlank)).joinToString(" · ")
            val tags = listOfNotNull("outward".takeIf { a.outward && !a.failed }, "failed".takeIf { a.failed })
            val line = "Step ${a.step} $what" + if (tags.isEmpty()) "" else " (" + tags.joinToString(", ") + ")"
            // Read the same place consecutively and remember only one line
            if (a.kind == "observe" && line == lastObserve) continue
            lastObserve = if (a.kind == "observe") line else null
            steps += TaskMemoryStep(a.atMs, line.clip(LABEL_MAX), readByStep[a.step].orEmpty().clip(DETAIL_MAX))
        }
        if (steps.isEmpty()) return null

        return TaskMemory(
            id = id,
            goal = goal.clip(GOAL_MAX),
            conclusion = conclusion(events).clip(CONCLUSION_MAX),
            apps = apps(events, acts),
            sites = sites(events, acts),
            createdAt = now,
            steps = steps.take(STEP_MAX),
        )
    }

    /**
     * Just the ending word ("finished", "completed", "failed"...), without any answer or reason. Most of the answers use it when paraphrasing what others have written.
     * (For those who have read the notice, see [com.hmx.assistant.core.proactive.NoticeRuns]): The summary will be searched for in future tasks, and this paragraph will not be retained.
     */
    fun outcome(events: List<RunEvent>): String = conclusion(events, text = false)

    /** One-sentence conclusion: first look at the ending of handing over the answers and then judging, and not the ending of returning to the task itself. When [text] is false, only the ending word is left. */
    private fun conclusion(events: List<RunEvent>, text: Boolean = true): String {
        events.filterIsInstance<RunEvent.OutcomeJudged>().lastOrNull()?.let { j ->
            val word = when (j.outcome) {
                "done" -> "Done"
                "partial" -> "Partially done"
                "not_possible" -> "Not done"
                else -> ""
            }
            return listOf(word, j.reason.takeIf { text }.orEmpty()).filter { it.isNotBlank() }.joinToString("：")
        }
        events.filterIsInstance<RunEvent.TaskEnded>().lastOrNull()?.let { e ->
            val word = when (e.outcome) {
                "succeeded" -> "Succeeded"
                "unverified" -> "Succeeded (unverified)"
                "failed" -> "Failed"
                "cancelled" -> "Cancelled"
                "error" -> "Error"
                else -> ""
            }
            return listOf(word, e.answerOrReason.takeIf { text }.orEmpty()).filter { it.isNotBlank() }.joinToString("：")
        }
        return ""
    }

    private fun apps(events: List<RunEvent>, acts: List<RunEvent.Activity>): List<String> =
        (acts.mapNotNull { it.target }.filter { PACKAGE_NAME_RE.matches(it) } +
            events.filterIsInstance<RunEvent.Observed>().mapNotNull { it.place?.takeIf { p -> p.kind == PlaceKind.App }?.name })
            .distinct().take(APP_MAX)

    private fun sites(events: List<RunEvent>, acts: List<RunEvent.Activity>): List<String> =
        (acts.mapNotNull { it.target }.filter { it.startsWith(SITE_PREFIX) || it.startsWith(LEGACY_SITE_PREFIX) }.map { if (it.startsWith(SITE_PREFIX)) it.removePrefix(SITE_PREFIX).trim() else it.removePrefix(LEGACY_SITE_PREFIX).trim() } +
            events.filterIsInstance<RunEvent.Observed>().mapNotNull { it.place?.takeIf { p -> p.kind == PlaceKind.Site }?.name })
            .distinct().take(SITE_MAX)

    /** The description of the active object for people to see: "Website domain name" leaves only the domain name, the package name is replaced with App, and the other (website address, query terms) remain unchanged; the empty ones are null. */
    private fun where(target: String?, appLabel: (String) -> String): String? = target?.let {
        when {
            it.isBlank() -> null
            it.startsWith(SITE_PREFIX) -> it.removePrefix(SITE_PREFIX).trim()
            it.startsWith(LEGACY_SITE_PREFIX) -> it.removePrefix(LEGACY_SITE_PREFIX).trim()
            PACKAGE_NAME_RE.matches(it) -> appLabel(it)
            else -> it
        }
    }

    /** The object on the web page in the running record is written as "website <domain name>". */
    private const val SITE_PREFIX = "Site "
    private const val LEGACY_SITE_PREFIX = "网站 "

    private const val GOAL_MAX = 120
    private const val CONCLUSION_MAX = 200
    private const val LABEL_MAX = 200
    private const val DETAIL_MAX = 800
    private const val STEP_MAX = 60
    private const val APP_MAX = 8
    private const val SITE_MAX = 8

    private fun String.clip(max: Int): String = if (length <= max) this else take(max) + "…"
}
