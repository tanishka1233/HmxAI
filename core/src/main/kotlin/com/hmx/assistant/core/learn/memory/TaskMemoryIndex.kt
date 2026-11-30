package com.hmx.assistant.core.learn.memory

/** Retrieval of cross-session task summaries: filter by keywords, App package name, and time range, and return the most relevant ones (the latest first). */
class TaskMemoryIndex(private val items: List<TaskMemory>) {

    /** An entry in the first-level index: title, time, App/ website used, one-sentence conclusion and number of steps. The original text of the steps is not given. */
    data class Hit(
        val id: String,
        val goal: String,
        val conclusion: String,
        val apps: List<String>,
        val sites: List<String>,
        val createdAt: Long,
        val steps: Int,
    )

    /** [query] Find in the target, conclusion, and step labels (empty = no filtering); [app] Filter by package name; [since] Only those after (inclusive). */
    fun search(query: String, app: String?, since: Long?, limit: Int): List<TaskMemory> {
        val q = query.trim()
        val appKey = app?.trim()?.takeIf { it.isNotEmpty() }
        return items.asSequence()
            .filter { since == null || it.createdAt >= since }
            .filter { appKey == null || it.apps.contains(appKey) }
            .filter {
                q.isEmpty() || it.goal.contains(q, ignoreCase = true) ||
                    it.conclusion.contains(q, ignoreCase = true) ||
                    it.steps.any { s -> s.label.contains(q, ignoreCase = true) }
            }
            .sortedByDescending { it.createdAt }
            .take(limit)
            .toList()
    }

    companion object {
        fun hit(m: TaskMemory): Hit =
            Hit(m.id, m.goal, m.conclusion, m.apps, m.sites, m.createdAt, m.steps.size)
    }
}
