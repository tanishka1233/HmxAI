package com.hmx.assistant.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hands-free "Hey MAX" is off until the user turns it on: a microphone service must never start
 * because of an update, a reinstall or a restored backup.
 */
class FeatureFlagsWakeTest {
    @Test fun defaultsOffAndPersistsChanges() {
        val prefs = FeatureFlagsCapsuleTest.MemoryPrefs()
        val flags = FeatureFlags(prefs)
        assertFalse(flags.handsFreeWake())
        // A fresh instance reads the same stored value: the switch survives a process restart.
        assertFalse(FeatureFlags(prefs).handsFreeWake())
        flags.setHandsFreeWake(true)
        assertTrue(FeatureFlags(prefs).handsFreeWake())
        flags.setHandsFreeWake(false)
        assertFalse(FeatureFlags(prefs).handsFreeWake())
    }
}
