package com.hmx.assistant.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Allow MAX to operate own interface" is off by default and can only be changed by the user; it is not in the whitelist of settings that can be changed by the model. */
class FeatureFlagsSelfOperateTest {
    @Test fun defaultsOffAndToggles() {
        val flags = FeatureFlags(FeatureFlagsCapsuleTest.MemoryPrefs())
        assertFalse(flags.selfOperate())
        flags.setSelfOperate(true)
        assertTrue(flags.selfOperate())
    }

    @Test fun theModelCannotTurnItOnThroughSettings() {
        val flags = FeatureFlags(FeatureFlagsCapsuleTest.MemoryPrefs())
        val keys = SelfConfigImpl(flags).options().map { it.key }
        assertFalse("self_operate" in keys || "self_config" in keys)
    }
}
