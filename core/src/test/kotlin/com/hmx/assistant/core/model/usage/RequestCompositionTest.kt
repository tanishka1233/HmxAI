package com.hmx.assistant.core.model.usage

import com.hmx.assistant.core.model.ToolSpec
import org.junit.Assert.assertEquals
import org.junit.Test

class RequestCompositionTest {
    private fun profile(vararg names: String) = RequestComposition.estimate(
        "test", 1, 48_000, "fixed prompt", names.map { ToolSpec(it, "description", "{}") }, emptyList(),
    ).profile

    @Test fun classifiesPrivacySafeToolProfiles() {
        assertEquals("chat", profile("chat_send"))
        assertEquals("phone", profile("phone_launch_app", "phone_run"))
        assertEquals("web", profile("web_open", "web_search"))
        assertEquals("all", profile("phone_run", "web_open", "sandbox_exec"))
    }
}
