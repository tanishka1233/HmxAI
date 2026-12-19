package com.hmx.assistant.settings

import com.hmx.assistant.core.model.ModelError
import com.hmx.assistant.core.model.ModelRole
import java.net.URI
import java.util.ArrayDeque
import java.util.logging.Logger

/** Which surface is sending the request. */
enum class RouteEntry(val wire: String) {
    InternalChat("internal_chat"),
    Capsule("capsule"),
    Task("task"),
}

/**
 * One privacy-safe line about a model request: who asked, which provider/model the route resolved,
 * where the request goes, and how it ended.
 *
 * Never add keys, authorization headers, request parameters, prompts, replies or screen content here.
 * Only identifiers the diagnostics task allows: entry point, provider, model, endpoint host, outcome,
 * HTTP status, normalized error category and whether a fallback chain was involved.
 */
data class RouteRecord(
    val entry: RouteEntry,
    val stage: String,
    val role: String? = null,
    /** A model group is routed member by member; its opaque id is the stable identity, not one member. */
    val groupId: String? = null,
    val providerId: String? = null,
    val provider: String? = null,
    val model: String? = null,
    val host: String? = null,
    /** `conversation` when the conversation's own choice was used, `global` when it followed settings. */
    val selection: String? = null,
    /** How many configured backups follow the primary in the resolved route. */
    val fallbacks: Int = 0,
    /** `ok` or `failed`; null for the selection line written before the call. */
    val outcome: String? = null,
    val http: Int? = null,
    val category: String? = null,
    /** A backup member was invoked (at minimum the chain was tried after the primary failed). */
    val fallbackUsed: Boolean = false,
    /** Normalized category of the primary failure that made the route move to a backup. */
    val fallbackReason: String? = null,
    /** Backups actually tried after the primary failed, as `model:category` pairs. */
    val fallbackMembers: String? = null,
) {
    fun line(): String = buildString {
        append("entry=").append(entry.wire)
        append(" stage=").append(stage)
        role?.let { append(" role=").append(it) }
        groupId?.let { append(" group_id=").append(it) }
        providerId?.let { append(" provider_id=").append(it) }
        provider?.let { append(" provider=").append(it) }
        model?.let { append(" model=").append(it) }
        host?.let { append(" host=").append(it) }
        selection?.let { append(" selection=").append(it) }
        append(" fallbacks=").append(fallbacks)
        outcome?.let { append(" outcome=").append(it) }
        http?.let { append(" http=").append(it) }
        category?.let { append(" category=").append(it) }
        if (fallbackUsed) append(" fallback=used")
        fallbackReason?.let { append(" fallback_reason=").append(it) }
        fallbackMembers?.let { append(" fallback_members=").append(it) }
    }
}

/**
 * Request-route diagnostics for the two chat entry points and the task path.
 *
 * Records stay in memory (the last [KEEP]) and are written to logcat as `MaxRoute`. Local JVM tests
 * have no Android log, so they fall back to `java.util.logging`. Nothing here reaches storage, the
 * network or the UI, so it cannot leak a key or message content.
 */
object ModelRouteTrace {
    private const val TAG = "MaxRoute"
    private const val KEEP = 64
    private val logger = Logger.getLogger(TAG)
    private val records = ArrayDeque<RouteRecord>(KEEP)

    @Synchronized
    fun record(record: RouteRecord): RouteRecord {
        records.addLast(record)
        while (records.size > KEEP) records.removeFirst()
        val line = record.line()
        if (!runCatching { android.util.Log.i(TAG, line) }.isSuccess) runCatching { logger.info(line) }
        return record
    }

    @Synchronized
    fun recent(): List<RouteRecord> = records.toList()

    @Synchronized
    fun clear() = records.clear()

    /** Endpoint host only: the path and any query string never enter a record. */
    fun host(baseUrl: String?): String? = baseUrl
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?.let { runCatching { URI(it).host }.getOrNull() }
        ?.takeIf { it.isNotBlank() }

