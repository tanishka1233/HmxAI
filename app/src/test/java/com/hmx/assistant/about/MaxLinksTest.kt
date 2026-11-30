package com.hmx.assistant.about

import org.junit.Rule
import com.hmx.assistant.i18n.ChineseTexts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI
import java.net.URLDecoder

class MaxLinksTest {
    @get:Rule val texts = ChineseTexts()

    private val device = MaxLinks.Device("Google", "Pixel 8", "14", 34, "0.1.0", "65fcf92")

    @Test
    fun bodyHasThreePrefilledLines() {
        val lines = MaxLinks.issueBody(device).lines()
        assertEquals("- 机型：Google Pixel 8", lines[0])
        assertEquals("- 安卓版本：14（SDK 34）", lines[1])
        assertEquals("- MAX 版本：0.1.0（构建 65fcf92）", lines[2])
        assertTrue(lines.contains("### 遇到了什么问题"))
        assertTrue(lines.contains("### 做了哪几步"))
        assertTrue(lines.contains("### 期望是什么样"))
        // Diagnostic information is not automatically brought: the user is only prompted where to copy it.
        assertTrue(lines.contains("### 诊断信息"))
        assertTrue(lines.contains("（可选）在 MAX「关于 › 反馈问题 › 复制诊断信息」复制后粘贴在这里"))
    }

    /** If the manufacturer's name is already included in the model number, do not write it again. */
    @Test
    fun modelNotDoubled() {
        val body = MaxLinks.issueBody(device.copy(manufacturer = "samsung", model = "SAMSUNG SM-S9180"))
        assertTrue(body.startsWith("- 机型：SAMSUNG SM-S9180\n"))
    }

    @Test
    fun issueUrlIsEncoded() {
        val url = MaxLinks.issueUrl(device)
        assertTrue(url.startsWith("https://github.com/tanishka1233/HmxAI/issues/new?title=&body="))
        val query = url.substringAfter('?')
        assertFalse("no raw spaces or newlines", query.any { it == ' ' || it == '\n' || it == '+' })
        assertFalse("no raw non-ASCII", query.any { it.code > 127 })
        // Can be parsed as legal URI, and the text is decoded back to its original form
        URI(url)
        val body = URLDecoder.decode(query.substringAfter("body="), "UTF-8")
        assertEquals(MaxLinks.issueBody(device), body)
    }
}
