package com.hmx.assistant.task

import com.hmx.assistant.DeviceTaskState
import com.hmx.assistant.core.model.Capabilities
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.ModelReply
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.StopReason
import com.hmx.assistant.core.model.ToolSpec
import com.hmx.assistant.core.prompt.Prompts
import com.hmx.assistant.core.safety.verify.Verifier
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger

/** Script model for real machine testing: Every time complete first reports (number of times, received history), and then waits for the test to feed the next tool call. */
class ScriptedModel : ChatModel {
    class Call(val number: Int, val messages: List<Message>)

    override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 64_000, reasoning = false)
    private val calls = Channel<Call>(Channel.UNLIMITED)
    private val replies = Channel<List<Part>>(Channel.UNLIMITED)
    private val n = AtomicInteger()
    /** The number of pre-completion verification requests received. */
    val verifierRequests = AtomicInteger()
    /** The number of requests to write the account after stopping; return [stopSummary](defaults to blank, meaning assemble directly from the record), it does not account for the script and does not count. */
    val summaryRequests = AtomicInteger()
    @Volatile var stopSummary: String = ""
    /** Fixed answer for verification; default passed. */
    @Volatile var verdict: String = PASS
    /**
     * When a task initiated from the interface proposes the first tool call, it will ask another model "whether the user is discussing, reading, or operating"; this is the model that is asked when there is no lightweight model.
     * The default fixed answer is ACT (the test scripts are all operational tasks), which does not occupy the script and does not count; when you want to test other judgments, change it to READ / DISCUSS,
     * When set to null, this question needs to be tested like other calls.
     */
    @Volatile var intent: String? = "ACT"

    override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
        if (system == Prompts.role("task_stages")) return ModelReply(listOf(Part.Text("[]")), StopReason.EndTurn, null)
        // Verification before submitting the answer: Fixed answer, no script account and no counting
        if (system == Verifier.PROMPT) {
            verifierRequests.incrementAndGet()
            return ModelReply(listOf(Part.Text(verdict)), StopReason.EndTurn, null)
        }
        if (system == SUMMARY_PROMPT) {
            summaryRequests.incrementAndGet()
            return ModelReply(listOf(Part.Text(stopSummary)), StopReason.EndTurn, null)
        }
        // Give the new conversation a title: fixed answer, does not occupy the script and does not count
        if (system == TITLE_PROMPT) return ModelReply(listOf(Part.Text("测试对话")), StopReason.EndTurn, null)
        intent?.let { if (system == INTENT_PROMPT) return ModelReply(listOf(Part.Text(it)), StopReason.EndTurn, null) }
        calls.send(Call(n.incrementAndGet(), messages))
        val parts = replies.receive()
        return ModelReply(parts, if (parts.any { it is Part.ToolCall }) StopReason.ToolUse else StopReason.EndTurn, null)
    }

    /** [say] is what the model says incidentally at this step (displayed below the step on the interface). */
    fun feed(name: String, args: String = "{}", say: String? = null) =
        replies.trySend(listOfNotNull(say?.let { Part.Text(it) }, Part.ToolCall("c${n.get()}", name, args)))

    /** Reply without call: The final answer given to the user, and the task ends (it will be returned once if the check is not correct). */
    fun answer(text: String) = replies.trySend(listOf(Part.Text(text)))

    companion object {
        private val INTENT_PROMPT by lazy { Prompts.role("intent_gate") }
        private val SUMMARY_PROMPT by lazy { Prompts.role("stop_summary") }
        private val TITLE_PROMPT by lazy { Prompts.role("conversation_title") }
        const val PASS = """{"checks": [{"criterion": "屏幕上显示了要的结果", "status": "met", "quote": null}], "verdict": "pass", "reason": "脚本"}"""
        const val CANNOT_VERIFY = """{"checks": [{"criterion": "屏幕上显示了要的结果", "status": "unknown", "quote": null}], "verdict": "cannot_verify", "reason": "脚本:看不到结果"}"""
    }

    fun awaitCall(): Call = runBlocking {
        withTimeoutOrNull(30_000) { calls.receive() } ?: error("model not called; task state ${DeviceTaskState.state.value}")
    }
}
