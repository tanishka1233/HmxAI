package com.hmx.assistant.core.learn.skills

import com.hmx.assistant.core.learn.knowledge.FrontMatter

/**
 * A SKILL.md shared by others becomes a draft to be accepted (#165). There is no need to go through the model or go directly to the trial: the user has to read it in "To be confirmed" and accept it before using it.
 * The source is written in the code as import ([PersonalSkill.SOURCE_IMPORTED]), and a few lines used for self-study are removed; the format, size, and sensitive content are verified in the same way as the self-study draft.
 * ([SkillDrafter.validate]). The name of the built-in skill cannot be used; the personal skill with the same name has sometimes become its update draft, and you can see which lines have been changed before accepting it.
 */
object SkillImport {
    sealed interface Result {
        /** Insert the number and draft for acceptance. */
        data class Ready(val id: String, val skill: PersonalSkill) : Result
        /** Not accepted: [problem] is the code of [SkillDrafter.validate], or `builtin_name`, `draft_pending`. */
        data class Rejected(val problem: String) : Result
    }

    /** A few lines that are meaningful only to this machine (source, when it was learned from when it was run, update pointer); remove them when sharing, and rewrite them in the code when importing. */
    private val LOCAL_FIELDS = listOf("updates", "learned_from", "source")

    /** Full text shared: remove [LOCAL_FIELDS] and leave the rest as is. */
    fun shareable(markdown: String): String =
        LOCAL_FIELDS.fold(markdown.replace("\r\n", "\n")) { m, k -> PersonalSkills.withoutField(m, k) }

    fun prepare(
        raw: String, store: PersonalSkills, builtinNames: Set<String>,
        toolNames: Set<String>, scriptTool: String?, runnableScripts: Set<String> = emptySet(),
        id: String, now: Long,
    ): Result {
        if (raw.length > SkillDrafter.MAX_CHARS * 2) return Result.Rejected("too_long")
        val md = PersonalSkills.withField(shareable(SkillDrafter.stripFence(raw)), "source", PersonalSkill.SOURCE_IMPORTED)
        SkillDrafter.validate(md, toolNames, scriptTool, runnableScripts)?.let { return Result.Rejected(it) }
        val name = FrontMatter.parse(md).first["name"] as String
        if (name in builtinNames) return Result.Rejected("builtin_name")
        if (store.pending().any { it.name == name || it.replacesDraftOf == name }) return Result.Rejected("draft_pending")
        val existing = store.get(name)
        return Result.Ready(id, PersonalSkill(
            name = name, markdown = md, status = SkillStatus.pending,
            learnedFrom = null, replacesDraftOf = existing?.name,
            createdAt = now, outcomes = emptyList(),
            baseHash = existing?.let { PersonalSkills.fingerprint(it.markdown) },
            source = PersonalSkill.SOURCE_IMPORTED,
        ))
    }
}
