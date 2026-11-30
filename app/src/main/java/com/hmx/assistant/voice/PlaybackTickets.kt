package com.hmx.assistant.voice

/**
 * Generation token of playback request: Each new playback request (begin) invalidates all previous generations, and the same is true for active stop (invalidate).
 * The file writing completion callback of the old request and the MediaPlayer callback (prepared/completion/error/focus) are first compared with [owns],
 * If it doesn't match, just discard it - old requests will not be linked to new requests when switching across pages or quickly.
 * Only read and write on the main thread.
 */
internal class PlaybackTickets {
    private var generation = 0L

    /** New playback request: invalidate all previous generations and return this generation. */
    fun begin(): Long = ++generation

    /** Active stop: Callbacks that have been issued and are still on the way (such as prepare completed) will be invalidated. */
    fun invalidate() {
        generation++
    }

    /** [ticket] Is it the current generation: only if it is allowed to change the player status. */
    fun owns(ticket: Long): Boolean = ticket == generation
}
