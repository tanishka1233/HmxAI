package com.hmx.assistant.core.tool

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolResultSchemaTest {
    private fun normalize(content: JsonObject) = ToolResultSchema.normalize("test_tool", content)

    @Test fun aBareFailureGetsAnActionableMessage() {
        val r = normalize(buildJsonObject { put("ok", false) })
        assertFalse(r["ok"]!!.jsonPrimitive.boolean)
        assertTrue(r["message"]!!.jsonPrimitive.content.isNotBlank())
        assertNull(r["error"])
    }

    @Test fun aWellFormedFailureIsLeftExactlyAsItIs() {
        val content = buildJsonObject {
            put("ok", false); put("error", "ref_expired"); put("message", "Re-read the screen.")
            put("recoverable", false); put("cause", "element_lost")
        }
        assertEquals(content, normalize(content))
        assertEquals(listOf("ok", "error", "message", "recoverable", "cause"), normalize(content).keys.toList())
    }

    @Test fun anErrorWithoutAMessageIsNotRewritten() {
        val content = buildJsonObject { put("ok", false); put("error", "device_unavailable") }
        assertEquals(content, normalize(content))
    }

    @Test fun aDeliberateStatusReportIsNotRewritten() {
        val content = buildJsonObject { put("ok", false); put("status", "unavailable") }
        assertEquals(content, normalize(content))
    }

    @Test fun aMissingFlagWithAnErrorIsRepairedToFailure() {
        val r = normalize(buildJsonObject { put("error", "device_unavailable") })
        assertFalse(r["ok"]!!.jsonPrimitive.boolean)
        assertEquals("device_unavailable", r["error"]!!.jsonPrimitive.content)
    }

    @Test fun anEmptyResultIsNotSuccess() {
        val r = normalize(JsonObject(emptyMap()))
        assertFalse(r["ok"]!!.jsonPrimitive.boolean)
        assertTrue(r["message"]!!.jsonPrimitive.content.isNotBlank())
    }

    @Test fun aResultWithDataButNoFlagIsRepairedToSuccess() {
        val r = normalize(buildJsonObject { put("path", "/tmp/a.txt"); put("bytes", 12) })
        assertTrue(r["ok"]!!.jsonPrimitive.boolean)
        assertEquals("/tmp/a.txt", r["path"]!!.jsonPrimitive.content)
    }

    @Test fun aStringFlagIsParsedIntoARealBoolean() {
        val yes = normalize(buildJsonObject { put("ok", "true"); put("currentApp", "Settings") })
        assertTrue(yes["ok"]!!.jsonPrimitive.boolean)
        // Replaced where it was, so the rest of the object keeps its order.
        assertEquals(listOf("ok", "currentApp"), yes.keys.toList())
        val no = normalize(buildJsonObject { put("ok", "false"); put("error", "failed") })
        assertFalse(no["ok"]!!.jsonPrimitive.boolean)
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
