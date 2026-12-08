package com.hmx.assistant.core.agent

import com.hmx.assistant.core.learn.knowledge.KNOWLEDGE_KINDS
import com.hmx.assistant.core.learn.knowledge.KnowledgeIndex
import com.hmx.assistant.core.learn.knowledge.PERSONAL_KIND
import com.hmx.assistant.core.learn.knowledge.RECOMMEND_MIN_SCORE
import com.hmx.assistant.core.learn.knowledge.SKILL_KINDS
import com.hmx.assistant.core.learn.knowledge.GuideCatalog
import com.hmx.assistant.core.learn.knowledge.GuideInfo
import com.hmx.assistant.core.model.TokenEstimate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import com.hmx.assistant.core.tool.Verb

internal const val SKILL_INDEX_HEADER = "All skills you have, one line each (when one fits this task, read its full text with skill_read before acting on it):"
internal const val KNOWLEDGE_INDEX_HEADER = "App and website knowledge you can refer to (read the full text with knowledge_read when needed):"
private const val RECOMMEND_COUNT = 3
/** The skill index sent at task start stays bounded; the rest is reachable through skill_search. */
private const val SKILL_INDEX_MAX = 12
private const val SKILL_INDEX_TOKENS = 1_000

/**
 * Index at the beginning of the task (write it once in the start context and do not change it in the middle):
 * App/Site knowledge is retrieved by task text, and the original method is used (take the first 3 items together with skills, leaving only knowledge);
 * Don't pick skills, list them all - built-in at the front, personal skills at the back, each by name, one line per copy (id, display name, description),
 * Whether to use it and which copy to use depends on the model description. If you want to use it, use it yourself skill_read Read the full text.
 */
internal object GuideRecommender {
    fun id(info: GuideInfo) = "${info.kind}:${info.name}"
    fun line(info: GuideInfo) = "- ${id(info)}(${info.display}):${info.description}"

    /** Knowledge and skills are each listed under their own heading; neither is null. Personal skills are only used and tried out (see [GuideCatalog.items]). */
    fun index(catalog: GuideCatalog, task: String): String? {
        val knowledge = catalog.find(task, limit = RECOMMEND_COUNT, minScore = RECOMMEND_MIN_SCORE).filter { it.kind in KNOWLEDGE_KINDS }
        val skills = catalog.items.filter { it.kind in SKILL_KINDS }
            .sortedWith(compareBy({ it.kind != KnowledgeIndex.SKILL }, { it.name }))
        val ranked = catalog.find(task, limit = skills.size, among = SKILL_KINDS)
        val rank = ranked.mapIndexed { index, info -> id(info) to index }.toMap()
        val orderedSkills = skills.sortedWith(compareBy<GuideInfo> { rank[id(it)] ?: Int.MAX_VALUE }
            .thenBy { it.kind != KnowledgeIndex.SKILL }.thenBy { it.name })
        val selectedSkills = mutableListOf<GuideInfo>()
        for (skill in orderedSkills) {
            if (selectedSkills.size >= SKILL_INDEX_MAX) break
            val candidate = selectedSkills + skill
            val rendered = SKILL_INDEX_HEADER + "\n" + candidate.joinToString("\n", transform = ::line)
            val hint = if (candidate.size < skills.size) "\n- More skills are available; use skill_search with task-specific words to find another, then skill_read before acting." else ""
            if (TokenEstimate.of(rendered + hint) > SKILL_INDEX_TOKENS) break
            selectedSkills += skill
        }
        val skillText = if (selectedSkills.isEmpty()) null else buildString {
            append(SKILL_INDEX_HEADER)
            append('\n')
            append(selectedSkills.joinToString("\n", transform = ::line))
            if (selectedSkills.size < skills.size) {
                append("\n- More skills are available; use skill_search with task-specific words to find another, then skill_read before acting.")
            }
        }
        val knowledgeText = knowledge.takeIf { it.isNotEmpty() }?.let {
            KNOWLEDGE_INDEX_HEADER + "\n" + it.joinToString("\n", transform = ::line)
        }
        return listOfNotNull(knowledgeText, skillText).takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    /** skill_read Give the skill name when reading a personal skill successfully. */
    fun viewedPersonal(verb: Verb?, content: JsonObject): String? {
        if (verb != Verb.SkillRead || content["ok"] != JsonPrimitive(true)) return null
        if ((content["kind"] as? JsonPrimitive)?.contentOrNull != PERSONAL_KIND) return null
        return (content["name"] as? JsonPrimitive)?.contentOrNull
    }
}
