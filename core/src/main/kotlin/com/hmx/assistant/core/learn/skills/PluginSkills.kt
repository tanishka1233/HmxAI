package com.hmx.assistant.core.learn.skills

import com.hmx.assistant.core.learn.knowledge.GuideInfo

/** The kind name of the plug-in skill is `<plugin-id>/<skill-name>`, which is read-only and appears or disappears when the plug-in is enabled/disabled. */
const val PLUGIN_KIND = "plugin"

/** The read-only skill provided by the plug-in is enabled; the implementation is provided by the app layer and is read as currently registered. */
interface PluginSkills {
    /** Only skills with plugins enabled are returned; kind = [PLUGIN_KIND],name = `<pluginId>/<skillName>`. */
    fun entries(): List<GuideInfo>

    /** Read the text of a file (SKILL.md or attachment, remove the header); if not read, return null. */
    fun read(info: GuideInfo, file: String): String?
}
