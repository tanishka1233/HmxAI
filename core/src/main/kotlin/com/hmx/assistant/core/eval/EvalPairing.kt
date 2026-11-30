package com.hmx.assistant.core.eval

/** Grouping of parallel assessments: Questions in the same group are run at the same time. */
object EvalPairing {
    /**
     * Greedy in the order of questions: Each group starts from the first question that has not been divided yet, and then looks for App questions that are not intersecting with the questions in the group until [n] are filled.
     * The same App cannot be on two screens at the same time, so App has overlapping questions in different groups; I don’t know what will be used for the questions without `apps`, so they are in a separate group.
     */
    fun groups(tasks: List<EvalTask>, n: Int): List<List<EvalTask>> {
        val left = tasks.toMutableList()
        val out = mutableListOf<List<EvalTask>>()
        while (left.isNotEmpty()) {
            val first = left.removeAt(0)
            val group = mutableListOf(first)
            if (first.apps.isNotEmpty()) {
                val used = first.apps.toMutableSet()
                val it = left.iterator()
                while (group.size < n && it.hasNext()) {
                    val t = it.next()
                    if (t.apps.isEmpty() || t.apps.any { a -> a in used }) continue
                    group += t
                    used += t.apps
                    it.remove()
                }
            }
            out += group
        }
        return out
    }
}