    /** Stable, non-secret category of a model failure. */
    fun category(error: Throwable): String = when (error) {
        is ModelError.ChatGptLimitReached -> "chatgpt_limit"
        is ModelError.ChatGptNotEligible -> "chatgpt_not_eligible"
        is ModelError.SignInExpired -> "sign_in_expired"
        is ModelError.AccountPlanNotAllowed -> "plan_not_allowed"
        is ModelError.RateLimited -> "rate_limited"
        is ModelError.QuotaExceeded -> "quota"
        is ModelError.FreeUsageLimit -> "free_usage_limit"
        is ModelError.OpenCodeCredentialFailed -> "opencode_credential"
        is ModelError.OpenCodeServerFailed -> "opencode_local_server"
        is ModelError.Auth -> "auth"
        is ModelError.Server -> "server"
        is ModelError.Network -> "network"
        is ModelError.Proxy -> "proxy"
        is ModelError.ModelNotFound -> "model_not_found"
        is ModelError.ModelNotAvailable -> "model_not_available"
        is ModelError.ToolsUnsupported -> "tools_unsupported"
        is ModelError.ContextTooLong -> "context_too_long"
        is ModelError.ChainFailed -> "chain_failed"
        is ModelError.DailyBudgetExceeded, is ModelError.TaskBudgetExceeded -> "budget"
        else -> "other"
    }

    fun httpStatus(error: Throwable): Int? = when (error) {
        is ModelError.Server -> error.status
        is ModelError.FreeUsageLimit -> error.status
        is ModelError.QuotaExceeded -> error.status
        else -> null
    }

    /**
     * Record which provider/model a role resolves to right now.
     * [choice] is the conversation's own choice when it has one; the route falls back to global
     * settings if that choice is no longer usable, exactly like [effectiveRoles].
     */
    fun selection(
        store: ProviderStore,
        entry: RouteEntry,
        role: ModelRole,
        choice: ModelChoice?,
        stage: String = "select",
    ): RouteRecord {
        val choices = store.effectiveRoles(choice)
        val group = choices.resolveGroup(role)?.let(store::group)
        // A group routes member by member, so there is no single provider/model to name; the group is the identity.
        val cfg = if (group == null) store.configFor(role, choices) else null
        val provider = cfg?.providerId?.let(store::provider)
        return record(
            RouteRecord(
                entry = entry,
                stage = stage,
                role = role.name.lowercase(),
                groupId = group?.id,
                providerId = cfg?.providerId,
                provider = provider?.name,
                model = cfg?.model,
                host = host(provider?.baseUrl ?: cfg?.baseUrl),
                selection = if (choice != null && store.usableMainChoice(choice) != null) "conversation" else "global",
                fallbacks = if (group != null) maxOf(0, group.enabledMembers.size - 1) else choices.fallbacks(role).size,
            ),
        )
    }

    /** Record how a request through [entry] ended; called from the error path and the task end. */
    fun outcome(entry: RouteEntry, error: Throwable, fallbackUsed: Boolean = error is ModelError.ChainFailed): RouteRecord {
        // For a failed chain the primary failure is what the user is told and what carries the HTTP status.
        val chain = error as? ModelError.ChainFailed
        val primary = chain?.primary
        return record(
            RouteRecord(
                entry = entry,
                stage = "outcome",
                outcome = "failed",
                http = httpStatus(primary ?: error),
                category = category(error),
                fallbackUsed = fallbackUsed,
                fallbackReason = primary?.let(::category),
                fallbackMembers = chain?.entries?.drop(1)?.takeIf { it.isNotEmpty() }
                    ?.joinToString(",") { (name, err) -> "$name:${category(err)}" },
            ),
        )
    }

    /** A request through [entry] finished without an error. */
    fun success(entry: RouteEntry): RouteRecord =
        record(RouteRecord(entry = entry, stage = "outcome", outcome = "ok"))

    /** The task path ended: its model route was recorded when the run started. */
    fun taskEnd(ok: Boolean, code: String?): RouteRecord =
        record(
            RouteRecord(
                entry = RouteEntry.Task,
                stage = "outcome",
                outcome = if (ok) "ok" else "failed",
                category = if (ok) null else code?.lowercase()?.let { "task_$it" } ?: "task_failed",
            ),
        )
}
