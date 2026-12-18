package com.hmx.assistant.agent

import com.hmx.assistant.core.agent.AgentDefinition
import com.hmx.assistant.core.agent.AgentManager
import com.hmx.assistant.core.agent.AgentRegistry
import com.hmx.assistant.core.agent.AssistantMode
import com.hmx.assistant.core.agent.BuiltInAgentIds
import com.hmx.assistant.core.agent.BuiltInAgents
import com.hmx.assistant.core.learn.memory.BoundedMemoryStore
import com.hmx.assistant.opencode.OpenCodeServerState
import com.hmx.assistant.opencode.OpenCodeUiState

/** One row in the conversation agent selector. Availability facts stay separate from provider credentials, model selection and usage. */
data class AgentOption(
    val id: String?,
    val name: String,
    val role: String,
    val description: String,
    val capabilities: Set<String>,
    val installed: Boolean,
    val compatible: Boolean,
    val builtIn: Boolean = true,
    val source: String = "builtin",
    val serverRunning: Boolean = false,
    val availableModels: Int = 0,
    val freeModels: Int = 0,
    val selectedModel: String? = null,
    val tokensIn: Long = 0L,
    val tokensOut: Long = 0L,
)

/** The conversation-level agent selection. [selectedId] null means MAX Assistant chooses automatically. */
data class AgentUi(
    val mode: AssistantMode = AssistantMode.Chat,
    val selectedId: String? = null,
    val selectedName: String = "MAX Assistant",
    val selectedInstalled: Boolean = true,
    val selectedCompatible: Boolean = true,
    val options: List<AgentOption> = emptyList(),
    val available: Boolean = false,
    val statusNote: String? = null,
)

/** Read-only app catalog shared by Chat and Coding modes. */
interface AgentCatalog {
    fun catalog(mode: AssistantMode, selectedId: String?): AgentUi
    fun definition(id: String?): AgentDefinition?
    fun isInstalled(definition: AgentDefinition): Boolean
}

/**
 * App-wide unified agent runtime: one central registry for built-in specialists and the installed OpenCode agent,
 * plus the central AgentManager used for discovery, compatibility, delegation and audit. OpenCode is registered
 * into the shared registry only while the existing installer reports it installed, and its server/model/usage
 * state is read lazily so the runtime never starts or touches the OpenCode sandbox by itself.
 */
class MaxAgentRuntime(
    private val openCodeState: () -> OpenCodeUiState = { OpenCodeUiState() },
    private val bundledAgents: List<AgentDefinition> = BuiltInAgents.all,
) : AgentCatalog {
    private val baseDefinitions = bundledAgents.filter { it.id != BuiltInAgentIds.OPENCODE }
    private val openCodeDefinition = bundledAgents.firstOrNull { it.id == BuiltInAgentIds.OPENCODE } ?: BuiltInAgents.openCode
    val registry: AgentRegistry = AgentRegistry(baseDefinitions)
    val manager: AgentManager = AgentManager(
        registry = registry,
        installed = { isInstalled(it) },
        refresh = { syncOpenCode() },
        resolve = { id -> registry.get(id) ?: bundledAgents.firstOrNull { it.id == id } },
    )
    /** Shared boundary-aware memory store. Wiring durable persistence is an explicit app decision; writes never claim it without a callback. */
    val memory: BoundedMemoryStore = BoundedMemoryStore()

    private fun openCodeSnapshot(): OpenCodeUiState? = runCatching { openCodeState() }.getOrNull()

    /** Register/refresh OpenCode in the central registry after install, or unregister it if the install disappeared. */
    @Synchronized
    private fun syncOpenCode(snapshot: OpenCodeUiState? = openCodeSnapshot()): OpenCodeUiState? {
        val installed = snapshot?.install?.installed == true
        val existing = registry.get(openCodeDefinition.id)
        if (installed) {
            val version = snapshot?.install?.version?.takeIf { it.isNotBlank() } ?: "1"
            val next = openCodeDefinition.copy(version = version)
            if (existing == null) registry.register(next)
            else if (existing != next) registry.update(next)
        } else if (existing != null) {
            registry.unregister(openCodeDefinition.id, openCodeDefinition.source)
        }
        return snapshot
    }

    override fun definition(id: String?): AgentDefinition? = id?.let {
        registry.get(it) ?: bundledAgents.firstOrNull { definition -> definition.id == it }
    }

    override fun isInstalled(definition: AgentDefinition): Boolean =
        if (definition.id == BuiltInAgentIds.OPENCODE) syncOpenCode()?.install?.installed == true
        else true

    override fun catalog(mode: AssistantMode, selectedId: String?): AgentUi {
        val openCode = syncOpenCode()
        val openCodeInstalled = openCode?.install?.installed == true
        val auto = AgentOption(
            id = null,
            name = BuiltInAgents.assistant.name,
            role = "automatic",
            description = BuiltInAgents.assistant.description,
            capabilities = BuiltInAgents.assistant.capabilities,
            installed = true,
            compatible = true,
        )
        // Listed in the bundled order so OpenCode stays next to the other built-ins before/after installation.
        val options = listOf(auto) + bundledAgents.map { bundled ->
            val def = registry.get(bundled.id) ?: bundled
            val open = def.id == BuiltInAgentIds.OPENCODE
            val isInstalled = !open || openCodeInstalled
            AgentOption(
                id = def.id,
                name = def.name,
                role = def.role,
                description = def.description,
                capabilities = def.capabilities,
                installed = isInstalled,
                compatible = def.supports(mode),
                builtIn = def.builtIn,
                source = def.source,
                serverRunning = open && isInstalled && openCode?.server is OpenCodeServerState.Running,
                availableModels = if (open && isInstalled) openCode?.models?.size ?: 0 else 0,
                freeModels = if (open && isInstalled) openCode?.models?.count { it.free } ?: 0 else 0,
                selectedModel = if (open && isInstalled) openCode?.model?.name ?: openCode?.model?.id else null,
                tokensIn = if (open && isInstalled) openCode?.tokensIn ?: 0L else 0L,
                tokensOut = if (open && isInstalled) openCode?.tokensOut ?: 0L else 0L,
            )
        }
        val selected = definition(selectedId)
        val selectedInstalled = selected == null ||
            (selected.id != BuiltInAgentIds.OPENCODE || openCodeInstalled)
        val selectedCompatible = selected == null || selected.supports(mode)
        val statusNote = when {
            selectedId == null -> null
            selected == null -> "unknown-agent"
            !selectedInstalled -> "not-installed"
            !selectedCompatible -> "mode-unavailable"
            else -> null
        }
        return AgentUi(
            mode = mode,
            selectedId = selectedId,
            selectedName = selected?.name ?: if (selectedId == null) BuiltInAgents.assistant.name else selectedId,
            selectedInstalled = selectedInstalled,
            selectedCompatible = selectedCompatible,
            options = options,
            available = true,
            statusNote = statusNote,
        )
    }
}
