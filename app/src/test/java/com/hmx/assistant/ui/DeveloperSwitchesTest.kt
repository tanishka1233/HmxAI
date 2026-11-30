package com.hmx.assistant.ui

import org.junit.Rule
import com.hmx.assistant.i18n.ChineseTexts
import com.hmx.assistant.core.agent.SpeedFlags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.hmx.assistant.settings.ui.DeveloperSwitches

class DeveloperSwitchesTest {
    @get:Rule val texts = ChineseTexts()

    private val speed by lazy { DeveloperSwitches.speed(SpeedFlags.OFF) }
    private val experimental by lazy { DeveloperSwitches.experimental(SpeedFlags.OFF) }

    /** The switches under the original "Speed" only appear once in a group, id are not repeated. */
    @Test
    fun switchesInTwoGroups() {
        assertEquals(
            listOf("adaptive-vision", "inline-screen", "batch-steps", "deep-links", "light-steps"),
            speed.map { it.id },
        )
        assertEquals(listOf("replay", "structured-compaction", "tables-at-birth"), experimental.map { it.id })
        assertEquals(8, (speed + experimental).map { it.id }.toSet().size)
    }

    /** Turning a switch only changes its own item, and the others remain at their original values. */
    @Test
    fun toggleChangesOnlyItsOwnFlag() {
        val base = SpeedFlags(replay = true, deepLinks = true)
        (DeveloperSwitches.speed(base) + DeveloperSwitches.experimental(base)).forEach { sw ->
            val after = sw.change(!sw.checked)
            val changed = listOf(
                base.adaptiveVision != after.adaptiveVision, base.inlineScreen != after.inlineScreen,
                base.batchSteps != after.batchSteps, base.deepLinks != after.deepLinks, base.lightSteps != after.lightSteps,
                base.replay != after.replay,
                base.structuredCompaction != after.structuredCompaction, base.tablesAtBirth != after.tablesAtBirth,
            )
            assertEquals("${sw.id} should change exactly one flag", 1, changed.count { it })
        }
    }

    @Test
    fun checkedFollowsFlags() {
        assertTrue(DeveloperSwitches.experimental(SpeedFlags(replay = true)).first { it.id == "replay" }.checked)
        assertFalse(DeveloperSwitches.experimental(SpeedFlags.OFF).any { it.checked })
        assertFalse(DeveloperSwitches.speed(SpeedFlags.OFF).any { it.checked })
    }
}
