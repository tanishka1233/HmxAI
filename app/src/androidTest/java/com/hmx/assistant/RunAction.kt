package com.hmx.assistant

import com.hmx.assistant.core.action.ActionExecutor
import com.hmx.assistant.core.action.ActionRecorder
import com.hmx.assistant.core.action.Origin
import com.hmx.assistant.core.action.execution
import com.hmx.assistant.core.safety.guard.OperationGuards
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.run.record.RunSink
import com.hmx.assistant.core.tool.ToolDispatcher
import com.hmx.assistant.core.tool.ToolExecution

/** Directly make a tool call in the device test: the same execution entry as the product (no confirmation level, no waiting for lock screen). */
suspend fun ToolDispatcher.runAction(call: Part.ToolCall): ToolExecution =
    ActionExecutor(this, OperationGuards(), null, gate = {}, recorder = ActionRecorder(RunSink.NONE)).run(call, Origin.Model(0)).execution()
