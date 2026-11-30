package com.hmx.assistant.cap.web

/**
 * The blob content (base64) of the page returned in segments. I don’t believe the length, length of each paragraph, and cumulative length reported on the page:
 * If the reported length exceeds the upper limit of [maxBytes] converted to base64 (4 words per 3 bytes, plus padding margin), it will be rejected before allocation;
 * It is not pre-allocated according to the length of the message; each paragraph can have at most [chunk] words, and the total length does not exceed the length of the message.
 */
internal class BlobChunks(private val declared: Int, private val maxBytes: Long, private val chunk: Int = CHUNK) {
    sealed interface Outcome {
        class Ok(val bytes: ByteArray) : Outcome
        class Failed(val error: String) : Outcome
    }

    private val sb = StringBuilder()

    /** Can the reported length be accepted? If not, give the reason. */
    fun refusal(): String? = when {
        declared < 0 -> UNREADABLE
        declared > maxBase64(maxBytes) -> WebDownloads.TOO_LARGE
        else -> null
    }

    val received: Int get() = sb.length
    val complete: Boolean get() = sb.length >= declared

    /** Accept the next paragraph; if it is too long or exceeds the reported length, it will be a failure reason. */
    fun add(part: String): String? {
        if (part.length > chunk) return UNREADABLE
        if (sb.length.toLong() + part.length > declared) return UNREADABLE
        sb.append(part)
        return null
    }

    fun finish(): Outcome {
        val bytes = runCatching { java.util.Base64.getDecoder().decode(sb.toString()) }.getOrNull() ?: return Outcome.Failed(UNREADABLE)
        if (bytes.size > maxBytes) return Outcome.Failed(WebDownloads.TOO_LARGE)
        return Outcome.Ok(bytes)
    }

    companion object {
        /** Same as BLOB_CHUNK for page.js. */
        const val CHUNK = 1 shl 20
        const val UNREADABLE = "unreadable"

        fun maxBase64(maxBytes: Long): Long = maxBytes * 4 / 3 + 8
    }
}
