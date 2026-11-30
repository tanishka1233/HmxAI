package com.hmx.assistant.cap.web

import android.view.WindowManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.WebViewAssetLoader
import com.hmx.assistant.ChineseUi
import com.hmx.assistant.core.cap.web.KeptPageClose
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Real machine test: After the task is completed, leave a page and continue running. A set of web pages that are not attached to the task ([WebStack], built the same as in the task), open the local timing page,
 * Use the web_keep_open to mark it, and then "end the task" ([WebStack.close]): that page will not be closed with the task, but will be handed over to the copy in the process [PageKeeper],
 * The timer and picture frame in the page continue to increase; the unmarked page is closed as usual; the new page is left to replace the old one; and finally it is closed by [PageKeeper].
 * The seconds can be adjusted by `-e keptRunSec N` (default 5).
 */
@RunWith(AndroidJUnit4::class)
class KeptPageDeviceTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    private val instr = InstrumentationRegistry.getInstrumentation()
    private val ctx = instr.targetContext
    private val keeper = WebOwner.of(ctx).pageKeeper
    private val stacks = mutableListOf<WebStack>()
    private val seconds = InstrumentationRegistry.getArguments().getString("keptRunSec")?.toLongOrNull()?.coerceIn(1, 120) ?: 5L

    @Before
    fun setUp() {
        instr.runOnMainSync { keeper.close(KeptPageClose.User) }
    }

    @After
    fun tearDown() {
        instr.runOnMainSync {
            stacks.forEach { runCatching { it.close() } }
            keeper.close(KeptPageClose.User)
        }
    }

    private fun stack(task: String): WebStack {
        val bounds = ctx.getSystemService(WindowManager::class.java).currentWindowMetrics.bounds
        lateinit var s: WebStack
        instr.runOnMainSync {
            val loader = WebViewAssetLoader.Builder().addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(instr.context)).build()
            s = WebStack.create(ctx, task, bounds.width(), bounds.height(), ctx.resources.displayMetrics.densityDpi, listOf(loader))
            s.keepOrigin = { KeptOrigin("conv-$task", "run-$task", "打开计时页,挂着别关") }
        }
        stacks += s
        return s
    }

    private fun open(s: WebStack) = runBlocking { s.screen.navigate(TICKER, newTab = false) }.also { assertTrue("ticker loaded", it.loaded) }

    /** The count (timer, frame) of the page at this moment. */
    private fun counts(tab: WebTab): Pair<Long, Long> {
        val latch = CountDownLatch(1)
        var raw = ""
        instr.runOnMainSync { tab.view.evaluateJavascript("window.ticks + ',' + window.frames") { raw = it; latch.countDown() } }
        assertTrue("page answered", latch.await(5, TimeUnit.SECONDS))
        val (a, b) = raw.trim('"').split(',')
        return a.toLong() to b.toLong()
    }

    /** The task ends (same as TaskRun ending on the main thread). */
    private fun endTask(s: WebStack) {
        instr.runOnMainSync { s.close() }
        stacks -= s
    }

    @Test
    fun keptPageKeepsRunningAfterTheTaskEnds() {
        val s = stack("keep-1")
        open(s)
        val tab = s.pool.current("keep-1")!!
        val r = runBlocking { s.screen.keepOpen(true, "测试:接着运行") }!!
        assertTrue(r.keep)
        assertEquals("appassets.androidplatform.net", r.host)
        assertNull("nothing kept before", r.replaces)
        endTask(s)

        // The task pool is closed, but this page is not closed: PageKeeper was handed in, and it is still hanging on its display.
        assertFalse("kept tab not destroyed at task end", tab.destroyed)
        assertTrue(tab === keeper.keptTab())
        val page = keeper.page.value!!
        assertEquals("conv-keep-1", page.conversationId)
        assertEquals("run-keep-1", page.runId)
        assertEquals("appassets.androidplatform.net" to null, keeper.recordFor("run-keep-1"))
        assertNotNull("still on its display", tab.view.parent)

        // The page keeps running: the timer and picture frames are all increasing.
        val before = counts(tab)
        Thread.sleep(seconds * 1_000)
        val after = counts(tab)
        assertTrue("timer advanced ${before.first} -> ${after.first}", after.first - before.first >= seconds * 5)
        assertTrue("frames advanced ${before.second} -> ${after.second}", after.second > before.second)
        // Picture-in-picture pictures from the same source are also available
        assertNotNull("live frame", runBlocking { keeper.frames().let { f -> kotlinx.coroutines.withTimeoutOrNull(5_000) { f.first { it != null } } } })

        // Closed by PageKeeper: the tag is destroyed, note the reason
        instr.runOnMainSync { assertTrue(keeper.close(KeptPageClose.User)) }
        assertTrue(tab.destroyed)
        assertNull(keeper.page.value)
        assertEquals("appassets.androidplatform.net" to "user", keeper.recordFor("run-keep-1"))
    }

    @Test
    fun unmarkedPagesCloseWithTheTask() {
        val s = stack("plain")
        open(s)
        val tab = s.pool.current("plain")!!
        endTask(s)
        assertTrue(tab.destroyed)
        assertNull(keeper.page.value)
    }

    @Test
    fun takenBackMarkClosesWithTheTask() {
        val s = stack("back")
        open(s)
        val tab = s.pool.current("back")!!
        runBlocking { s.screen.keepOpen(true, "x") }
        assertFalse(runBlocking { s.screen.keepOpen(false, "不用了") }!!.keep)
        endTask(s)
        assertTrue(tab.destroyed)
        assertNull(keeper.page.value)
    }

    @Test
    fun keepingAnotherPageClosesTheOldOne() {
        val a = stack("first")
        open(a)
        val first = a.pool.current("first")!!
        runBlocking { a.screen.keepOpen(true, "x") }
        endTask(a)
        val b = stack("second")
        open(b)
        // Already reserved a page: if it is stated clearly in the results, it will be deleted
        assertEquals("appassets.androidplatform.net", runBlocking { b.screen.keepOpen(true, "y") }!!.replaces)
        endTask(b)
        assertTrue("old kept page closed", first.destroyed)
        assertEquals("conv-second", keeper.page.value?.conversationId)
        assertEquals("appassets.androidplatform.net" to "replaced", keeper.recordFor("run-first"))
    }

    private companion object {
        const val TICKER = "https://appassets.androidplatform.net/assets/web-fixtures/ticker.html"
    }
}
