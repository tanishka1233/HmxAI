package com.hmx.assistant.settings

import com.hmx.assistant.core.cap.phone.OperatingPace
import com.hmx.assistant.core.learn.knowledge.GuideCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** According to the application operation rhythm: the first time the built-in careful App is read, the built-in careful App is preset to "like a person", and then only the saved list is viewed; deleting it will not reset it again. */
class FeatureFlagsAppPaceTest {
    private fun flags() = FeatureFlags(FeatureFlagsCapsuleTest.MemoryPrefs())

    @Test fun seedsBuiltInCarefulAppsOnFirstRead() {
        val f = flags()
        val overrides = f.appPaceOverrides()
        // All package names of the built-in App knowledge mark careful are preset to "like people"
        val careful = GuideCatalog.loadBundled().carefulApps()
        assertTrue(careful.isNotEmpty())
        assertEquals(careful.associateWith { OperatingPace.HUMAN }, overrides)
        // Placed: read the same copy for the second time and will not reset it again.
        assertEquals(overrides, f.appPaceOverrides())
    }

    @Test fun keepsEditsAndEmptyMeansEmpty() {
        val f = flags()
        f.appPaceOverrides()
        f.setAppPaceOverrides(mapOf("com.xing" to OperatingPace.FAST))
        assertEquals(mapOf("com.xing" to OperatingPace.FAST), f.appPaceOverrides())
        // Delete = clearly no longer distinguish by application, no re-preset
        f.setAppPaceOverrides(emptyMap())
        assertEquals(emptyMap<String, OperatingPace>(), f.appPaceOverrides())
    }

    @Test fun survivesOddPackageNamesAndUnknownPaces() {
        val f = flags()
        f.setAppPaceOverrides(mapOf("com.\"we\\ird\"" to OperatingPace.HUMAN))
        assertEquals(mapOf("com.\"we\\ird\"" to OperatingPace.HUMAN), f.appPaceOverrides())
        // Bad values written in by hand: Unrecognizable file names are skipped (forward compatibility, if the files saved in the old version are renamed in the new version, the entire table will not be invalidated)
        val prefs = FeatureFlagsCapsuleTest.MemoryPrefs()
        prefs.edit().putString("app_pace_overrides", """{"com.a":"FAST","com.b":"quick"}""").commit()
        assertEquals(mapOf("com.a" to OperatingPace.FAST), FeatureFlags(prefs).appPaceOverrides())
    }

    @Test fun corruptStoredJsonFallsBackToSeeding() {
        val prefs = FeatureFlagsCapsuleTest.MemoryPrefs()
        prefs.edit().putString("app_pace_overrides", "{oops").commit()
        val overrides = FeatureFlags(prefs).appPaceOverrides()
        assertEquals(GuideCatalog.loadBundled().carefulApps().associateWith { OperatingPace.HUMAN }, overrides)
    }
}
