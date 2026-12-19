package com.hmx.assistant.core.agent

/** The two primary MAX conversation modes. A conversation keeps its own mode; an executing task keeps the mode it started with. */
enum class AssistantMode(val wire: String, val label: String) {
    Chat("chat", "Chat"),
    Coding("coding", "Coding");

    companion object {
        fun fromWire(raw: String?): AssistantMode =
            entries.firstOrNull { it.wire.equals(raw?.trim(), ignoreCase = true) } ?: Chat
    }
}

enum class AgentFileAccess { None, WorkspaceRead, WorkspaceReadWrite }

/** What an agent may touch. Access is always a subset of the app's Android permissions and the user's approval gates. */
data class AgentPermissions(
    val fileAccess: AgentFileAccess = AgentFileAccess.None,
    val network: Boolean = false,
    val shell: Boolean = false,
    val deviceControl: Boolean = false,
    val payments: Boolean = false,
    val selfModification: Boolean = false,
    val deniedTools: Set<String> = emptySet(),
    val approvalRequiredTools: Set<String> = emptySet(),
) {
    fun allowsTool(tool: String): Boolean = tool !in deniedTools
    fun needsApproval(tool: String): Boolean = tool in approvalRequiredTools
}

/** Boundaries separate global preferences, per-conversation context, an agent's scratch space, task memory, and durable knowledge. */
enum class MemoryBoundary {
    SharedPreferences,
    ConversationContext,
    AgentWorking,
    Task,
    PersistentKnowledge,
}

data class AgentMemoryPolicy(
    val readable: Set<MemoryBoundary> = setOf(MemoryBoundary.SharedPreferences, MemoryBoundary.ConversationContext, MemoryBoundary.PersistentKnowledge),
    val writable: Set<MemoryBoundary> = setOf(MemoryBoundary.ConversationContext),
    val persistWrites: Boolean = false,
    val contextTokenBudget: Int = 800,
    val maxEntryTokens: Int = 240,
)

data class AgentModelRequirements(
    val minContextTokens: Int = 0,
    val toolCalls: Boolean = false,
    val vision: Boolean = false,
    val requiresFreeProvider: Boolean = false,
    val allowedProviders: Set<String> = emptySet(),
) {
    fun accepts(model: AgentModelAvailability): Boolean =
        model.capabilities.contextTokens >= minContextTokens &&
            (!toolCalls || model.capabilities.toolCalls) &&
            (!vision || model.capabilities.vision) &&
            (!requiresFreeProvider || model.free) &&
            (allowedProviders.isEmpty() || model.providerId in allowedProviders)
}

/** A model exposed by a provider or the installed OpenCode agent. Kept separate from provider configuration/auth/quota. */
data class AgentModelAvailability(
    val providerId: String,
    val modelId: String,
    val free: Boolean,
    val configured: Boolean,
    val capabilities: com.hmx.assistant.core.model.Capabilities = com.hmx.assistant.core.model.Capabilities(toolCalls = false, vision = false, contextTokens = 0, reasoning = false),
)

enum class AgentVerbosity { Concise, Balanced, Detailed }
enum class AgentOutputFormat { Text, Markdown, Structured }

data class AgentOutputPreferences(
    val format: AgentOutputFormat = AgentOutputFormat.Markdown,
    val verbosity: AgentVerbosity = AgentVerbosity.Balanced,
    val languageFollowsUser: Boolean = true,
)

/**
 * Extensible structured agent definition. Built-in specialists are registered through the same [AgentRegistry] as
 * dynamically discovered providers (for example an installed OpenCode agent); no per-agent conversation storage exists.
 */
