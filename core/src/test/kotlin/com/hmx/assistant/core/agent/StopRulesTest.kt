package com.hmx.assistant.core.agent

import com.hmx.assistant.core.safety.guard.GuardVerdict
import com.hmx.assistant.core.safety.guard.Severity
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The ending copy when the injection into the self-drawing/anti-automation interface (WeChat, GitHub client, etc.) is invalid: tell the user "This application does not respond to automation",
 * Instead of just saying "cannot read control" this symptom.
 */
class StopRulesTest {
    @Test fun treeBlindNoProgressSaysAppUnresponsive() {
        val v = GuardVerdict("no_progress", Severity.Stop, buildJsonObject { put("treeBlind", true) })
        assertTrue(StopRules.guard(v).reason.contains("not respond"))
    }

    @Test fun plainNoProgressKeepsGenericMessage() {
        val v = GuardVerdict("no_progress", Severity.Stop, buildJsonObject { put("unchanged", 3) })
        assertTrue(StopRules.guard(v).reason.contains("did not change after several actions"))
    }
}
