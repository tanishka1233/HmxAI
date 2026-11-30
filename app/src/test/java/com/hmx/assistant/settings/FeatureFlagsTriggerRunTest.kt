package com.hmx.assistant.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Maximum running time of scheduled tasks: no limit by default, only those files are recognized, and other values ​​are calculated as unlimited. */
class FeatureFlagsTriggerRunTest {
    @Test fun defaultsToNoLimitAndKeepsOnlyKnownChoices() {
        val prefs = FeatureFlagsCapsuleTest.MemoryPrefs()
        val flags = FeatureFlags(prefs)
        assertNull(flags.triggerRunMinutes())
        flags.setTriggerRunMinutes(30)
        assertEquals(30, flags.triggerRunMinutes())
        flags.setTriggerRunMinutes(null)
        assertNull(flags.triggerRunMinutes())
        // Those that are not in several grades (manual modification, or a grade that will be removed later) will be counted as unrestricted.
        flags.setTriggerRunMinutes(45)
        assertNull(flags.triggerRunMinutes())
        prefs.edit().putInt("trigger_run_limit_minutes", 7).commit()
        assertNull(flags.triggerRunMinutes())
    }
}