data class AgentDefinition(
    val id: String,
    val name: String,
    val description: String,
    val role: String,
    val capabilities: Set<String>,
    val modes: Set<AssistantMode> = setOf(AssistantMode.Chat, AssistantMode.Coding),
    val tools: Set<String> = emptySet(),
    val memoryPolicy: AgentMemoryPolicy = AgentMemoryPolicy(),
    val modelRequirements: AgentModelRequirements = AgentModelRequirements(),
    val permissions: AgentPermissions = AgentPermissions(),
    val outputPreferences: AgentOutputPreferences = AgentOutputPreferences(),
    val instructions: String = "",
    val version: String = "1",
    val builtIn: Boolean = true,
    val source: String = "builtin",
) {
    init {
        require(id.isNotBlank()) { "agent id must not be blank" }
        require(name.isNotBlank()) { "agent name must not be blank" }
        require(id.none { it.isWhitespace() }) { "agent id must not contain whitespace" }
    }

    fun supports(mode: AssistantMode): Boolean = mode in modes
    fun supportsCapabilities(required: Set<String>): Boolean = required.all { it in capabilities }
}

/** Well-known ids used by UI and routing code. */
object BuiltInAgentIds {
    const val ASSISTANT = "max-assistant"
    const val OPENCODE = "opencode"
    const val RESEARCHER = "researcher"
    const val DATA_ANALYST = "data-analyst"
    const val WRITER = "writer"
    const val DEVICE_OPERATOR = "device-operator"
}

/** The shared built-in ecosystem. Every specialist is available in both modes unless a real technical restriction applies. */
object BuiltInAgents {
    val assistant = AgentDefinition(
        id = BuiltInAgentIds.ASSISTANT,
        name = "MAX Assistant",
        description = "General assistant and orchestrator that can answer directly and delegate specialized work.",
        role = "orchestrator",
        capabilities = setOf("chat", "planning", "delegation", "memory", "tools", "device-control", "research", "writing"),
        modes = setOf(AssistantMode.Chat, AssistantMode.Coding),
        tools = setOf("agent.delegate", "memory.search", "memory.write", "device.*", "web.*"),
        memoryPolicy = AgentMemoryPolicy(
            readable = setOf(MemoryBoundary.SharedPreferences, MemoryBoundary.ConversationContext, MemoryBoundary.PersistentKnowledge),
            writable = setOf(MemoryBoundary.SharedPreferences, MemoryBoundary.ConversationContext, MemoryBoundary.PersistentKnowledge),
        ),
        permissions = AgentPermissions(
            fileAccess = AgentFileAccess.None,
            network = true,
            deviceControl = true,
        ),
        instructions = "Answer directly when no specialist is needed. Delegate only when it clearly improves the result, never to yourself or in a cycle, and summarize delegated outcomes with their status.",
    )

    val openCode = AgentDefinition(
        id = BuiltInAgentIds.OPENCODE,
        name = "OpenCode",
        description = "Installed coding agent running in the MAX sandbox with terminal and workspace access.",
        role = "coding-agent",
        capabilities = setOf("coding", "code-review", "debugging", "shell", "workspace-files", "tool-calling", "planning"),
        // Free OpenCode Zen models also work in the normal chat flow through the loopback bridge.
        modes = setOf(AssistantMode.Chat, AssistantMode.Coding),
        tools = setOf("opencode.session", "opencode.prompt", "workspace.files", "terminal.sandbox"),
        memoryPolicy = AgentMemoryPolicy(
            readable = setOf(MemoryBoundary.SharedPreferences, MemoryBoundary.ConversationContext, MemoryBoundary.AgentWorking, MemoryBoundary.PersistentKnowledge),
            writable = setOf(MemoryBoundary.ConversationContext, MemoryBoundary.AgentWorking),
            contextTokenBudget = 1_200,
        ),
        modelRequirements = AgentModelRequirements(toolCalls = true),
        permissions = AgentPermissions(
            fileAccess = AgentFileAccess.WorkspaceReadWrite,
            network = true,
            shell = true,
            approvalRequiredTools = setOf("terminal.outside-sandbox", "device.control"),
        ),
        outputPreferences = AgentOutputPreferences(format = AgentOutputFormat.Markdown, verbosity = AgentVerbosity.Balanced),
        instructions = "Work inside the sandbox workspace. Report changed files, commands run, validation results, and any unresolved blockers. Never claim tests passed without output evidence.",
        builtIn = true,
        source = "opencode-installer",
    )

