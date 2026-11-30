package com.hmx.assistant.ui.components

import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class PageScrollsTest {
    private enum class Page { Home, Advanced, Sandbox }

    // The home page left the group and went to the sub-page (the status of the sub-page was taken during the process). When I came back, I got the same copy, and the position remained unchanged.
    @Test fun aPageKeepsItsScrollPositionWhileAnotherPageIsShown() {
        val scrolls = PageScrolls()
        val home = scrolls.of(Page.Home)
        home.dispatchRawDelta(600f)
        val sandbox = scrolls.of(Page.Sandbox)
        sandbox.dispatchRawDelta(150f)

        assertSame(home, scrolls.of(Page.Home))
        assertEquals(600, scrolls.of(Page.Home).value)
        assertEquals(150, sandbox.value)
    }

    // Page reconstruction: What is saved is the position of each page that has been retrieved, and is retrieved and connected; pages that have not been saved start from 0
    @Test fun savedPositionsComeBackAfterRecreation() {
        val scrolls = PageScrolls()
        scrolls.of(Page.Home).dispatchRawDelta(600f)
        scrolls.of(Page.Advanced).dispatchRawDelta(120f)

        val saved = with(PageScrolls.Saver) { with(AnyValue) { save(scrolls) } }
        val restored = PageScrolls.Saver.restore(saved!!)!!

        assertEquals(600, restored.of(Page.Home).value)
        assertEquals(120, restored.of(Page.Advanced).value)
        assertEquals(0, restored.of(Page.Sandbox).value)
    }

    private object AnyValue : SaverScope {
        override fun canBeSaved(value: Any) = true
    }
}
