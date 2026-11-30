package com.hmx.assistant.core.learn.teach

import com.hmx.assistant.core.learn.skills.PersonalSkill

/**
 * The arrangement was completed and the draft was saved, but the process was killed before the session could be written to disk:
 * When restoring, press `learned_from` to retrieve the draft of the same track to be confirmed without repeated generation.
 */
object TeachPending {
    fun find(drafts: Map<String, PersonalSkill>, traceId: String): Pair<String, PersonalSkill>? {
        val marker = TeachSkill.PREFIX + traceId
        return drafts.entries.firstOrNull { it.value.learnedFrom == marker }?.toPair()
    }
}
