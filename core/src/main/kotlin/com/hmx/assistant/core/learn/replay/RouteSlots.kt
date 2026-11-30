package com.hmx.assistant.core.learn.replay

/**
 * Take the parameters from between the fixed literal fragments of the template and keep the complete original text (including the blanks at the beginning and end of the parameters). Only accept the only way to divide it.
 * No semantic rewriting is performed; complex/ambiguous template intersection restores the model, and both paths are verified by RouteMatcher.validated.
 */
internal object RouteSlots {
    private val SLOT = Regex("\\{(\\d+)\\}")
    private const val MAX_CHARS = 8_000
    private const val MAX_SLOTS = 8
    private const val MAX_SEARCH = 128

    fun extract(route: Route, goal: String): List<String>? {
        if (goal.length > MAX_CHARS || route.template.length > MAX_CHARS || route.slots !in 0..MAX_SLOTS) return null
        val holes = SLOT.findAll(route.template).toList()
        val ids = holes.map { it.groupValues[1].toIntOrNull() ?: return null }
        // The recorders are numbered according to the order of operations, not necessarily in the order of the original words; duplicate or missing numbered templates will not be guessed.
        if (ids.sorted() != (1..route.slots).toList()) return null
        val parts = SLOT.split(route.template)
        if (holes.isEmpty()) return emptyList<String>().takeIf {
            goal.filterNot(Char::isWhitespace) == parts.single().filterNot(Char::isWhitespace)
        }
        // Parameter boundaries are matched according to the original fixed text. You cannot delete whitespace first and then lose indentation or trailing newlines.
        // If the blanks of the fixed fragment are written in different ways, please restore the model without guessing which blanks belong to the parameters.
        if (!goal.startsWith(parts.first())) return null
        if (parts.drop(1).dropLast(1).any(String::isBlank)) return null
        val slots = MutableList(route.slots) { "" }
        val matches = mutableListOf<List<String>>()
        var searched = 0
        var exhausted = false
        fun visit(hole: Int, start: Int) {
            if (matches.size > 1 || exhausted) return
            if (++searched > MAX_SEARCH) { exhausted = true; return }
            if (hole == holes.size) {
                if (start == goal.length && RouteMatcher.validated(route, slots, goal) != null) matches += slots.toList()
                return
            }
            val next = parts[hole + 1]
            if (next.isEmpty()) {
                if (start < goal.length) {
                    slots[ids[hole] - 1] = goal.substring(start)
                    visit(hole + 1, goal.length)
                }
                return
            }
            var end = goal.indexOf(next, start + 1)
            while (end >= 0 && matches.size <= 1 && !exhausted) {
                slots[ids[hole] - 1] = goal.substring(start, end)
                visit(hole + 1, end + next.length)
                end = goal.indexOf(next, end + 1)
            }
        }
        visit(0, parts.first().length)
        return matches.singleOrNull().takeUnless { exhausted }
    }
}
