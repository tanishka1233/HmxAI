package com.hmx.assistant.core.tool

import kotlinx.serialization.json.JsonObject

/**
 * The layer that is shared by interface capabilities (mobile phones and web pages) does what it does before and after each call: which screen is being operated, a glance at the actual effect before and after the action, and the interface after the action is attached.
 * Wait for the interface to stabilize and look like it is at this moment. The distributor only uses this interface and does not know the interface states such as screen reading, elements, and numbers; the specific implementation is provided by the assembly layer at the beginning.
 * id refers to screen capabilities.
 */
internal interface SurfaceLayer {
    /** The screen being operated at the moment; the screen that was last successfully operated when there is no call in progress, and the first screen when the task starts. */
    val current: String

    /** At the beginning of a call, the effect is on the [id] screen; if it is not a screen or is not provided, the current screen will be used. */
    fun enter(id: String?)

    /** When that call ends; [succeeded], its screen becomes the most recently operated screen. */
    fun leave(succeeded: Boolean)

    /** Which screen does this tool work on; non-screen tools are null. */
    fun surfaceOf(tool: AgentTool?): String?

    /** The result given to the model (not executed) when using the tool number of another screen to operate this screen is null which cannot be recognized or used. */
    fun misaimed(tool: AgentTool, args: JsonObject, tools: ToolIndex): ToolExecution?

    /** This call is not on the interface (or it does not go to [around]): the action target left last time is not retained. */
    fun skip()

    /**
     * Encapsulate the tool execution once: make preparations on the interface before, [body] to get "This time the actual effect will be reported from the side of the interface" or not, and then do the finishing touches on the interface
     * (Press [inlineScreen] to attach interface differences, attach pictures, report effects, and clear points obtained from looking at pictures).
     */
    suspend fun around(tool: AgentTool, args: JsonObject, inlineScreen: Boolean, body: suspend (reportsEffect: Boolean) -> ToolExecution): ToolExecution

    /** When it is on, the target element and anchor point are taken before the write operation is executed (set by the loop when the playback switch is on). */
    var captureTargets: Boolean

    /** The running record uses: the port number corresponding to the model number at this moment; if not, it is empty. */
    fun portRecord(tool: AgentTool?, args: JsonObject): JsonObject

    /** Which reads are also visible to the model at this time (by number). */
    fun setVisible(ids: Set<String>)

    /** Wait until the recently operated screen is stable, up to [timeoutMs]; if the status cannot be read, return as usual. */
    suspend fun settle(timeoutMs: Long)

    /** The words that can be seen on the screen that was recently operated (one for each element, no number is registered); if not read, it is empty. */
    suspend fun visibleText(): List<String>

    /**
     * Wait until [until] is true on the recently operated screen, or if you see an accident, the time limit is reached, and [interrupted] is true (the user interrupts), then wait no longer;
     * The time is calculated as [clock]. Screen reading does not register the number.
     */
    suspend fun waitUntil(until: Until, clock: () -> Long, interrupted: () -> Boolean): UntilOutcome

    /** The frame of the recently operated screen and its frame number; protected and cannot be captured is null. */
    suspend fun imageNow(): Pair<ByteArray, Int>?

    /** What it looks like at the moment (the content and the screen are at the same moment); when nothing is opened, it is null. The observation has not yet been recorded in the ledger. */
    suspend fun viewNow(): ToolDispatcher.Glance?

    /** The current version of that place (mobile version, computer version of the website); it is not available or cannot be read as null. */
    suspend fun mode(): String?
}
