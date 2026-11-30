package com.hmx.assistant.core.safety.guard

import com.hmx.assistant.core.model.Part
import kotlinx.serialization.json.JsonObject

/** Guards for tools that do not move the screen (such as sandboxes), one for each task; screen guards do not look at these tools. */
interface OffScreenGuard {
    /** Conclusion of calling a halt; failure to call a halt is null. */
    val stop: GuardVerdict?

    /** When the quota of this type of tool is used up, the result of the execution is replaced; if it is not used up, it will be null. */
    fun exhausted(tool: String): JsonObject?

    /** Adjust the call according to the remaining amount before execution; return as is without adjustment. */
    fun capTimeout(call: Part.ToolCall, args: JsonObject): Part.ToolCall

    /** Conclusion after execution. */
    fun result(tool: String, args: JsonObject, content: JsonObject): List<GuardVerdict>
}
