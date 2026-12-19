package com.hmx.assistant.core.run

/**
 * A declarative, code-defined run profile: which capability providers a run may open and whether
 * it is read-only. A profile is a bundle over the existing [RunSpec] and `RunAssembler`; it is not
 * a second loop and does not change prompt content, permissions or tool behavior by itself.
 *
 * Profiles are deliberately explicit rather than inferred at assembly time. When a caller does not
 * apply a profile, [RunSpec.capabilities] stays null and the assembler keeps its current default.
 */
data class RunProfile(
    /** Stable lowercase name used in records and usage accounting. */
    val wire: String,
    /** Capability provider ids this profile may open; null keeps the caller's default set. */
    val capabilities: Set<String>? = null,
    val readOnly: Boolean = false,
) {
    /** Apply this profile to a spec without weakening an existing restriction. */
    fun applyTo(spec: RunSpec): RunSpec {
        if (capabilities == null && !readOnly) return spec
        return spec.copy(
            capabilities = capabilities ?: spec.capabilities,
            readOnly = spec.readOnly || readOnly,
        )
    }

    companion object {
        /** Normal conversation: the default capability set, read-write within existing guards. */
        val Chat = RunProfile("chat")

        /** Trigger condition check: read-only web research plus sandbox, matching the pre-existing behavior. */
        val ConditionCheck = RunProfile("condition_check", setOf("web", "sandbox"), readOnly = true)

        /**
         * Label for usage accounting, inferred only from the tool names that were actually enabled.
         * This does not preselect capabilities; it exists so one classification is shared instead of
         * being duplicated in the usage estimator.
         */
        fun of(toolNames: Collection<String>): RunProfile {
            val hasPhone = toolNames.any { it.startsWith("phone_") || it.startsWith("screen_") }
            val hasWeb = toolNames.any { it.startsWith("web_") }
            val hasSandbox = toolNames.any { it.startsWith("sandbox_") || it.startsWith("workspace_") }
            return when {
                hasPhone && hasWeb && hasSandbox -> RunProfile("all")
                hasPhone && !hasWeb && !hasSandbox -> RunProfile("phone")
                hasWeb && !hasPhone && !hasSandbox -> RunProfile("web")
                else -> Chat
            }
        }
    }
}
