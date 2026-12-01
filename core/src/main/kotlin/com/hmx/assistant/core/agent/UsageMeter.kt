package com.hmx.assistant.core.agent

import com.hmx.assistant.core.model.TokenEstimate
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.Role
import com.hmx.assistant.core.model.Usage
import kotlin.math.ceil

/**
 * How big will the next request be (system prompt word + tool definition + message, the same caliber as [ContextLimits]? The fixed overhead is only counted once:
 *
 * - With anchor point (the latest reply with real usage of the same model): the input of that request token (reported by the service provider, including the prompt word and tool definition at that time)
 * + The output that will be sent out again in this reply (the output minus the thoughts token reported separately by the service provider, thoughts do not count as context growth)
 * + An estimate of subsequent messages + An estimate of how fixed overhead has changed since that time (expanding a set of tools, etc.).
 * - No anchor point (the first step, the model was changed, and it was just compressed): message + fixed overhead, all estimated.
 *
 * The estimate is always [TokenEstimate] multiplied by the same calibration ratio [scale](see [ContextCompressor.scale]).
 */
internal object UsageMeter {
    /** The actual cost of a reply, and an estimate of the fixed cost of making that request (without multiplying the ratio). */
    data class Anchor(val usage: Usage, val overhead: Int)

    fun of(messages: List<Message>, overhead: Int, scale: Double, anchorOf: (Message) -> Anchor? = { null }): Int {
        val at = messages.indexOfLast { it.role == Role.Assistant && anchorOf(it) != null }
        if (at < 0) return estimate(TokenEstimate.of(messages) + overhead, scale)
        val a = anchorOf(messages[at])!!
        val later = TokenEstimate.of(messages.subList(at + 1, messages.size)) + (overhead - a.overhead)
        return a.usage.inputTokens + resent(a.usage) + estimate(later, scale)
    }

    /** The part of the reply that will be sent as input next time: the output minus the thoughts reported separately token. */
    fun resent(u: Usage): Int = (u.outputTokens - u.reasoningTokens).coerceAtLeast(0)

    fun estimate(tokens: Int, scale: Double): Int = ceil(tokens * scale).toInt()
}
