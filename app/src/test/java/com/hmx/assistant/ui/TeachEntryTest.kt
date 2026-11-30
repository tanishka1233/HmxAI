package com.hmx.assistant.ui

import com.hmx.assistant.core.learn.teach.TeachPhase
import com.hmx.assistant.core.learn.teach.TeachSession
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.hmx.assistant.teach.ui.showDone

class TeachEntryTest {
    private fun saved(goal: String) = TeachSession(id = "s1", goal = goal, phase = TeachPhase.Saved)

    /** After accepting it, another goal comes in: Ask about the new goal first, and don’t stop at the “Learned” page of the previous one. */
    @Test fun aNewGoalBringsBackTheIntroInsteadOfTheOldDonePage() {
        assertFalse(showDone(saved("在小红书搜装修"), "在地图里找充电桩"))
    }

    @Test fun enteringWithoutANewGoalStaysOnTheDonePage() {
        assertTrue(showDone(saved("在小红书搜装修"), null))
        assertTrue(showDone(saved("在小红书搜装修"), ""))
        assertTrue(showDone(saved("在小红书搜装修"), "在小红书搜装修"))
    }

    @Test fun onlyTheSavedPageIsDone() {
        assertFalse(showDone(saved("目标").copy(phase = TeachPhase.Recording), "别的目标"))
        assertFalse(showDone(null, "别的目标"))
    }
}
