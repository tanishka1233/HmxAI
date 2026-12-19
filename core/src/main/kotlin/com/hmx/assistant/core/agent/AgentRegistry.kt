package com.hmx.assistant.core.agent

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/** Result of registering an agent definition in the central registry. */
sealed interface AgentRegistration {
    data class Registered(val definition: AgentDefinition, val replaced: Boolean) : AgentRegistration
    data class Conflict(val id: String, val existingSource: String) : AgentRegistration
    data class Invalid(val reason: String) : AgentRegistration
}

/**
 * One central registry shared by Chat and Coding modes. Definitions are immutable snapshots; updates replace the entry
 * for the same id and source and immediately notify discovery consumers.
 */
class AgentRegistry(initial: List<AgentDefinition> = emptyList()) {
    private val entries = LinkedHashMap<String, AgentDefinition>()
    private val _revision = kotlinx.coroutines.flow.MutableStateFlow(0L)
    val revision: kotlinx.coroutines.flow.StateFlow<Long> = _revision

    init {
        initial.forEach { register(it) }
    }

    @Synchronized
    fun register(definition: AgentDefinition): AgentRegistration {
        if (definition.id.isBlank() || definition.name.isBlank()) {
            return AgentRegistration.Invalid("Agent id and name are required")
        }
        val existing = entries[definition.id]
        if (existing != null && existing.source != definition.source) {
            return AgentRegistration.Conflict(definition.id, existing.source)
        }
        entries[definition.id] = definition
        _revision.value = _revision.value + 1
        return AgentRegistration.Registered(definition, replaced = existing != null)
    }

    /** Replace a definition owned by the same source; used when an installer or provider refreshes capabilities. */
    @Synchronized
    fun update(definition: AgentDefinition): AgentRegistration {
        val existing = entries[definition.id] ?: return AgentRegistration.Invalid("Unknown agent ${definition.id}")
        if (existing.source != definition.source) return AgentRegistration.Conflict(definition.id, existing.source)
        entries[definition.id] = definition
        _revision.value = _revision.value + 1
        return AgentRegistration.Registered(definition, replaced = true)
    }

    @Synchronized
    fun unregister(id: String, source: String): Boolean {
        val existing = entries[id] ?: return false
        if (existing.source != source) return false
        entries.remove(id)
        _revision.value = _revision.value + 1
        return true
    }

    @Synchronized
    fun get(id: String?): AgentDefinition? = id?.let(entries::get)

    @Synchronized
    fun all(): List<AgentDefinition> = entries.values.toList()

    @Synchronized
    fun forMode(mode: AssistantMode): List<AgentDefinition> = entries.values.filter { it.supports(mode) }

    @Synchronized
    fun compatible(mode: AssistantMode, requiredCapabilities: Set<String> = emptySet()): List<AgentDefinition> =
        entries.values.filter { it.supports(mode) && it.supportsCapabilities(requiredCapabilities) }
}

/** Snapshot shown to selectors. It intentionally distinguishes installation, mode compatibility, and provider/model wiring. */
data class AgentCatalogEntry(
    val definition: AgentDefinition,
    val installed: Boolean,
    val compatibleWithMode: Boolean,
    val unavailableReason: String? = null,
)

/** Result of planning one delegation. */
sealed interface AgentPlan {
    data class Selected(
        val definition: AgentDefinition,
        val manual: Boolean,
        val reason: String,
    ) : AgentPlan

    data class Rejected(val reason: String, val detail: String) : AgentPlan
}

enum class AgentRunStatus { Queued, Running, Completed, Failed, Cancelled, Rejected }

data class AgentTaskRequest(
    val conversationId: String,
    val prompt: String,
    val mode: AssistantMode,
    /** Explicit agent chosen by the user; null asks MAX to select automatically. */
    val requestedAgentId: String? = null,
    val requiredCapabilities: Set<String> = emptySet(),
    /** When false, automatic selection stays on MAX Assistant instead of delegating to a specialist. */
    val allowAutomaticDelegation: Boolean = true,
    val taskId: String? = null,
) {
    init {
        require(conversationId.isNotBlank()) { "conversationId is required" }
        require(prompt.isNotBlank()) { "prompt is required" }
    }
}

data class AgentExecutionResult(
    val text: String,
    val succeeded: Boolean = true,
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val error: String? = null,
)

fun interface AgentExecutor {
    suspend fun execute(plan: AgentPlan.Selected, request: AgentTaskRequest, activeChain: List<String>): AgentExecutionResult
}

