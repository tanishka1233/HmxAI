package com.hmx.assistant.core.cap.phone

import com.hmx.assistant.core.assembly.toolDispatcher
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.screen.uistate.ActionResult
import com.hmx.assistant.core.screen.uistate.ScreenPort
import com.hmx.assistant.core.screen.uistate.SkipNode
import com.hmx.assistant.core.screen.uistate.SkipScan
import com.hmx.assistant.core.screen.uistate.SplashMemory
import com.hmx.assistant.core.screen.uistate.VisibleTextLine
import com.hmx.assistant.core.tool.FakeScreen
import com.hmx.assistant.core.tool.execute
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SplashAdTest {
    private val corner = listOf(820, 40, 960, 80)
    private fun node(text: String, b: List<Int> = corner, id: String? = null) = SkipNode(7, text, id, b, 960, 144)
    private class Frame(val scan: SkipScan, val content: Int)
    private fun scan(vararg n: SkipNode, pkg: String? = "com.shop") = SkipScan(pkg, n.toList(), 1080, 2400)
    private fun frame(vararg n: SkipNode, content: Int = 3) = Frame(scan(*n), content)

    @Test fun recognisesCommonSkipLabels() {
        listOf("跳过", "跳过 3", "3s 跳过", "跳过广告 5", "5 | 跳过", "跳过(3)", "Skip", "Skip Ad", "SKIP 5s", "跳過", "关闭广告", "3 关闭")
            .forEach { assertTrue(it, SplashAd.isSkipText(it)) }
        listOf("跳过此步骤并继续阅读文章", "关闭", "立即跳转", "广告", "点击跳转详情页或第三方应用", "跳过片头", "")
            .forEach { assertFalse(it, SplashAd.isSkipText(it)) }
    }

    @Test fun picksSmallSkipButtonOrUnlabelledSkipIdOnTheLaunchedApp() {
        assertEquals("跳过 3", SplashAd.pick(scan(node("点击跳转详情页", listOf(100, 850, 900, 900)), node("跳过 3")), "com.shop")?.text)
        assertEquals("com.shop:id/tt_splash_skip_btn", SplashAd.pick(scan(node("", id = "com.shop:id/tt_splash_skip_btn")), "com.shop")?.id)
        // Do not click on other App windows or large buttons
        assertNull(SplashAd.pick(scan(node("跳过"), pkg = "com.other"), "com.shop"))
        assertNull(SplashAd.pick(scan(node("跳过", listOf(0, 800, 999, 999))), "com.shop"))
    }

    @Test fun ocrFindsSkipDrawnOutsideTheTree() {
        val t = SplashAd.findInText(listOf(VisibleTextLine("Logo", listOf(300, 400, 700, 500)), VisibleTextLine("跳过 4", corner)), 1080, 2400)!!
        assertEquals("ocr", t.how)
        assertEquals(890 * 1079 / 999, t.x)
    }

    /** When the screen opens, logo will appear first, and then the advertisement will appear. After clicking it, you will go to the homepage. When [clickWorks] is false, barrier-free clicks are not recognized and only gesture clicks are allowed. */
    private class Memory : SplashMemory {
        val saved = mutableMapOf<String, List<String>>()
        override fun ids(pkg: String) = saved[pkg].orEmpty()
        override fun remember(pkg: String, id: String) { saved[pkg] = (listOf(id) + ids(pkg)).distinct() }
    }

    private class SplashScreen(private val frames: MutableList<Frame>, private val ocr: List<VisibleTextLine>? = null, private val clickWorks: Boolean = true,
        override val splashMemory: SplashMemory = SplashMemory.None) :
        ScreenPort by FakeScreen() {
        /** Each search round brings the remembered id. */
        val asked = mutableListOf<List<String>>()
        val clicks = mutableListOf<Int>()
        val taps = mutableListOf<String>()
        var done = false
        val home = Frame(SkipScan("com.shop", emptyList(), 1080, 2400), 40)
        private var cur = frames.first()
        override suspend fun openApp(packageName: String, cold: Boolean) = ActionResult.Ok()
        override suspend fun skipScan(thorough: Boolean, ids: List<String>): SkipScan {
            asked += ids
            cur = if (done) home else if (frames.size > 1) frames.removeAt(0) else frames.first()
            return cur.scan
        }
        override suspend fun pageContent(cap: Int) = cur.content
        override suspend fun clickSkip(key: Int): Boolean { clicks += key; if (clickWorks) done = true; return true }
        override suspend fun readVisibleText() = if (done) null else ocr
        override suspend fun tapXY(x: Int, y: Int): ActionResult { taps += "$x $y"; done = true; return ActionResult.Ok() }
        override suspend fun tapSkip(x: Int, y: Int): Boolean { tapXY(x, y); return true }
    }

    private suspend fun launch(s: ScreenPort) = toolDispatcher(s).execute(Part.ToolCall("l", "phone_launch_app", """{"package":"com.shop"}"""))

    @Test fun launchSkipsTheSplashAdWithAnAccessibilityClick() = runTest {
        val s = SplashScreen(mutableListOf(frame(), frame(), frame(node("跳过 5"))))
        assertEquals(1, launch(s).content["splashAdSkipped"]!!.jsonPrimitive.content.toInt())
        assertEquals(listOf(7), s.clicks)
        assertTrue(s.taps.isEmpty())
    }

    @Test fun clickIgnoredFallsBackToAGesture() = runTest {
        val s = SplashScreen(mutableListOf(frame(node("跳过 5"))), clickWorks = false)
        launch(s)
        assertEquals(listOf("960 144"), s.taps)
    }

    @Test fun launchWithoutAdTapsNothing() = runTest {
        val s = SplashScreen(mutableListOf(frame(content = 40)))
        assertNull(launch(s).content["splashAdSkipped"])
        assertTrue(s.clicks.isEmpty() && s.taps.isEmpty())
    }

    @Test fun launchUsesOcrWhenTheTreeIsBlind() = runTest {
        val s = SplashScreen(mutableListOf(frame(content = 1)), ocr = listOf(VisibleTextLine("跳过", corner)))
        assertEquals(1, launch(s).content["splashAdSkipped"]!!.jsonPrimitive.content.toInt())
    }

    @Test fun backgroundWatchTapsAnAdThatShowsUpAfterHandover() = runTest {
        val s = SplashScreen(mutableListOf(frame(content = 40), frame(content = 40), frame(node("3 跳过"), content = 40)))
        val seen = mutableListOf<SplashAd.Target>()
        SplashAdSkipper.watch(this, s, "com.shop") { seen += it }.join()
        assertEquals(listOf(7), s.clicks)
        assertEquals(1, seen.size)
    }

    @Test fun aSkipButtonThatWorkedIsRememberedAndAskedForFirstNextTime() = runTest {
        val memory = Memory()
        val id = "com.shop:id/tt_splash_skip_btn"
        launch(SplashScreen(mutableListOf(frame(), frame(node("", id = id))), splashMemory = memory))
        assertEquals(listOf(id), memory.ids("com.shop"))
        val next = SplashScreen(mutableListOf(frame(node("", id = id))), splashMemory = memory)
        launch(next)
        assertEquals(listOf(id), next.asked.first())
    }

    @Test fun aTapThatLandsInAnotherAppIsNotRemembered() = runTest {
        val memory = Memory()
        val s = SplashScreen(mutableListOf(frame(node("跳过", id = "com.shop:id/ad_banner"))), splashMemory = memory)
        // After clicking, I clicked on something else App (what I clicked on was the advertisement itself)
        launch(object : ScreenPort by s {
            var tapped = false
            override suspend fun clickSkip(key: Int): Boolean { tapped = true; return true }
            override suspend fun skipScan(thorough: Boolean, ids: List<String>) =
                if (tapped) SkipScan("com.landing", emptyList(), 1080, 2400) else s.skipScan(thorough, ids)
        })
        assertTrue(memory.saved.isEmpty())
    }

    @Test fun aUiChangeWakesTheNextLookupEarly() = runTest {
        val changes = kotlinx.coroutines.flow.MutableSharedFlow<Unit>()
        val wake = SplashAdSkipper.Waker(backgroundScope, changes)
        val start = testScheduler.currentTime
        backgroundScope.launch { kotlinx.coroutines.delay(60); changes.emit(Unit) }
        wake.next(1_000)
        // Wake up when the interface changes in 60 milliseconds, not one second (may add a short minimum interval after waking up)
        assertTrue(testScheduler.currentTime - start <= 60 + SplashAdSkipper.MIN_GAP_MS)
        wake.close()
    }
}
