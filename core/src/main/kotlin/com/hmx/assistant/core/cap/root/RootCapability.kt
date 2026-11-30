package com.hmx.assistant.core.cap.root

import com.hmx.assistant.core.capability.Capability
import com.hmx.assistant.core.capability.CapabilityKey
import com.hmx.assistant.core.capability.CapabilityStatus
import com.hmx.assistant.core.capability.PromptEnv
import com.hmx.assistant.core.prompt.Prompts
import com.hmx.assistant.core.tool.AgentTool
import com.hmx.assistant.core.tool.ToolContext

internal const val ROOT = "root"

/** The port for running commands with root: On a mobile phone that has been root, when the user turns on "Allow MAX to execute root commands", it is given by App, otherwise it will not be given (the tool will not be registered). */
interface RootPort {
    /** Run [command] with root, up to [timeoutMs]. It will block and switch to the IO thread by itself. */
    suspend fun run(command: String, timeoutMs: Long): RootRun
}

/** The end of a root command. */
sealed interface RootRun {
    /**
     * Ran away. [stdout], [stderr] can keep up to 1 MB each, any more will be discarded and counted [droppedBytes]; [timedOut]: The time limit is over.
     */
    data class Done(
        val exitCode: Int, val timedOut: Boolean, val stdout: String, val stderr: String, val droppedBytes: Long, val durationMs: Long,
    ) : RootRun

    /** su declined (the user revoked the authorization in the root manager). */
    data object Denied : RootRun

    /** su No reply. */
    data object NoAnswer : RootRun

    /** su cannot be found on the phone. */
    data object Unavailable : RootRun
}

/**
 * root Command: A tool [RootRunCommand]. It is installed only when the user opens it and App gives the port; it does not move the screen and does not close it (there is only one tool).
 * Ask the user first when asking for commands that will change things (tools are declared by parameters, see [RootRunCommand.approvalRisk]).
 */
internal class RootCapability(val port: RootPort) : Capability {
    override val id = ROOT

    override fun status(): CapabilityStatus = CapabilityStatus.Available

    override fun tools(): List<AgentTool> = RootGroup.tools

    override fun sections(env: PromptEnv): List<String> =
        if (RootGroup.tools.any { it.name in env.offered }) listOf(env.gate(Prompts.capability(ROOT))) else emptyList()

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = this
    }

    companion object {
        val KEY = CapabilityKey<RootCapability>(ROOT)
    }
}

internal val ToolContext.rootPort: RootPort? get() = this[RootCapability.KEY]?.port
