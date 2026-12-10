package com.hmx.assistant.core.learn.memory

import kotlin.math.ln
import kotlin.math.max

/** Retrieval of cross-session task summaries: keyword/BM25-style ranking over goal, conclusion, apps, sites and step labels. */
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

    /** [query] Find in the target, conclusion, apps/sites and step labels (empty = no filtering); [app] Filter by package name; [since] Only those after (inclusive). */
    fun search(query: String, app: String?, since: Long?, limit: Int): List<TaskMemory> {
        val q = query.trim()
        val appKey = app?.trim()?.takeIf { it.isNotEmpty() }
        val pool = items.asSequence()
            .filter { since == null || it.createdAt >= since }
            .filter { appKey == null || it.apps.contains(appKey) }
            .toList()
        if (limit <= 0 || pool.isEmpty()) return emptyList()
        if (q.isEmpty()) return pool.sortedByDescending { it.createdAt }.take(limit)

        val terms = Tokenize.terms(q.lowercase(), withUnigrams = true).distinct().filter { it.length > 1 || Tokenize.isUnigram(it) }
        if (terms.isEmpty()) {
            return pool.filter { haystack(it).contains(q, ignoreCase = true) }
                .sortedByDescending { it.createdAt }.take(limit)
        }
        val docs = pool.map { docTerms(it) }
        val corpus = max(pool.size, 20).toDouble()
        val avgLen = docs.sumOf { d -> d.values.sum() }.toDouble() / docs.size.coerceAtLeast(1)
        val df = terms.associateWith { t -> docs.count { t in it } }
        val idf = df.mapValues { (_, n) -> ln(1 + (corpus - n + 0.5) / (n + 0.5)) }
        val scored = pool.indices.mapNotNull { i ->
            val doc = docs[i]
            val matched = terms.filter { it in doc }
            if (matched.isEmpty()) {
                return@mapNotNull if (haystack(pool[i]).contains(q, ignoreCase = true)) pool[i] to 0.1 else null
            }
            val norm = 1.2 * (1 - 0.75 + 0.75 * doc.values.sum() / avgLen.coerceAtLeast(1.0))
            val score = matched.sumOf { t ->
                val tf = doc.getValue(t)
                idf.getValue(t) * tf * (2.2) / (tf + norm)
            }
            pool[i] to score
        }
        return scored.sortedWith(compareByDescending<Pair<TaskMemory, Double>> { it.second }.thenByDescending { it.first.createdAt })
            .take(limit).map { it.first }
    }

    private fun haystack(item: TaskMemory): String = buildString {
        append(item.goal); append('\n'); append(item.conclusion); append('\n')
        item.apps.forEach { append(it); append('\n') }
        item.sites.forEach { append(it); append('\n') }
        item.steps.forEach { append(it.label); append('\n') }
    }

    private fun docTerms(item: TaskMemory): Map<String, Int> {
        val counts = HashMap<String, Int>()
        fun add(text: String, weight: Int = 1) {
            Tokenize.terms(text.lowercase(), withUnigrams = true).forEach { counts.merge(it, weight, Int::plus) }
        }
        add(item.goal, 3)
        add(item.conclusion, 2)
        item.apps.forEach { add(it, 2) }
        item.sites.forEach { add(it, 2) }
        item.steps.forEach { add(it.label, 1) }
        return counts
    }

    companion object {
        /** The upper limit of steps in the second layer (see [detail]). */
        const val TIMELINE_LIMIT = 80

        fun hit(item: TaskMemory) = Hit(item.id, item.goal, item.conclusion, item.apps, item.sites, item.createdAt, item.steps.size)
    }
}
