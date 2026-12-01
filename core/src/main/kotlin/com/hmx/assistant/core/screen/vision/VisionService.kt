package com.hmx.assistant.core.screen.vision

import com.hmx.assistant.core.model.Author
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.ModelError
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.Role

/**
 * Let the visual model look at the picture and answer a question. Only build it if there is a model that can be viewed in the settings;
 * The caller is responsible not to pass in the protected page or payment page.
 *
 * Universal multi-level waterfall backup is now supported (Waterfall Chain):
 * When the main visual model encounters 429, 503, timeout or quota exhaustion, it will automatically and smoothly switch to the backup visual model to ensure that tasks are not interrupted and blinding is not caused.
 */
class VisionService(
    private val model: ChatModel,
    val ops: ImageOps,
    private val fallbacks: List<ChatModel> = emptyList(),
    private val onModelSwitch: ((from: ChatModel, to: ChatModel, error: ModelError) -> Unit)? = null,
) {
    /** Construct a complete visual waterfall flow linked list */
    constructor(
        models: List<ChatModel>,
        ops: ImageOps,
        onModelSwitch: ((from: ChatModel, to: ChatModel, error: ModelError) -> Unit)? = null,
    ) : this(models.first(), ops, models.drop(1), onModelSwitch)

    /** Visual model chain: main model + all backup models */
    val chain: List<ChatModel> = listOf(model) + fallbacks

    /** When the actual response model is not distinguished, the positioning can be trusted only if the entire chain has been verified. */
    val groundingVerified: Boolean get() = chain.all { it.capabilities.groundingVerified }

    data class Answer(val text: String, val groundingVerified: Boolean)

    /**
     * One call without tools.
     * When the main visual model throws [ModelError], if there is a backup model on the link, it will automatically switch and continue execution.
     */
    suspend fun ask(system: String, text: String, images: List<ByteArray>): String =
        askWithGrounding(system, text, images).text

    /** The credibility is returned with this answer, and concurrent or subsequent re-viewing cannot change the attributes of the model to which the coordinates belong. */
    suspend fun askWithGrounding(system: String, text: String, images: List<ByteArray>): Answer {
        val parts = listOf(Part.Text(text)) + images.map { ModelImage.part(it, ops) }
        val messages = listOf(Message(Role.User, parts, Author.MAX))
        var lastError: ModelError? = null

        for (i in chain.indices) {
            val candidate = chain[i]
            try {
                val reply = candidate.complete(system, messages, emptyList())
                val answer = reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
                if (answer.isBlank()) throw ModelError.BadResponse("The vision model returned no answer")
                return Answer(answer, candidate.capabilities.groundingVerified)
            } catch (e: ModelError) {
                lastError = e
                val next = chain.getOrNull(i + 1)
                if (next != null) {
                    onModelSwitch?.invoke(candidate, next, e)
                    continue
                }
            }
        }
        throw lastError ?: ModelError.BadResponse("The vision model returned no answer")
    }
}
