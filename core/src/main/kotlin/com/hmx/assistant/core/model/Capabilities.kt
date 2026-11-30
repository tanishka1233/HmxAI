package com.hmx.assistant.core.model

data class Capabilities(
    val toolCalls: Boolean,
    val vision: Boolean,
    val contextTokens: Int,
    val reasoning: Boolean,
    /**
     * The accuracy of image positioning (boxing elements on screenshots) has been verified. The points framed by the unverified model, find_visually must be submitted with additional supporting evidence.
     */
    val groundingVerified: Boolean = false,
    /** How the server reuses the same prompt word at the beginning (to save money and speed up); it is up to the adapter to decide whether to include a cache mark in the request. */
    val promptCaching: PromptCaching = PromptCaching.Implicit,
    /** The upper limit of images requested at one time is clearly announced by the service provider; do not guess if it is unknown. */
    val maxImages: Int = Int.MAX_VALUE,
    /** Optional local compression trigger point, counted as token for the entire request. */
    val compactionTriggerTokens: Int? = null,
    /** Compression is triggered based on the number of rounds: if the round trip of the living tool exceeds keepRecent + this value, it will be folded (null = not based on the number of rounds, only based on size). */
    val compactionEveryRounds: Int? = null,
)

/**
 * [Implicit]: The server automatically reuses the same starting point, without marking it in the request. [Explicit]: Mark the cache location on the message (cache_control),
 * If not marked, it will not be reused. [None]: Do not reuse.
 */
enum class PromptCaching(val wire: String) {
    Implicit("implicit"), Explicit("explicit"), None("none");

    companion object {
        fun of(wire: String?): PromptCaching = entries.firstOrNull { it.wire == wire } ?: Implicit
    }
}

enum class ModelRole { Main, Vision, Light }
