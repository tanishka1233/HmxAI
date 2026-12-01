package com.hmx.assistant.cap.phone.display

/**
 * The input port of the virtual screen window in the dialogue: the user clicks/swipes on the preview screen, and the converted virtual screen logical coordinates are injected.
 * [fx] / [fy] are the 0..1 coordinates relative to the preview screen (upper left corner 0,0, lower right corner 1,1), which are converted according to the current logical width and height of the virtual screen.
 * It will only be called when the user has turned on "Allow me to operate directly in the small window" and the small window has been expanded.
 */
interface PipInput {
    /** Click (fx, fy) on the preview screen. */
    suspend fun tap(fx: Float, fy: Float)

    /** Slide a finger along [points](0..1 coordinates), and it takes about [durationMs] milliseconds from pressing to lifting; at least two points. */
    suspend fun swipe(points: List<Pair<Float, Float>>, durationMs: Long)

    /** Press the return key once on the virtual screen. */
    suspend fun back()
}
