package com.hmx.assistant.core.model.usage

import com.hmx.assistant.core.agent.ContextBuilder
import com.hmx.assistant.core.agent.ContextKind
import com.hmx.assistant.core.model.TokenEstimate
import com.hmx.assistant.core.frontdesk.DeskBackground
import com.hmx.assistant.core.frontdesk.LlmBrain
import com.hmx.assistant.core.model.Author
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.Role
import com.hmx.assistant.core.model.ToolSpec
import com.hmx.assistant.core.model.Usage
import kotlinx.serialization.Serializable
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Only counts survive the request. No messages, images, tool arguments or prompt text are retained. */
@Serializable
data class RequestComposition(
    val model: String, val step: Int, val window: Int,
    val instructions: Long, val dialogue: Long, val references: Long, val toolsAndMedia: Long, val runtime: Long,
    /** A privacy-safe profile inferred only from enabled tool names. */
    val profile: String = "chat",
) {
    val total get() = instructions + dialogue + references + toolsAndMedia + runtime

    companion object {
        fun estimate(model: String, step: Int, window: Int, prompt: String, tools: List<ToolSpec>, messages: List<Message>): RequestComposition {
            var instructions = TokenEstimate.of(prompt).toLong() + tools.sumOf {
                TokenEstimate.of(it.name + it.description + it.parametersJsonSchema).toLong()
            }
            var dialogue = 0L
            var references = 0L
            var toolsAndMedia = 0L
            var runtime = 0L
            for (message in messages) for (part in message.parts) {
                when (part) {
                    is Part.Image -> toolsAndMedia += TokenEstimate.image(part.width, part.height)
                    is Part.ToolResult -> toolsAndMedia += TokenEstimate.of(part.content)
                    is Part.ToolCall -> toolsAndMedia += TokenEstimate.of(part.name) + TokenEstimate.of(part.argsJson)
                    is Part.Thinking -> dialogue += TokenEstimate.of(part.text)
                    is Part.Text -> {
                        val size = TokenEstimate.of(part.text)
                        val kind = ContextBuilder.kindOf(part.text).takeIf {
                            (message.role == Role.User && message.author == Author.MAX) ||
                                (it == ContextKind.RuntimeState && part === message.parts.last() && message.parts.size > 1)
                        }
                        when (kind) {
                            ContextKind.Memory, ContextKind.AppKnowledge, ContextKind.SiteKnowledge, ContextKind.SkillsIndex, ContextKind.ScreenMap -> references += size
                            ContextKind.UserScreen -> toolsAndMedia += size
                            ContextKind.Notice, ContextKind.Channel, ContextKind.RuntimeState, ContextKind.Observed, ContextKind.DeskNote -> runtime += size
                            ContextKind.PriorTurns -> dialogue += size
                            null -> when {
                                message.role == Role.System -> instructions += size
                                message.role == Role.Tool -> toolsAndMedia += size
                                message.role == Role.User && message.author == Author.MAX -> {
                                    when {
                                        part.text.startsWith(LlmBrain.BACKGROUND_PREFIX) -> {
                                            val memoryAt = part.text.indexOf(DeskBackground.MEMORY_HEADING)
                                            if (memoryAt >= 0) {
                                                runtime += TokenEstimate.of(part.text.substring(0, memoryAt))
                                                references += TokenEstimate.of(part.text.substring(memoryAt))
                                            } else {
                                                runtime += size
                                            }
                                        }
                                        part.text.startsWith(LlmBrain.UPDATE_PREFIX) -> runtime += size
                                        LlmBrain.isLateResultNote(part.text) -> toolsAndMedia += size
                                        else -> dialogue += size
                                    }
                                }
                                else -> dialogue += size
                            }
                        }
                    }
                }
            }
            val names = tools.map { it.name }.toSet()
            val hasPhone = names.any { it.startsWith("phone_") || it.startsWith("screen_") }
            val hasWeb = names.any { it.startsWith("web_") }
            val hasSandbox = names.any { it.startsWith("sandbox_") || it.startsWith("workspace_") }
            val profile = when {
                hasPhone && hasWeb && hasSandbox -> "all"
                hasPhone && !hasWeb && !hasSandbox -> "phone"
                hasWeb && !hasPhone && !hasSandbox -> "web"
                else -> "chat"
            }
            return RequestComposition(model, step, window, instructions, dialogue, references, toolsAndMedia, runtime, profile)
        }
    }
}

@Serializable
data class ConversationUsage(
    val input: Long = 0, val output: Long = 0, val cached: Long = 0, val cacheReportedInput: Long = 0,
    val partial: Boolean = false, val latest: RequestComposition? = null,
) {
    val cacheRate: Double? get() = if (cacheReportedInput > 0) cached.toDouble() / cacheReportedInput else null

    fun add(usage: Usage?, attempts: Int): ConversationUsage {
        if (usage == null) return if (attempts > 0) copy(partial = true) else this
        return copy(input = input + usage.inputTokens, output = output + usage.outputTokens,
            cached = cached + if (usage.cacheReported) usage.cachedInputTokens else 0,
            cacheReportedInput = cacheReportedInput + if (usage.cacheReported) usage.inputTokens else 0,
            partial = partial || attempts > 1)
    }
}

/** Attached to work owned by a conversation, including auxiliary work that outlives a task's budget. */
class ConversationMeter(private val update: ((ConversationUsage) -> ConversationUsage) -> Unit) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ConversationMeter>

    fun record(usage: Usage?, attempts: Int) = update { it.add(usage, attempts) }
    fun request(composition: RequestComposition) = update { it.copy(latest = composition) }

    /** Set at primary agent and user-facing front desk call sites. Auxiliary calls still contribute tokens. */
    internal class MainRequest(val step: Int) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<MainRequest>
    }
}