    val researcher = AgentDefinition(
        id = BuiltInAgentIds.RESEARCHER,
        name = "Researcher",
        description = "Finds, compares, and cites sources from the web and saved workspace material.",
        role = "specialist",
        capabilities = setOf("research", "web-search", "summarization", "citations"),
        modes = setOf(AssistantMode.Chat, AssistantMode.Coding),
        tools = setOf("web.*", "workspace.read"),
        memoryPolicy = AgentMemoryPolicy(
            readable = setOf(MemoryBoundary.SharedPreferences, MemoryBoundary.ConversationContext, MemoryBoundary.PersistentKnowledge),
            writable = setOf(MemoryBoundary.ConversationContext, MemoryBoundary.AgentWorking),
        ),
        permissions = AgentPermissions(fileAccess = AgentFileAccess.WorkspaceRead, network = true),
        instructions = "Separate observed facts from inferences and include links or file paths for sources when available.",
    )

    val dataAnalyst = AgentDefinition(
        id = BuiltInAgentIds.DATA_ANALYST,
        name = "Data Analyst",
        description = "Reads spreadsheets and files, computes summaries, and explains results with evidence.",
        role = "specialist",
        capabilities = setOf("data-analysis", "spreadsheet", "workspace-files", "charts", "coding"),
        modes = setOf(AssistantMode.Chat, AssistantMode.Coding),
        tools = setOf("workspace.files", "sandbox.exec"),
        memoryPolicy = AgentMemoryPolicy(
            readable = setOf(MemoryBoundary.SharedPreferences, MemoryBoundary.ConversationContext, MemoryBoundary.PersistentKnowledge),
            writable = setOf(MemoryBoundary.ConversationContext, MemoryBoundary.AgentWorking),
        ),
        permissions = AgentPermissions(fileAccess = AgentFileAccess.WorkspaceReadWrite, shell = true),
        instructions = "Show calculations and assumptions. Keep generated scripts inside the workspace and cite the input file names.",
    )

    val writer = AgentDefinition(
        id = BuiltInAgentIds.WRITER,
        name = "Writer",
        description = "Drafts, edits, and restructures text while preserving the user's meaning and tone.",
        role = "specialist",
        capabilities = setOf("writing", "editing", "translation", "summarization"),
        modes = setOf(AssistantMode.Chat, AssistantMode.Coding),
        tools = setOf("workspace.read", "workspace.write"),
        memoryPolicy = AgentMemoryPolicy(
            readable = setOf(MemoryBoundary.SharedPreferences, MemoryBoundary.ConversationContext, MemoryBoundary.PersistentKnowledge),
            writable = setOf(MemoryBoundary.ConversationContext, MemoryBoundary.AgentWorking),
        ),
        permissions = AgentPermissions(fileAccess = AgentFileAccess.WorkspaceReadWrite),
        instructions = "Preserve facts and intent. Prefer direct wording and state when a claim needs the user's confirmation.",
    )

    val deviceOperator = AgentDefinition(
        id = BuiltInAgentIds.DEVICE_OPERATOR,
        name = "Device Operator",
        description = "Operates apps, accessibility screens, and the built-in browser under MAX's existing safety gates.",
        role = "specialist",
        capabilities = setOf("device-control", "phone", "browser", "app-navigation"),
        modes = setOf(AssistantMode.Chat, AssistantMode.Coding),
        tools = setOf("device.*", "phone.*", "browser.*", "web.*"),
        memoryPolicy = AgentMemoryPolicy(
            readable = setOf(MemoryBoundary.SharedPreferences, MemoryBoundary.ConversationContext, MemoryBoundary.PersistentKnowledge),
            writable = setOf(MemoryBoundary.ConversationContext, MemoryBoundary.AgentWorking),
        ),
        permissions = AgentPermissions(
            fileAccess = AgentFileAccess.WorkspaceRead,
            network = true,
            deviceControl = true,
            approvalRequiredTools = setOf("payment.confirm", "settings.security", "credentials.change"),
        ),
        instructions = "Use the normal MAX safety and confirmation gates. Stop and hand control back for sign-in, CAPTCHA, payment, or account security steps.",
    )

    val all: List<AgentDefinition> = listOf(assistant, openCode, researcher, dataAnalyst, writer, deviceOperator)
}
