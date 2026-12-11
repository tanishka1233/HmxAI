package com.hmx.assistant.core.tool

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolResultSchemaTest {
    private fun normalize(content: JsonObject) = ToolResultSchema.normalize("test_tool", content)

    @Test fun aFailureWithoutDetailsGetsAnActionableMessage() {
        val r = normalize(buildJsonObject { put("ok", false) })
        assertFalse(r["ok"]!!.jsonPrimitive.boolean)
        assertEquals(ToolResultSchema.MALFORMED, r["error"]!!.jsonPrimitive.content)
        assertTrue(r["message"]!!.jsonPrimitive.content.isNotBlank())
        assertTrue(r["recoverable"]!!.jsonPrimitive.boolean)
    }

    @Test fun aFailureKeepsItsOwnErrorAndMessage() {
        val r = normalize(buildJsonObject {
            put("ok", false); put("error", "ref_expired"); put("message", "Re-read the screen."); put("recoverable", false)
        })
        assertEquals("ref_expired", r["error"]!!.jsonPrimitive.content)
        assertEquals("Re-read the screen.", r["message"]!!.jsonPrimitive.content)
        assertFalse(r["recoverable"]!!.jsonPrimitive.boolean)
    }

    @Test fun aMissingFlagWithAnErrorIsRepairedToFailure() {
        val r = normalize(buildJsonObject { put("error", "device_unavailable") })
        assertFalse(r["ok"]!!.jsonPrimitive.boolean)
        assertEquals("device_unavailable", r["error"]!!.jsonPrimitive.content)
        assertNotNull(r["message"])
    }

    @Test fun anEmptyResultIsMalformedNotSuccess() {
        val r = normalize(JsonObject(emptyMap()))
        assertFalse(r["ok"]!!.jsonPrimitive.boolean)
        assertEquals(ToolResultSchema.MALFORMED, r["error"]!!.jsonPrimitive.content)
    }

    @Test fun aResultWithDataButNoFlagIsRepairedToSuccess() {
        val r = normalize(buildJsonObject { put("path", "/tmp/a.txt"); put("bytes", 12) })
        assertTrue(r["ok"]!!.jsonPrimitive.boolean)
        assertEquals("/tmp/a.txt", r["path"]!!.jsonPrimitive.content)
    }

    @Test fun aStringFlagIsParsed() {
        assertTrue(normalize(buildJsonObject { put("ok", "true") })["ok"]!!.jsonPrimitive.boolean)
        assertFalse(normalize(buildJsonObject { put("ok", "false"); put("error", "failed") })["ok"]!!.jsonPrimitive.boolean)
    }

    @Test fun successWithAnErrorIsAContradictionAndBecomesFailure() {
        val r = normalize(buildJsonObject { put("ok", true); put("error", "write_failed") })
        assertFalse(r["ok"]!!.jsonPrimitive.boolean)
        assertEquals("write_failed", r["error"]!!.jsonPrimitive.content)
    }

    @Test fun aCleanSuccessIsLeftAlone() {
        val content = buildJsonObject { put("ok", true); put("currentApp", "Settings") }
        assertEquals(content, normalize(content))
    }
}
