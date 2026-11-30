package com.hmx.assistant.core.cap.phone

import com.hmx.assistant.core.screen.uistate.PlacePace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * The rhythm in App: short pause on the same screen, long pause on a new screen, limiting the browsing speed App, increasing the reading time according to the number of words, and pausing longer, there are upper limits;
 * The time spent on the model is included; the upper limit of the number of screens is only limited to App that limits the browsing speed. The user starts over after answering, and it is no longer set after making an external action; "fast" never varies.
 */
class AppPacingTest {
    private val std = AppPacing.Limits()
    private val careful = AppPacing.Limits.CAREFUL

    @Test fun firstActionDoesNotWait() {
        assertEquals(0, AppPacing.human(Random(1)).waitBefore(0, 500))
    }

    @Test fun sameScreenAndNewScreenUseTheirRanges() {
        repeat(100) { seed ->
            val p = AppPacing.human(Random(seed))
            p.noteAction("com.a", 1_000, newScreen = false)
            val same = p.waitBefore(1_000)
            assertTrue("$same", same in std.sameScreenMs.first..std.maxDwellMs)
            if (same > std.sameScreenMs.last) assertTrue(same <= std.sameScreenMs.last + std.pauseMs.last)
            p.noteAction("com.a", 2_000, newScreen = true)
            val fresh = p.waitBefore(2_000, textChars = 5_000)
            // The standard range does not add reading time based on the number of words.
            assertTrue("$fresh", fresh in std.newScreenMs.first..std.maxDwellMs)
        }
        // On average, the new screen stays longer than the same screen.
        fun mean(newScreen: Boolean) = (0 until 200).map { s ->
            AppPacing.human(Random(s)).apply { noteAction("com.a", 0, newScreen) }.waitBefore(0)
        }.average()
        assertTrue(mean(false) < mean(true))
    }

    @Test fun standardDwellIsModest() {
        repeat(200) { seed ->
            val p = AppPacing.human(Random(seed))
            p.noteAction("com.a", 0, newScreen = seed % 2 == 0)
            assertTrue(p.waitBefore(0) in 500L..3_500L)
        }
    }

    @Test fun carefulAppsReadInProportionToTheContentWithBounds() {
        val p = AppPacing.human(Random(4))
        p.noteAction("com.slow", 0, newScreen = true, tempo = AppTempo.CAREFUL)
        val empty = p.waitBefore(0, textChars = 0)
        assertTrue("$empty", empty in careful.newScreenMs.first..careful.newScreenMs.last + careful.pauseMs.last)
        // Add readMsPerChar to each word, the reading time is at most maxReadMs, and the entire stay is at most maxDwellMs
        assertEquals(empty + 100 * careful.readMsPerChar, p.waitBefore(0, textChars = 100))
        assertEquals((empty + careful.maxReadMs).coerceAtMost(careful.maxDwellMs), p.waitBefore(0, textChars = 1_000_000))
        // Continue on the same screen without reading time
        p.noteAction("com.slow", 0, newScreen = false, tempo = AppTempo.CAREFUL)
        val same = p.waitBefore(0, textChars = 1_000)
        assertTrue("$same", same in careful.sameScreenMs.first..careful.sameScreenMs.last + careful.pauseMs.last)
    }

    @Test fun fastTempoRecordsNoDwell() {
        val p = AppPacing.human(Random(4))
        p.noteAction("com.a", 0, newScreen = true, tempo = AppTempo.NORMAL)
        assertTrue(p.waitBefore(0) > 0)
        // The actions completed in the quick App do not remember to stay: wait 0
        p.noteAction("com.quick", 0, newScreen = true, tempo = AppTempo.FAST)
        assertEquals(0, p.waitBefore(0, textChars = 1_000))
    }

