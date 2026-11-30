package com.hmx.assistant.core.cap.image

import com.hmx.assistant.core.tool.AgentTool

/** A group of pictures: Spend one time to generate/modify pictures and save the pictures in the workspace into the album. Saved tools are only available with user permission. */
internal object ImageGroup {
    /** All declarations (the switches of this task are not recognized); used for knownTools and running records to identify names. */
    val tools: List<AgentTool> = listOf(ImageGenerate, ImageEdit, ImageSave(ask = true))

    /** The tool actually given in this task: it does not even send a statement when it is saved and not opened. */
    fun forTask(saveEnabled: Boolean, askBeforeSave: Boolean): List<AgentTool> = buildList {
        add(ImageGenerate)
        add(ImageEdit)
        if (saveEnabled) add(ImageSave(askBeforeSave))
    }
}
