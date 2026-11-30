package com.hmx.assistant.core.agent

import com.hmx.assistant.core.model.Author
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.Role
import com.hmx.assistant.core.prompt.Feedback
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val PROGRESS_CALL = "task_progress"

internal fun List<Part>.firstActionCall(): Part.ToolCall? =
    filterIsInstance<Part.ToolCall>().firstOrNull { it.name != PROGRESS_CALL }

/** Keep the provider's original calling sequence and ID. The verification of the progress text block was mistakenly written as a call, but only one actual action is still executed. */
internal class ReplyCalls(parts: List<Part>, accept: (CompletionPlanBlock.Extracted) -> Boolean) {
    private val calls = parts.filterIsInstance<Part.ToolCall>()
    val actions = calls.filter { it.name != PROGRESS_CALL }
    val action = actions.firstOrNull()
    val isEmpty = calls.isEmpty()

    private val reports = calls.filter { it.name == PROGRESS_CALL }.associate { call ->
        val ok = accept(CompletionPlanBlock.fromCall(call.argsJson))
        call.id to Part.ToolResult(call.id, buildJsonObject {
            put("ok", ok)
            if (!ok) put("error", "invalid_task_progress")
            put("message", Feedback["progress_call_format"])
        }.toString(), isError = !ok)
    }

    fun results(executed: Part.ToolResult? = null): Message {
        val results = calls.map { call ->
            if (executed != null && call.id == executed.callId) executed
            else reports[call.id] ?: Part.ToolResult(call.id, buildJsonObject {
                put("ok", false)
                put("error", "parallel_tool_call_skipped")
                put("message", Feedback["parallel_call_skipped"])
            }.toString(), isError = true)
        }
        return Message(Role.Tool, results, Author.MAX)
    }
}