    @Test fun timeAlreadySpentCounts() {
        val p = AppPacing.human(Random(2))
        p.noteAction("com.a", 10_000, newScreen = true)
        val full = p.waitBefore(10_000)
        assertEquals(full - 400, p.waitBefore(10_400))
        assertEquals(0, p.waitBefore(10_000 + full))
        assertEquals(0, p.waitBefore(60_000))
    }

    @Test fun idleScrollOnlyOnNewCarefulScreens() {
        val p = AppPacing.human(Random(2))
        p.noteAction("com.a", 0, newScreen = true)
        assertFalse(p.idleAllowed())
        p.noteAction("com.slow", 0, newScreen = true, tempo = AppTempo.CAREFUL)
        assertTrue(p.idleAllowed())
        p.noteAction("com.slow", 0, newScreen = false, tempo = AppTempo.CAREFUL)
        assertFalse(p.idleAllowed())
    }

    @Test fun carefulAppsHaveAScreenBudgetThatResetsWhenTheUserAnswers() {
        val p = AppPacing(Random(1), screenCap = 3)
        repeat(3) { p.noteAction("com.slow", 0, newScreen = true, tempo = AppTempo.CAREFUL, capped = true) }
        // Actions on the same screen, scrolling down to read the rest of the content are not counted; slow-paced (careful) but not limited to the screen App are not counted either
        p.noteAction("com.slow", 0, newScreen = false, tempo = AppTempo.CAREFUL, capped = true)
        p.noteAction("com.slow", 0, newScreen = true, tempo = AppTempo.CAREFUL, capped = true, counts = false)
        p.noteAction("com.calm", 0, newScreen = true, tempo = AppTempo.CAREFUL, capped = false)
        assertEquals(3, p.screensIn("com.slow"))
        assertEquals(0, p.screensIn("com.calm"))
        assertTrue(p.capReached("com.slow", capped = true))
        // Normal App No upper limit
        repeat(10) { p.noteAction("com.a", 0, newScreen = true) }
        assertFalse(p.capReached("com.a", capped = true))
        p.userAnswered()
        assertEquals(0, p.screensIn("com.slow"))
        assertFalse(p.capReached("com.slow", capped = true))
    }

    @Test fun anOutwardActionLiftsTheBudgetForThatApp() {
        val p = AppPacing(Random(1), screenCap = 1)
        p.noteAction("com.slow", 0, newScreen = true, tempo = AppTempo.CAREFUL, capped = true)
        p.noteAction("com.other", 0, newScreen = true, tempo = AppTempo.CAREFUL, capped = true)
        p.outwardDone("com.slow")
        assertFalse(p.capReached("com.slow", capped = true))
        assertTrue(p.capReached("com.other", capped = true))
        // The user does not recover even after answering.
        p.userAnswered()
        repeat(3) { p.noteAction("com.slow", 0, newScreen = true, tempo = AppTempo.CAREFUL, capped = true) }
        assertFalse(p.capReached("com.slow", capped = true))
    }

    /** By default, there is no screen limit: tasks such as reading and summarizing, and tasks that no one is around can be completed in App which limits the browsing speed, but it will just take longer. */
    @Test fun carefulAppsHaveNoScreenBudgetByDefault() {
        val p = AppPacing.human(Random(1))
        assertEquals(null, p.screenCap)
        repeat(200) { p.noteAction("com.slow", 0, newScreen = true, tempo = AppTempo.CAREFUL, capped = true) }
        assertEquals(200, p.screensIn("com.slow"))
        assertFalse(p.capReached("com.slow", capped = true))
        assertTrue(p.waitBefore(0, 500) > 0)
    }

    @Test fun offNeverWaitsNorCaps() {
        val p = AppPacing.Off
        repeat(50) { p.noteAction("com.slow", 0, newScreen = true, tempo = AppTempo.CAREFUL, capped = true) }
        assertEquals(0, p.waitBefore(0, 10_000))
        assertFalse(p.capReached("com.slow", capped = true))
        assertFalse(p.idleAllowed())
    }

