package com.hmx.assistant.core.frontdesk

import com.hmx.assistant.core.agent.Conversation
import com.hmx.assistant.core.agent.DeskTurn
import com.hmx.assistant.core.agent.Turn
import com.hmx.assistant.core.model.Part
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The user only sees words that can be read by the MAX: model (prompt words for replies, calls, phone calls, background markers for each round, tool descriptions, previous rounds of the task)
 * You cannot use the term internal layering, otherwise the model will just say "leave it to the backend". The only exception is the one in the prompt that clearly says "Don't say that."
 */
class OneMikaWordingTest {
    private val inside = listOf("front desk", "frontdesk", "backend", "back end", "background task", "前台", "后台")

    private fun assertNoInsideWords(where: String, text: String) {
        val lower = text.lowercase()
        for (word in inside) assertFalse("$where 里出现了「$word」", word in lower)
    }

    /** Remove the item "Don't mention how to do it internally" (it has to name these words) and check the rest. */
    private fun withoutTheDontSayRule(prompt: String): String {
        val start = prompt.indexOf("- Never mention how it works inside")
        assertTrue("提示词里缺「别提内部怎么做」那一条", start >= 0)
        val end = prompt.indexOf("\n- ", start + 1).takeIf { it > 0 } ?: prompt.length
        return prompt.removeRange(start, end)
    }

    @Test fun replyPromptsSpeakAsOneMika() {
        for (spoken in listOf(false, true)) {
            val prompt = DeskPrompt.user(spoken)
            assertTrue(prompt.startsWith(if (spoken) LlmBrain.SPOKEN_STYLE else "You are Mika"))
            assertNoInsideWords("回话提示词(spoken=$spoken)", withoutTheDontSayRule(prompt))
        }
    }

    @Test fun phonePromptSpeaksAsMika() {
        assertNoInsideWords("电话提示词", DeskPrompt.phone("goal: x", "policy"))
    }

    @Test fun markersAndToolDescriptionsCarryNoInsideWords() {
        assertNoInsideWords("背景标记", LlmBrain.BACKGROUND_PREFIX)
        for (set in DeskToolSet.entries) assertNoInsideWords("工具说明 $set", DeskTools.specs(set).joinToString("\n"))
    }

    @Test fun earlierTurnsShowOnlyMika() {
        val turns = listOf(
            Turn("帮我订明天的日料", "好,我去订。", DeskTurn.STATUS, deskTasks = listOf("c1")),
            Turn("顺便查汇率", "", DeskTurn.STATUS, deskTasks = listOf("c2")),
            Turn("", "日料订好了", DeskTurn.REPORT_STATUS, deskTasks = listOf("c1")),
        )
        val text = (Conversation.context(turns)!!.parts.single() as Part.Text).text
        assertNoInsideWords("之前几轮", text)
    }
}
