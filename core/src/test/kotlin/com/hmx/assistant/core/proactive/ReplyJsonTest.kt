package com.hmx.assistant.core.proactive

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyJsonTest {
    private fun value(text: String) = (ReplyJson.ending(text) as ReplyJson.Ending.Value).element

    @Test fun normaliseStripsOneFenceAtEachEnd() {
        assertEquals("[1]", ReplyJson.normalise("  ```json\n[1]\n```  "))
        assertEquals("[1]", ReplyJson.normalise("```JSON\n[1]\n```"))
        assertEquals("[1]", ReplyJson.normalise("```\n[1]\n```"))
        // Think of a paragraph first and then give the code block: the beginning is not a mark, only the end is removed
        assertEquals("thinking\n```json\n[1]", ReplyJson.normalise("thinking\n```json\n[1]\n```"))
        // The first line is not a code block mark (with other words included).
        assertEquals("```python\nx", ReplyJson.normalise("```python\nx"))
        assertEquals("{\"a\":1}", ReplyJson.normalise("\n{\"a\":1}\n"))
    }

    @Test fun theValueThatEndsTheReply() {
        assertEquals(Json.parseToJsonElement("""{"items":[]}"""), value("""{"a":1} then {"items":[]}"""))
        assertEquals(Json.parseToJsonElement("""[{"id":"n1"}]"""), value("""Look at [n1] first. [{"id":"n1"}]"""))
        // The outermost one, not the last one inside
        assertEquals(Json.parseToJsonElement("""{"a":{"b":1}}"""), value("""{"a":{"b":1}}"""))
        assertTrue(value("""thinking {about it}... {"items":[{"id":"n1"}]}""") is JsonObject)
        assertTrue(value("""[{"id":"n1"},{"id":"n2"}]""") is JsonArray)
        // Parentheses in strings do not count
        assertEquals(Json.parseToJsonElement("""{"r":"a } b {"}"""), value("""x { y {"r":"a } b {"}"""))
    }

    @Test fun replyNotEndingInJson() {
        assertEquals(ReplyJson.Ending.None, ReplyJson.ending("""{"items":[]} Hope this helps."""))
        assertEquals(ReplyJson.Ending.None, ReplyJson.ending(""))
        assertEquals(ReplyJson.Ending.None, ReplyJson.ending("no json :}"))
        // Standard JSON, not loose: unquoted items are not counted as arrays
        assertEquals(ReplyJson.Ending.None, ReplyJson.ending("These are fine: [n1, n2]"))
    }

    // The retelling notice left an unclosed object, followed by the real answer: Can't spell the same value, I believe it is the real answer
    @Test fun anEchoedOpenObjectCannotSwallowTheAnswer() {
        val raw = """The text says {"items":[{"id":"n1","decision":"surface","reason":"x"}],"x":" and then
            |{"items":[{"id":"n1","decision":"ignore","reason":"promo"}]}""".trimMargin()
        assertEquals(Json.parseToJsonElement("""{"items":[{"id":"n1","decision":"ignore","reason":"promo"}]}"""), value(raw))
    }

    @Test fun tooManyStartsGivesUp() {
        val raw = "{x ".repeat(ReplyJson.MAX_STARTS) + """{"items":[]}"""
        assertEquals(ReplyJson.Ending.GaveUp, ReplyJson.ending(raw))
        val fits = "{x ".repeat(ReplyJson.MAX_STARTS - 1) + """{"items":[]}"""
        assertTrue(ReplyJson.ending(fits) is ReplyJson.Ending.Value)
    }
}