data class AgentRunSnapshot(
    val runId: String,
    val conversationId: String,
    val agentId: String?,
    val mode: AssistantMode,
    val manual: Boolean,
    val status: AgentRunStatus,
    val reason: String? = null,
    val startedAtMs: Long,
    val endedAtMs: Long? = null,
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val resultPreview: String? = null,
    val error: String? = null,
) {
    val latencyMs: Long? get() = endedAtMs?.let { (it - startedAtMs).coerceAtLeast(0L) }
}

data class AgentAuditEntry(
    val atMs: Long,
    val runId: String?,
    val conversationId: String,
    val agentId: String?,
    val mode: AssistantMode,
    val event: String,
    val detail: String? = null,
)

/**
 * Central Agent Manager: registration/discovery, compatibility checks, manual and automatic delegation, lifecycle
 * status, cancellation, results, audit, and lightweight measured latency/token telemetry.
 *
 * The manager never calls a model itself. The app supplies an [AgentExecutor] backed by the existing task/child-run
 * pipeline, so permissions, approvals, sandbox limits, and cancellation remain owned by the existing runtime.
 */
class AgentManager(
    val registry: AgentRegistry,
    private val installed: (AgentDefinition) -> Boolean = { true },
    private val clock: () -> Long = System::currentTimeMillis,
    private val idFactory: () -> String = { java.util.UUID.randomUUID().toString() },
    /** Let a dynamic registry (for example the OpenCode installer) refresh membership before discovery or planning. */
    private val refresh: () -> Unit = {},
    /** Resolve a definition that may be known but not currently registered, so "not installed" stays distinct from "unknown". */
    private val resolve: (String) -> AgentDefinition? = { registry.get(it) },
) {
    private val _runs = kotlinx.coroutines.flow.MutableStateFlow<Map<String, AgentRunSnapshot>>(emptyMap())
    val runs: kotlinx.coroutines.flow.StateFlow<Map<String, AgentRunSnapshot>> = _runs
    private val _audit = kotlinx.coroutines.flow.MutableStateFlow<List<AgentAuditEntry>>(emptyList())
    val audit: kotlinx.coroutines.flow.StateFlow<List<AgentAuditEntry>> = _audit

    private val jobs = HashMap<String, kotlinx.coroutines.Job>()
    private val cancelled = HashSet<String>()

    fun register(definition: AgentDefinition): AgentRegistration = registry.register(definition)
    fun unregister(id: String, source: String): Boolean = registry.unregister(id, source)

    fun catalog(mode: AssistantMode): List<AgentCatalogEntry> {
        refresh()
        return registry.all().map { def ->
            val isInstalled = installed(def)
            val compatible = def.supports(mode)
            AgentCatalogEntry(
                definition = def,
                installed = isInstalled,
                compatibleWithMode = compatible,
                unavailableReason = when {
                    !isInstalled -> "not-installed"
                    !compatible -> "mode-not-supported"
                    else -> null
                },
            )
        }
    }

    /** Plan explicit or automatic delegation. The active chain is the list of agents already handling the parent task. */
    fun plan(
        request: AgentTaskRequest,
        activeChain: List<String> = emptyList(),
        parentAgentId: String? = null,
    ): AgentPlan {
        refresh()
        val manual = request.requestedAgentId != null
        val candidate: AgentDefinition?
        val reason: String
        if (manual) {
            val requested = resolve(request.requestedAgentId!!)
                ?: return AgentPlan.Rejected("unknown-agent", "Agent ${request.requestedAgentId} is not registered")
            candidate = requested
            reason = "manual selection"
        } else {
            val auto = selectAutomatic(request)
            candidate = auto?.first
            reason = auto?.second ?: "default assistant"
        }
        if (candidate == null) return AgentPlan.Rejected("no-agent", "No compatible agent is available for ${request.mode.wire} mode")
        if (!installed(candidate)) {
            return AgentPlan.Rejected("not-installed", "${candidate.name} is not installed")
        }
        if (!candidate.supports(request.mode)) {
            return AgentPlan.Rejected("incompatible-mode", "${candidate.name} is not available in ${request.mode.label} mode")
        }
        if (request.requiredCapabilities.isNotEmpty() && !candidate.supportsCapabilities(request.requiredCapabilities)) {
            return AgentPlan.Rejected("missing-capability", "${candidate.name} lacks ${request.requiredCapabilities - candidate.capabilities}")
        }
        val chain = if (parentAgentId == null) activeChain else activeChain + parentAgentId
        if (candidate.id in chain) {
            // A child may not call its parent/ancestor (including itself). Fall back to the orchestrator only if it is not in the chain.
            val fallback = if (!manual) fallbackAssistant(request, chain) else null
            if (fallback == null) {
                val cycle = if (candidate.id == parentAgentId) "self-delegation" else "delegation-cycle"
                return AgentPlan.Rejected(cycle, "${candidate.name} is already handling this task")
            }
            return AgentPlan.Selected(fallback, manual = false, reason = "cycle fallback to ${fallback.name}")
        }
        return AgentPlan.Selected(candidate, manual, reason)
    }

    private fun fallbackAssistant(request: AgentTaskRequest, chain: List<String>): AgentDefinition? {
        val assistant = registry.get(BuiltInAgentIds.ASSISTANT) ?: return null
        return assistant.takeIf {
            it.id !in chain && it.supports(request.mode) && installed(it) && it.supportsCapabilities(request.requiredCapabilities)
        }
    }

    private fun selectAutomatic(request: AgentTaskRequest): Pair<AgentDefinition, String>? {
        val available = registry.all().filter {
            it.supports(request.mode) && installed(it) && it.id != BuiltInAgentIds.ASSISTANT && it.supportsCapabilities(request.requiredCapabilities)
        }
        if (request.allowAutomaticDelegation) {
            val text = request.prompt.lowercase()
            fun matches(vararg words: String) = words.any { text.contains(it) }
            val inferred = when {
                matches("research", "cite", "sources", "look up", "search the web", "compare online") -> BuiltInAgentIds.RESEARCHER
                matches("spreadsheet", "csv", "analy", "chart", "dataset", "statistics") -> BuiltInAgentIds.DATA_ANALYST
                matches("write", "draft", "rewrite", "proofread", "translate", "edit this") -> BuiltInAgentIds.WRITER
                matches("click", "open the app", "phone", "screen", "browser", "navigate") -> BuiltInAgentIds.DEVICE_OPERATOR
                matches("code", "bug", "refactor", "compile", "repository", "implement", "pull request") -> BuiltInAgentIds.OPENCODE
                else -> null
            }
            if (inferred != null) {
                available.firstOrNull { it.id == inferred }?.let { return it to "matched ${it.role} request" }
            }
            if (request.requiredCapabilities.isNotEmpty()) {
                available.maxByOrNull { it.capabilities.count(request.requiredCapabilities::contains) }?.let {
                    return it to "matched required capabilities"
                }
            }
        }
        if (request.requiredCapabilities.isNotEmpty()) {
            available.firstOrNull { it.supportsCapabilities(request.requiredCapabilities) }?.let {
                return it to "matched required capabilities"
            }
        }
        val assistant = registry.get(BuiltInAgentIds.ASSISTANT)
            ?: registry.all().firstOrNull { it.supports(request.mode) && installed(it) && it.supportsCapabilities(request.requiredCapabilities) }
        return assistant?.let { it to "default assistant" }
    }

    /** Run one delegation in the caller's structured concurrency. Cancellation is observed and recorded as Cancelled. */
    suspend fun run(
        request: AgentTaskRequest,
        executor: AgentExecutor,
        activeChain: List<String> = emptyList(),
        parentAgentId: String? = null,
        runId: String = idFactory(),
    ): AgentRunSnapshot {
        val started = clock()
        val plan = plan(request, activeChain, parentAgentId)
        when (plan) {
            is AgentPlan.Rejected -> {
                val snapshot = AgentRunSnapshot(runId, request.conversationId, request.requestedAgentId, request.mode,
                    manual = request.requestedAgentId != null, status = AgentRunStatus.Rejected, reason = plan.reason,
                    startedAtMs = started, endedAtMs = started, error = plan.detail)
                updateRun(snapshot)
                audit(snapshot, "rejected", plan.detail)
                return snapshot
            }
            is AgentPlan.Selected -> {
                val running = AgentRunSnapshot(runId, request.conversationId, plan.definition.id, request.mode,
                    plan.manual, AgentRunStatus.Running, plan.reason, startedAtMs = started)
                updateRun(running)
                audit(running, "started", plan.reason)
                return try {
                    val result = executor.execute(plan, request, activeChain + plan.definition.id)
                    if (isCancelled(runId)) {
                        markCancelled(runId, "cancelled")
                        _runs.value[runId] ?: running.copy(status = AgentRunStatus.Cancelled, endedAtMs = clock(), error = "cancelled")
                    } else {
                        val status = if (result.succeeded) AgentRunStatus.Completed else AgentRunStatus.Failed
                        val done = running.copy(
                            status = status,
                            endedAtMs = clock(),
                            inputTokens = result.inputTokens,
                            outputTokens = result.outputTokens,
                            resultPreview = result.text.take(240),
                            error = result.error,
                        )
                        updateRun(done)
                        audit(done, status.name.lowercase(), result.error ?: result.text.take(120))
                        done
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    markCancelled(runId, "delegation cancelled")
                    throw e
                } catch (e: Exception) {
                    if (isCancelled(runId)) {
                        markCancelled(runId, "cancelled")
                        _runs.value[runId] ?: running.copy(status = AgentRunStatus.Cancelled, endedAtMs = clock(), error = "cancelled")
                    } else {
                        val failed = running.copy(status = AgentRunStatus.Failed, endedAtMs = clock(), error = e.message ?: e.javaClass.simpleName)
                        updateRun(failed)
                        audit(failed, "failed", failed.error)
                        failed
                    }
                }
            }
        }
    }

    /** Launch a delegation in [scope] and return its run id; [cancel] requests cooperative cancellation. */
    fun start(
        scope: kotlinx.coroutines.CoroutineScope,
        request: AgentTaskRequest,
        executor: AgentExecutor,
        activeChain: List<String> = emptyList(),
        parentAgentId: String? = null,
    ): String {
        val id = idFactory()
        updateRun(AgentRunSnapshot(id, request.conversationId, request.requestedAgentId, request.mode,
            request.requestedAgentId != null, AgentRunStatus.Queued, startedAtMs = clock()))
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                run(request, executor, activeChain, parentAgentId, id)
            } finally {
                synchronized(cancelled) { cancelled.remove(id) }
                synchronized(jobs) { jobs.remove(id) }
            }
        }
        synchronized(jobs) { jobs[id] = job }
        job.start()
        return id
    }

    fun cancel(runId: String): Boolean {
        val job = synchronized(jobs) { jobs[runId] } ?: return false
        synchronized(cancelled) { cancelled += runId }
        // Publish cancellation immediately so UI/status consumers do not wait for the executor to reach its next suspension.
        markCancelled(runId, "cancelled")
        job.cancel()
        return true
    }

    private fun isCancelled(runId: String): Boolean = synchronized(cancelled) { runId in cancelled }

    @Synchronized
    private fun markCancelled(runId: String, detail: String) {
        val current = _runs.value[runId] ?: return
        if (current.status != AgentRunStatus.Queued && current.status != AgentRunStatus.Running) return
        val cancelledSnapshot = current.copy(status = AgentRunStatus.Cancelled, endedAtMs = clock(), error = "cancelled")
        updateRun(cancelledSnapshot)
        audit(cancelledSnapshot, "cancelled", detail)
    }

    fun status(runId: String): AgentRunSnapshot? = _runs.value[runId]
    fun recentRuns(conversationId: String? = null): List<AgentRunSnapshot> =
        _runs.value.values.filter { conversationId == null || it.conversationId == conversationId }.sortedByDescending { it.startedAtMs }

    @Synchronized
    private fun updateRun(snapshot: AgentRunSnapshot) {
        _runs.value = _runs.value + (snapshot.runId to snapshot)
    }

    @Synchronized
    private fun audit(snapshot: AgentRunSnapshot, event: String, detail: String?) {
        val entry = AgentAuditEntry(clock(), snapshot.runId, snapshot.conversationId, snapshot.agentId, snapshot.mode, event, detail)
        _audit.value = (_audit.value + entry).takeLast(MAX_AUDIT)
    }

    companion object {
        const val MAX_AUDIT = 200
    }
}