    @Test fun settingMapsToPacing() {
        assertSame(AppPacing.Off, OperatingPace.FAST.appPacing())
        assertEquals(AppPacing.Limits(), OperatingPace.STANDARD.appPacing().limits)
        assertEquals(AppPacing.Limits.CAREFUL, OperatingPace.STANDARD.appPacing().careful)
        assertEquals(AppPacing.Limits.CAREFUL, OperatingPace.HUMAN.appPacing().limits)
        assertTrue(OperatingPace.HUMAN.appPacing().paced)

        assertSame(TypingPacing.Instant, OperatingPace.FAST.typing(PlacePace.CAREFUL))
        assertEquals(TypingPacing.Limits(), OperatingPace.STANDARD.typing(PlacePace.NORMAL).limits)
        assertEquals(TypingPacing.Limits.CAREFUL, OperatingPace.STANDARD.typing(PlacePace.CAREFUL).limits)
        assertEquals(TypingPacing.Limits.CAREFUL, OperatingPace.HUMAN.typing(PlacePace.NORMAL).limits)

        assertEquals(AppTempo.FAST, OperatingPace.FAST.tempo)
        assertEquals(AppTempo.NORMAL, OperatingPace.STANDARD.tempo)
        assertEquals(AppTempo.CAREFUL, OperatingPace.HUMAN.tempo)
        assertSame(TypingPacing.Instant, OperatingPace.STANDARD.typing(AppTempo.FAST))
        assertEquals(TypingPacing.Limits(), OperatingPace.HUMAN.typing(AppTempo.NORMAL).limits)
        assertEquals(TypingPacing.Limits.CAREFUL, OperatingPace.FAST.typing(AppTempo.CAREFUL).limits)

        assertEquals(OperatingPace.HUMAN, OperatingPace.parse("human"))
        assertEquals(OperatingPace.FAST, OperatingPace.parse(" FAST "))
        assertEquals(null, OperatingPace.parse("quick"))
        assertEquals(null, OperatingPace.parse(null))
        assertEquals(AppTempo.CAREFUL, AppTempo.of("careful"))
        assertEquals(AppTempo.NORMAL, AppTempo.of(null))
        assertEquals(AppTempo.NORMAL, AppTempo.of("brisk"))
    }

    @Test fun planResolvesPerApp() {
        val plan = AppPacePlan(OperatingPace.STANDARD, mapOf("com.xhs" to OperatingPace.HUMAN, "com.bank" to OperatingPace.FAST))
        assertEquals(OperatingPace.HUMAN, plan.of("com.xhs"))
        assertEquals(OperatingPace.FAST, plan.of("com.bank"))
        // Uncovered ones follow the global; if you don’t know that the package name is also global
        assertEquals(OperatingPace.STANDARD, plan.of("com.other"))
        assertEquals(OperatingPace.STANDARD, plan.of(null))
        // The upper limit is only limited to App with coverage of "like a person"
        assertTrue(plan.capped("com.xhs"))
        assertFalse(plan.capped("com.bank"))
        assertFalse(plan.capped("com.other"))
        assertFalse(plan.capped(null))
        // Cannot turn off the stay entirely when there is slower coverage
        assertFalse(plan.allFast)
        assertTrue(AppPacePlan(OperatingPace.FAST).allFast)
        assertTrue(AppPacePlan(OperatingPace.FAST, mapOf("com.a" to OperatingPace.FAST)).allFast)
        assertFalse(AppPacePlan(OperatingPace.FAST, mapOf("com.a" to OperatingPace.HUMAN)).allFast)
        // Global fast + single image person: the engine still needs to be turned on, and the rest App will be skipped by tempo=FAST
        val pacing = AppPacePlan(OperatingPace.FAST, mapOf("com.xhs" to OperatingPace.HUMAN)).appPacing()
        assertTrue(pacing.paced)
        assertSame(AppPacing.Off, AppPacePlan(OperatingPace.FAST).appPacing())
    }
}
