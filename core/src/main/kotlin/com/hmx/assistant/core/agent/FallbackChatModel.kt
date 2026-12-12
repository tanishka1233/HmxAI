package com.hmx.assistant.core.agent

import com.hmx.assistant.core.model.Capabilities
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.ModelError
import com.hmx.assistant.core.model.ModelReply
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.StreamingChatModel
import com.hmx.assistant.core.model.ToolSpec
import kotlinx.coroutines.CancellationException

/**
 * A series of models arranged in order (the main model is at the front, followed by the backup model), and when a transferable error is encountered, replace it with the next one. For front desk (chat and call) use:
 * They do not go through [ModelCaller], nor do they have model groups and health records like [GroupPool], only an ordered backup chain.
 *
 * The semantics of changing models are the same as the bypass transfer of [GroupPool]: switching to the second one removes the thinking content of other models and the private fields of tool calls
 * ([stripForeignPrivate]), if you have spoken a word in the stream, use onText("") to clear it before looking at the next one.
 *
 * When every member of the chain fails, the error handed back is not just the last member's: like [ModelCaller], the first (primary) failure is the cause and the other members are listed in
 * [ModelError.ChainFailed]. Otherwise a request the user sent to Gemini could be reported as "ChatGPT quota used up" only because a backup happened to fail last.
 */
class FallbackChatModel(
    private val models: List<ChatModel>,
) : StreamingChatModel {
    init {
        require(models.isNotEmpty()) { "FallbackChatModel requires at least one model" }
    }

    override val capabilities: Capabilities
        get() = models.first().capabilities

    override val name: String
        get() = models.first().name

    override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
        attempt(system, messages, tools, onText = null)

    override suspend fun completeStreaming(
        system: String,
        messages: List<Message>,
        tools: List<ToolSpec>,
        onText: (String) -> Unit,
    ): ModelReply = attempt(system, messages, tools, onText)

    private suspend fun attempt(system: String, messages: List<Message>, tools: List<ToolSpec>, onText: ((String) -> Unit)?): ModelReply {
        val failures = ArrayList<Pair<String, ModelError>>()
        for ((index, model) in models.withIndex()) {
            // The main model looks as it is above; when it is switched to the backup model, it cannot read other people’s private fields, and it is often directly rejected when sent as it is.
            val view = if (index == 0) messages else stripForeignPrivate(messages)
            try {
                return if (onText != null && model is StreamingChatModel) {
                    model.completeStreaming(system, view, tools, onText)
                } else {
                    model.complete(system, view, tools).also { r ->
                        if (onText != null) {
                            r.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
                                .takeIf { it.isNotEmpty() }?.let(onText)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onText?.invoke("")
                if (e is ModelError) failures += model.name to e
                if (index == models.lastIndex || !canFailover(e)) throw terminal(e, failures)
            }
        }
        throw IllegalStateException("FallbackChatModel has no models")
    }

    /**
     * Which error represents the whole chain:
     * - a task/daily budget error wins (the same rule as [ModelCaller]);
     * - only one member was tried, or a member failed with something a [ModelError] cannot describe: hand over that error as is;
     * - otherwise the primary error is the cause and every member's error is listed.
     */
    private fun terminal(e: Exception, failures: List<Pair<String, ModelError>>): Exception {
        val budget = (failures.map { it.second } + (e as? ModelError)).firstOrNull {
            it is ModelError.TaskBudgetExceeded || it is ModelError.DailyBudgetExceeded
        }
        if (budget != null) return budget
        if (e !is ModelError || failures.size < 2) return e
        return ModelError.ChainFailed(failures.first().second, failures)
    }

    private fun canFailover(e: Throwable): Boolean =
        FailoverPolicy.canFailover(e) ||
            e is ModelError.GroupExhausted ||
            e is ModelError.GroupUnavailable
}
