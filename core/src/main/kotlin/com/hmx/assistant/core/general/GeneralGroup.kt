package com.hmx.assistant.core.general

import com.hmx.assistant.core.tool.AgentTool

/** General tools (does not belong to which screen): wait, review, ask the user, confirm, hand over to the user, deal with obstacles, end if not done, check knowledge and skills, write down skills according to user requirements, memory, check the records of previous rounds of this conversation. In the order issued to the model. */
internal object GeneralGroup {
    val tools: List<AgentTool> = listOf(
        ToolHelp, Wait, ViewPastScreens, ViewUserScreen, AskUser, RequestConfirmation, HandToUser, HandleObstacle, EndNotDone,
        KnowledgeSearch, KnowledgeRead, SkillSearch, SkillRead, SkillSave, MemorySearch, MemorySave, MemoryEdit, ProfileEdit, HistoryRead, NoticesRead, WebSearchTool, ScheduleTask, SpawnAgent,
        TaskMemorySearch, TaskMemoryTimeline, TaskMemoryStepRead,
        com.hmx.assistant.core.self.SettingsList, com.hmx.assistant.core.self.SettingsSet,
    ) + com.hmx.assistant.core.self.SelfGroup.tools
}
