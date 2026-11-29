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

/** 设备测试里直接做一个工具调用:和产品一样经执行入口(不配确认关卡,不等锁屏)。 */
suspend fun ToolDispatcher.runAction(call: Part.ToolCall): ToolExecution =
    ActionExecutor(this, OperationGuards(), null, gate = {}, recorder = ActionRecorder(RunSink.NONE)).run(call, Origin.Model(0)).execution()
