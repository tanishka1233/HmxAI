package com.hmx.assistant.core.trigger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConditionOutcomeTest {
    @Test fun parsesCheckedResultAndRejectsUnclearReply() {
        assertEquals(ConditionOutcome.Checked(true, "找到新消息"),
            ConditionOutcome.parse("""{"met":true,"evidence":"找到新消息"}"""))
        assertEquals(ConditionOutcome.Checked(false, null),
            ConditionOutcome.parse("```json\n{\"met\":false}\n```"))
        assertTrue(ConditionOutcome.parse("暂时没有") is ConditionOutcome.Error)
        assertTrue(ConditionOutcome.parse("""{"met":"false"}""") is ConditionOutcome.Error)
    }

    @Test fun readsObservedValueForNextComparison() {
        assertEquals(ConditionOutcome.Checked(false, "航班页最低价", "最低 ¥620"),
            ConditionOutcome.parse("""{"met":false,"value":"  最低 ¥620 ","evidence":"航班页最低价"}"""))
        assertEquals("620", (ConditionOutcome.parse("""{"met":true,"value":620}""") as ConditionOutcome.Checked).value)
        assertEquals(null, (ConditionOutcome.parse("""{"met":true,"value":null}""") as ConditionOutcome.Checked).value)
        assertEquals(null, (ConditionOutcome.parse("""{"met":true,"value":"  "}""") as ConditionOutcome.Checked).value)
        val long = ConditionOutcome.parse("""{"met":true,"value":"${"价".repeat(200)}"}""") as ConditionOutcome.Checked
        assertEquals(ConditionOutcome.VALUE_MAX, long.value!!.length)
    }

    // When evidence is JSON null, it is treated as not, not a string "null"
    @Test fun nullEvidenceIsAbsent() {
        assertEquals(ConditionOutcome.Checked(true, null), ConditionOutcome.parse("""{"met":true,"evidence":null}"""))
    }

    // Observed values enter the planning page and prompts for next time: line wrap, tabulate into a space, remove format characters such as direction control
    @Test fun observedValueIsFlattenedAndStripped() {
        assertEquals("最低 ¥620 (含税)", (ConditionOutcome.parse("{\"met\":true,\"value\":\"最低\\n¥620\\t(含税)\"}") as ConditionOutcome.Checked).value)
        assertEquals("620", (ConditionOutcome.parse("{\"met\":true,\"value\":\"\\u202E620\\u200B\"}") as ConditionOutcome.Checked).value)
        assertEquals("最低 ¥620 含税", (ConditionOutcome.parse("{\"met\":true,\"value\":\"最低\\u3000¥620\\u2028含税\\u00A0\"}") as ConditionOutcome.Checked).value)
        assertEquals(null, (ConditionOutcome.parse("""{"met":true,"value":{"a":1}}""") as ConditionOutcome.Checked).value)
        assertEquals(null, (ConditionOutcome.parse("""{"met":true,"value":[1]}""") as ConditionOutcome.Checked).value)
    }

    // Truncate by character: emoji will not be cut in half
    @Test fun observedValueIsCutByCharactersNotCodeUnits() {
        val v = (ConditionOutcome.parse("{\"met\":true,\"value\":\"${"😀".repeat(100)}\"}") as ConditionOutcome.Checked).value!!
        assertEquals(ConditionOutcome.VALUE_MAX, v.codePointCount(0, v.length))
        assertFalse(Character.isHighSurrogate(v.last()))
    }
}
