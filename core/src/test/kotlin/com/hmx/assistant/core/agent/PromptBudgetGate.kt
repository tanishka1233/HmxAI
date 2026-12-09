package com.hmx.assistant.core.agent

/** CI gate. Product targets are enforced once measured; the 5% allowance only applies if a target is looser than the old baseline. */
internal object PromptBudgetGate {
    data class Profile(val baseline: Int, val proposed: Int) {
        val targetCompatible: Boolean get() = baseline <= proposed
    }

    private val profiles = linkedMapOf(
        "chat" to Profile(10_246, 8_000),
        "phone" to Profile(25_088, 18_000),
        "web" to Profile(22_437, 16_000),
        "all" to Profile(37_001, 28_000),
    )

    fun check(name: String, tokens: Int) {
        val profile = profiles.getValue(name)
        val ceiling = System.getProperty("max.prompt.budget.$name")?.toIntOrNull()
            ?: minOf(profile.proposed, (profile.baseline * 1.05).toInt())
        check(tokens <= ceiling) {
            "$name prompt grew to $tokens tokens (CI ceiling $ceiling; proposed target ${profile.proposed}; " +
                "Phase 0 baseline ${profile.baseline}). Reduce redundant prompt or tool text, keep full guidance behind tool_help, " +
                "or update this gate only with a measured, reviewed target."
        }
    }

    fun targetCompatibility(): Map<String, Boolean> = profiles.mapValues { it.value.targetCompatible }

    fun targets(): Map<String, Int> = profiles.mapValues { it.value.proposed }
}