/** Prompt fragment for mode/agent hints; default plain Chat with no selected agent keeps the existing prompt unchanged. */
object AgentPrompts {
    fun fragment(mode: AssistantMode, agent: AgentDefinition?): String? {
        if (mode == AssistantMode.Chat && agent == null) return null
        return buildString {
            if (mode == AssistantMode.Coding) {
                appendLine("Mode: Coding.")
                appendLine("Focus on implementation, repository/workspace evidence, concrete commands or diffs, and verification. Do not claim tests or builds ran unless their output is present.")
                appendLine("Respect sandbox limits and existing permission/approval gates.")
            }
            if (agent != null) {
                appendLine("Selected agent: ${agent.name} (${agent.role}).")
                if (agent.instructions.isNotBlank()) appendLine(agent.instructions)
                if (agent.capabilities.isNotEmpty()) appendLine("Capabilities: ${agent.capabilities.sorted().joinToString(", ")}.")
                if (agent.permissions.fileAccess == AgentFileAccess.None) appendLine("This agent should not modify workspace files directly.")
            }
        }.trim().takeIf { it.isNotEmpty() }
    }

    fun inject(basePrompt: String, mode: AssistantMode, agent: AgentDefinition?): String {
        val part = fragment(mode, agent) ?: return basePrompt
        return basePrompt + "\n\n" + part
    }
}
