package com.hmx.assistant.ui

import com.hmx.assistant.core.assembly.knownTools
import com.hmx.assistant.i18n.ChineseTexts
import com.hmx.assistant.i18n.ResFileTexts
import com.hmx.assistant.i18n.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ToolLabelsTest {
    @get:Rule val texts = ChineseTexts()

    /** Every tool that declares label has interface text, and the Chinese and declaration are verbatim; there is another copy in English. */
    @Test
    fun everyDeclaredLabelIsLocalized() {
        val tools = knownTools()
        val labels = ToolLabels(tools)
        val declared = tools.names.mapNotNull { n -> tools[n]?.label?.let { n to it } }
        assertTrue(declared.size > 40)
        for ((name, label) in declared) {
            assertTrue("$name: $label", label in ToolLabels.TOOL_LABELS)
            assertEquals(name, label, labels.label(name))
        }
        UiText.source = ResFileTexts.english
        assertEquals("Tap", labels.label("tap"))
        assertEquals("Open web page", labels.label("browser_navigate"))
        assertEquals("Browse device files", labels.label("list_device_files"))
        assertEquals("Copy device file", labels.label("copy_device_file"))
    }

    /** For tools that do not declare label, the interface text is searched by the tool name; if it cannot be found, the tool name itself is displayed. */
    @Test
    fun toolWithoutDeclaredLabelIsLocalizedByName() {
        val labels = ToolLabels(knownTools())
        assertEquals("发送到我的微信", labels.label("wechat_send_owner"))
        assertEquals("unknown_tool_name", labels.label("unknown_tool_name"))
        UiText.source = ResFileTexts.english
        assertEquals("Send to my WeChat", labels.label("wechat_send_owner"))
    }
}
