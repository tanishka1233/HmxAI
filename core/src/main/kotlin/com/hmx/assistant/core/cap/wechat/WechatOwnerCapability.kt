package com.hmx.assistant.core.cap.wechat

import com.hmx.assistant.core.capability.Capability
import com.hmx.assistant.core.capability.CapabilityKey
import com.hmx.assistant.core.capability.CapabilityStatus
import com.hmx.assistant.core.capability.PromptEnv
import com.hmx.assistant.core.prompt.Prompts
import com.hmx.assistant.core.tool.AgentTool
import com.hmx.assistant.core.tool.Args
import com.hmx.assistant.core.tool.Risk
import com.hmx.assistant.core.tool.ToolContext
import com.hmx.assistant.core.tool.ToolDef
import com.hmx.assistant.core.tool.ToolExecution
import com.hmx.assistant.core.tool.Verb
import com.hmx.assistant.core.tool.str
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Deliver the task results to the owner's WeChat exit; binding verification, deduplication and real sending are all on the app side, core only recognizes this interface. */
fun interface WechatOwnerPort {
    suspend fun send(text: String): WechatOwnerResult
}

/**
 * One push ending. [Uncertain] is "submitted to the channel but did not receive confirmation". It is the same as failure and tells the model truthfully, and automatic resending is not allowed;
 * [message] is the truth shown to the model (reason for failure, reason for unavailability), and the result is entered as it is.
 */
data class WechatOwnerResult(val status: Status, val message: String? = null) {
    enum class Status { Delivered, Uncertain, Failed, Unavailable }
}

/** A language's gate mode: the sending verb and the host target both appear, and there is no negative word before the verb, it is considered to be clearly sent. */
private class GatePattern(val verb: Regex, val target: Regex, val negation: Regex)

/** Table of explicit intent patterns for each language; add a line here for future languages. */
private val GATE_PATTERNS = listOf(
    GatePattern(
        verb = Regex("发送|发到|发给|推送|推给|推到|转发|传给|发"),
        target = Regex("我的?微信"),
        negation = Regex("不|别|无需"),
    ),
    GatePattern(
        verb = Regex("\\b(?:send|deliver|forward|push)\\b", RegexOption.IGNORE_CASE),
        target = Regex("\\bmy wechat\\b", RegexOption.IGNORE_CASE),
        negation = Regex("\\b(?:don't|do not|never)\\b", RegexOption.IGNORE_CASE),
    ),
)

/**
 * Does the user's opening sentence ([goal] clearly say "send the results to my WeChat".
 * The verb and the target are matched in the entire sentence respectively, and there is no word distance window (long sentences are still common in real requests); the negative word only depends on whether it appears before the sending verb,
 * Not releasing the goods if they are not obtained on time - this gate only determines whether the tools can be supplied or not. It is better to have a shortage than to have an excess supply.
 */
fun explicitWechatOwnerRequest(goal: String): Boolean = GATE_PATTERNS.any { p ->
    val verb = p.verb.find(goal) ?: return@any false
    if (!p.target.containsMatchIn(goal)) return@any false
    p.negation.find(goal)?.let { it.range.first < verb.range.first } != true
}

/**
 * The owner's WeChat push capability: Only when the user explicitly says "Send me WeChat" in the task and app has a bound delivery exit on one side, wechat_send_owner will be given to the model.
 * When the port is empty, no tool or paragraph will appear (the assembly layer decides whether to install it or not based on this, see TaskTools to enclose its anonymous Provider).
 */
internal class WechatOwnerCapability(private val port: WechatOwnerPort?) : Capability {
    override val id: String = WECHAT_OWNER

    override fun status(): CapabilityStatus =
        if (port != null) CapabilityStatus.Available else CapabilityStatus.Unavailable("owner push channel not bound")

    override fun tools(): List<AgentTool> = if (port == null) emptyList() else wechatOwnerAgentTools

    override fun sections(env: PromptEnv): List<String> =
        if (port != null && env.isOpen(id) && SEND_OWNER in env.offered) listOf(SECTION) else emptyList()

    override fun onTaskStart(ctx: ToolContext) {
        port?.let { ctx[KEY] = it }
    }

    companion object {
        const val WECHAT_OWNER = "wechat_owner"
        const val SEND_OWNER = "wechat_send_owner"
        /** The upper limit (words) of text that can be pushed at one time. */
        const val TEXT_MAX = 4000
        val KEY = CapabilityKey<WechatOwnerPort>(WECHAT_OWNER)

        /** Code of Conduct: Tools are supplied with the system prompt word. */
        private const val SECTION = "WeChat owner push: the user explicitly asked for this task's result to be sent to their bound WeChat chat. " +
            "Call wechat_send_owner once, when the task is done, with only the final result and any honest uncertainty. " +
            "A delivered status means the channel accepted the text, not that the owner has read it. " +
            "If delivery fails or is uncertain, report exactly that and never resend on your own. " +
            "Never use the WeChat app or a browser chat as a substitute for this tool."
    }
}

/** All tools with this capability; stateless, ports are entered into the tool context at mission start via [WechatOwnerCapability.KEY] . */
internal val wechatOwnerAgentTools: List<AgentTool> = listOf(WechatSendOwner())

private class WechatSendOwner : AgentTool {
    override val capability = WechatOwnerCapability.WECHAT_OWNER
    override val verb = Verb.WechatSendOwner
    override val risk = Risk.Write
    override val offScreen = true
    override val logged = true
    override val def = ToolDef(
        WechatOwnerCapability.SEND_OWNER,
        Prompts.tool(WechatOwnerCapability.SEND_OWNER),
        mapOf("text" to str("Final result text to deliver to the owner's bound WeChat chat.")),
        listOf("text"),
    )

    /** The tool is not available when the ability is not assembled (no export is bound), please double-check. */
    override fun available(ctx: ToolContext) = ctx[WechatOwnerCapability.KEY] != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val port = ctx[WechatOwnerCapability.KEY]
            ?: return ToolExecution(buildJsonObject {
                put("ok", false)
                put("error", "wechat_owner_unavailable")
                put("status", WechatOwnerResult.Status.Unavailable.name.lowercase())
            })
        val text = a.str("text", min = 1, max = WechatOwnerCapability.TEXT_MAX)!!
        val result = port.send(text)
        return ToolExecution(buildJsonObject {
            put("ok", result.status == WechatOwnerResult.Status.Delivered)
            put("status", result.status.name.lowercase())
            result.message?.let { put("text", it) }
        })
    }
}
