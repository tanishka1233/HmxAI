package com.hmx.assistant.core.model

/**
 * A group's policy. v1 implement [Failover]; [Weighted], [LeastLatency], [CostFirst] first leave the interface,
 * Selection and recording can already be run, and the interface is gradually released.
 */
enum class GroupStrategy(val wire: String) {
    /** In order priority, the next one will be used only if the previous one fails. */
    Failover("failover"),

    /** New conversations are assigned a member by weight and then stuck; not polled on every request. */
    Weighted("weighted"),

    /** Select based on recent success rate and delay; members with small samples will retain a little exploration. */
    LeastLatency("least-latency"),

    /** Select according to the cost bracket filled in by the user; members without cost data will be ranked later. */
    CostFirst("cost-first");

    companion object {
        fun of(wire: String?): GroupStrategy = entries.firstOrNull { it.wire == wire } ?: Failover
    }
}

/**
 * A member of the group. [configId] points to id of [com.hmx.assistant.settings.ProviderConfig];
 * Group membership will prevent this configuration from being deleted by `ProviderStore.prune`.
 */
data class GroupMember(
    val configId: String,
    /** The smaller the priority, the higher the precedence; the same priority is in the order of the member list. */
    val priority: Int = 0,
    /** 1..100, only [GroupStrategy.Weighted] is used. */
    val weight: Int = 1,
    val enabled: Boolean = true,
    /** Override the character's selected thinking position; null follows the character. Ignore if the member does not support it. */
    val reasoningEffort: String? = null,
    /** Only [GroupStrategy.CostFirst] is used: the smaller it is, the cheaper it is; null means the user has not filled it out. */
    val costRank: Int? = null,
)

/** Limit; v1 does not read, v2 accepts. */
data class GroupLimits(
    val requestsPerMinute: Int? = null,
    val maxConcurrent: Int? = null,
    val dailyTokens: Long? = null,
    val dailyCostMicros: Long? = null,
)

/**
 * Model group: A group of specific models, press [strategy] to choose one to answer. The order of [members] is the order on the interface;
 * Actually look at [GroupMember.priority] in sequence. Groups cannot be grouped.
 */
data class ModelGroup(
    val id: String,
    val name: String,
    val strategy: GroupStrategy = GroupStrategy.Failover,
    val members: List<GroupMember> = emptyList(),
    /** The same conversation should be fixed to one member as much as possible to protect the prefix cache; it is enabled by default. */
    val sticky: Boolean = true,
    /** v3:Allow toolless, read-only parallelism racing; off by default. */
    val raceReadOnly: Boolean = false,
    val limits: GroupLimits = GroupLimits(),
) {
    val enabledMembers: List<GroupMember> get() = members.filter { it.enabled }

    /**
     * Can this group be selected for a certain purpose? The main model requires all members to support tool calling; viewing pictures requires at least one member to be able to read pictures;
     * Lightweight and not mandatory (lightSteps will not be enabled if the tool is not supported). [capsOf] If the configuration cannot be obtained, it will be counted as unsatisfied.
     */
    fun usableFor(role: ModelRole, capsOf: (String) -> Capabilities?): Boolean {
        val caps = enabledMembers.mapNotNull { capsOf(it.configId) }
        if (caps.isEmpty()) return false
        return when (role) {
            ModelRole.Main -> caps.all { it.toolCalls }
            ModelRole.Vision -> caps.any { it.vision }
            ModelRole.Light -> true
        }
    }
}

/** Stable identity of members: by service provider + model name, not by configuration id (the configuration will change if deleted and rebuilt). */
data class MemberKey(val providerId: String, val model: String) {
    override fun toString(): String = if (providerId.isEmpty()) model else "$providerId/$model"
}

/** The request for members this time; ModelCaller is calculated according to the actual request. */
data class ModelNeed(
    val toolCalls: Boolean = false,
    val vision: Boolean = false,
    val images: Int = 0,
    /** The estimated entire request token (message + fixed overhead) is used to filter out members whose window is too small. */
    val estimatedTokens: Int = 0,
)
