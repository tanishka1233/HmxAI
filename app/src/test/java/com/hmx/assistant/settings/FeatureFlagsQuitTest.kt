package com.hmx.assistant.settings

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** "Complete exit" mark: None by default. It will still exist across processes after being written down. It will be sent once when released. */
class FeatureFlagsQuitTest {
    @Test fun quitDefaultsOffAndIsKept() {
        val prefs = FeatureFlagsCapsuleTest.MemoryPrefs()
        assertEquals(false, FeatureFlags(prefs).quitRequested())
        FeatureFlags(prefs).setQuitRequested(true)
        assertEquals(true, FeatureFlags(prefs).quitRequested())
        FeatureFlags(prefs).setQuitRequested(false)
        assertEquals(false, FeatureFlags(prefs).quitRequested())
    }

    @Test fun changesEmitCurrentThenEachChange() = runTest {
        val flags = FeatureFlags(FeatureFlagsCapsuleTest.MemoryPrefs())
        assertEquals(false, flags.quitChanges().first())
        val seen = mutableListOf<Boolean>()
        val job = launch { flags.quitChanges().take(2).toList(seen) }
        runCurrent()
        flags.setQuitRequested(true)
        job.join()
        assertEquals(listOf(false, true), seen)
    }
}
