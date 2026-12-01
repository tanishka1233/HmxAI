package com.hmx.assistant.acceptance

import android.app.UiAutomation
import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hmx.assistant.DeviceTaskState
import com.hmx.assistant.MaxApp
import com.hmx.assistant.R
import com.hmx.assistant.browser.PageAskModel
import com.hmx.assistant.browser.PageConversations
import com.hmx.assistant.browser.UserBrowser
import com.hmx.assistant.cap.phone.a11y.DeviceSupport
import com.hmx.assistant.cap.phone.a11y.DeviceSupport.sh
import com.hmx.assistant.core.agent.AttachedPage
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.core.cap.phone.OperatingPace
import com.hmx.assistant.core.frontdesk.DeskTaskPhase
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.ModelReply
import com.hmx.assistant.core.model.ModelRole
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.ToolSpec
import com.hmx.assistant.memory.MemoryRuntime
import com.hmx.assistant.settings.FeatureFlags
import com.hmx.assistant.settings.ProviderConfig
import com.hmx.assistant.settings.ProviderPresets
import com.hmx.assistant.settings.ProviderStore
import com.hmx.assistant.settings.RoleChoice
import com.hmx.assistant.settings.apiKey
import com.hmx.assistant.settings.choose
import com.hmx.assistant.settings.configFor
import com.hmx.assistant.settings.save
import com.hmx.assistant.task.TaskEnvironment
import com.hmx.assistant.task.TaskRun
import com.hmx.assistant.task.TaskService
import com.hmx.assistant.task.testTasks
import com.hmx.assistant.ui.MainActivity
import com.hmx.assistant.ui.appString
import com.hmx.assistant.ui.awaitOne
import com.hmx.assistant.ui.typeAndSend
import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real machine acceptance: Use the real model configured in the settings to run a task. It will only be run when parameters are explicitly passed. Normally, it will be skipped in the entire set of tests.
 *
 * - Configure the model (Key only passes in parameters and writes it into App's own encrypted storage and does not go anywhere else):
 * `-e liveKey <key> -e liveBaseUrl <url> -e liveModel <model> [-e liveId <id>]`, run [configureProvider].
 * - Cut the main model: `-e liveMain <id>`, and run [configureProvider] in the same way.
 * - Run task:`-e liveGoal <target> -e liveRun <record directory name> [-e liveTimeoutSec 600] [-e liveOnTakeover cancel|handback]
 * [-e livePace fast|standard|human] [-e [liveMoveAwayAtStep N] [-e liveCancelAtStep N]`, run [runGoal]. Via the real interface: write the target in the input box and click Send.
 * When liveCancelAtStep: reaches step N, stop the task like clicking the stop button, and then wait for the explanation after the stop to be recorded in the dialogue (written into result.txt's summary).
 * `-e liveKeepCheckSec N`: After the task is completed, check whether there is a page left running in the background (web_keep_open). If so, read the media playback progress in the page twice every N seconds.
 * (video/audio's currentTime, only those with the same origin can be read) and a count-only timer, written into result.txt's kept*(keptPage, keptMediaAdvanced,
 * keptTimerAdvanced, keptNotification), save another picture of it kept-frame.png; don’t close that page, keep it for others to see.
 * livePace:The rhythm of operation in App is fast / standard / human (default fast, runs fast; do not change the setting), when it is faster or slower, it will be standard.
 * liveMoveAwayAtStep: When reaching step N, move App on the virtual screen to the home screen (simulating the user opening the same App on the home screen),
 * Make a note of the paused status and notification, and resume after a few seconds just like clicking "Continue" on the notification.
 *
 * - Ask on the browser page:`-e liveUrl <URL> -e liveGoal <Question> -e liveRun <Record directory name> [-e liveTimeoutSec 600] [-e liveDesktop true]
 * [-e liveNew true] [-e liveTouchAtStep N -e liveResumeAfterSec S] [-e liveOnTakeover cancel|handback]`, run [runPageAsk].
 * Via the real interface: Enter the browser in the sidebar, open the URL (change to the computer version when liveDesktop), wait until the page is loaded, write a question in the "Ask MAX" at the bottom of the page, and click Send
 * (liveNew Click "New Conversation" first), this page is for that task. liveTouchAtStep: When you reach step N, swipe up on the webpage through the window.
 * (Go through PageFrame like a real person, without clicking on the link), note whether there is a pause, banner and small card appear, wait S seconds (default 5), click "Continue" on the banner, and note the recovery.
 * If liveTouchAtStep is not given, if the task is paused due to "you are operating", it will be considered a failure (MAX's own clicking and scrolling should not cause the task to be paused), and the record will be as written.
 * result.txt In addition to runGoal there are: borrowed (page lent to the task), firstToolCalls, urlsOpened (web_navigate opened URL),
 * reopenedSameUrl(This page was opened again, it shouldn’t be there), userTabUrlAtEnd, pausedByTouch, resumed, pauses (various number of pauses), userPauses,
 * conversationId, pageOrigin, listedAsWeb (this conversation in the sidebar is labeled "Web Page"). Take a screenshot of the home screen for each step, pause, resume, end, and sidebar (step-NN.png, etc.).
 *
 * - Chat at the front desk for multiple rounds: `-e deskScript "<step>||<step>…" -e deskRun <record dir name> [-e deskWaitSec 300] [-e deskParallelMax N] [-e deskNew false]`,
 * Run [runDesk]. The steps are: `say:<one sentence>` (sent through the input box, wait until the front desk cycle is completed), `wait:running|queued|needsyou|idle|report|tasks=N`
 * (Wait for the task board/report to reach that point), `sleep:<seconds>`, `home` (retreat to the desktop, and follow up with the report), `notifications` (note down the notification at this moment MAX).
 * deskParallelMax Only temporarily change the parallel limit during this run, and change it back when it is finished. Each sentence in result.txt has one line turnN (first word/first task/milliseconds after finishing speaking, dispatched task, tool label, reply),
 * The front desk reports a line of reportN, the final task board, tools and notifications adjusted in the background.
 *
 * The record is written to the App external file directory acceptance/<liveRun>/:log.txt (what the model said at each step, tool calls and result summary),
 * result.txt (model, goal, result, number of steps, time taken, final answer), screenshots of each step of the virtual screen and the main screen;
 * After sending `-e liveSettleSec N`, wait at most N seconds for the ending judgment and learning to be completed, and write what you have learned into learned.txt.
 */
@RunWith(AndroidJUnit4::class)
class LiveRunTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val args: Bundle = InstrumentationRegistry.getArguments()

    @After
    fun tearDown() {
        testTasks.modelFactory = TaskEnvironment.defaultModelFactory
        testTasks.evalHooks.operatingPace = null
    }

    @Test
    fun configureProvider() {
        val key = args.getString("liveKey")
        val main = args.getString("liveMain")
        assumeTrue(key != null || main != null)
        val store = ProviderStore.get(context)
        var saved: String? = null
        if (key != null) {
            val model = args.getString("liveModel") ?: error("liveModel missing")
            val id = args.getString("liveId") ?: model
            val baseUrl = args.getString("liveBaseUrl") ?: ProviderPresets.all.first().baseUrl
            // The ability is selected based on the template whose address matches the address (the same as selecting the template in the settings, including the prompt word caching method)
            val preset = ProviderPresets.forBaseUrl(baseUrl) ?: ProviderPresets.all.first()
            store.save(
                ProviderConfig(
                    id, ProviderConfig.Kind.OpenAiCompat, baseUrl,
                    // View the main model and view the positioning verified: Open according to parameters (positioning verification is only given when there is actual measurement evidence)
                    model, preset.capabilities.copy(vision = args.getString("liveVision") == "true",
                        groundingVerified = args.getString("liveGroundingVerified") == "true"), name = id,
                ),
                key,
            )
            check(store.apiKey(id) == key) { "key not stored" }
            saved = id
        }
        // The configuration must be used for a purpose, otherwise it will be cleared as if no one is using it: when the main model is not specified, use the newly saved one.
        (main ?: saved)?.let { check(store.choose(ModelRole.Main, RoleChoice.Model(it))) { "cannot assign $it" } }
        // Main model for viewing pictures: Main model for viewing pictures
        if (args.getString("liveVision") == "true") store.choose(ModelRole.Vision, RoleChoice.SameAsMain)
    }

    @Test
    fun runGoal() {
        val goal = args.getString("liveGoal")
        assumeTrue(goal != null)
        // The process launched by the test is not set to the App language. Start normally and change the default language to it: the built-in browser presses it to ask the website for the page language.
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            val ctx = InstrumentationRegistry.getInstrumentation().targetContext
            ctx.getSystemService(android.app.LocaleManager::class.java).applicationLocales
                .takeUnless { it.isEmpty }?.let { android.os.LocaleList.setDefault(it) }
        }
        val run = args.getString("liveRun") ?: "run"
        val timeoutMs = (args.getString("liveTimeoutSec")?.toLong() ?: 600) * 1000
        val onTakeover = args.getString("liveOnTakeover") ?: "cancel"
        val moveAwayAt = args.getString("liveMoveAwayAtStep")?.toInt() ?: -1
        val cancelAt = args.getString("liveCancelAtStep")?.toInt() ?: -1
        val pace = OperatingPace.parse(args.getString("livePace")) ?: OperatingPace.FAST
        testTasks.evalHooks.operatingPace = pace
        var cancelled = false
        val dir = File(context.getExternalFilesDir(null), "acceptance/$run").apply { deleteRecursively(); mkdirs() }
        val log = File(dir, "log.txt")
        fun note(s: String) = log.appendText("[${System.currentTimeMillis()}] $s\n")

        DeviceSupport.shell()
        DeviceSupport.service()
        val store = ProviderStore.get(context)
        val cfg = store.configFor(ModelRole.Main) ?: error("no main model configured")
        val recorder = Recorder(::note)
        testTasks.modelFactory = { ctx, s -> TaskEnvironment.defaultModelFactory(ctx, s)?.let { recorder.wrap(it) } }
        note("model=${cfg.model} pace=${pace.name.lowercase()} goal=$goal")
        // Learn to run in the process-level scope after the task ends; note down a few permanent things there at the beginning, and wait for it to return to this number at the end.
        val memory = MemoryRuntime.of(context)
        val learningJob = memory.scope.coroutineContext[Job]!!
        val resident = learningJob.children.count { it.isActive }

        val before = DeviceTaskState.runs.value.toSet()
        compose.typeAndSend(goal!!)
        // Put away the keyboard after sending: The small background screen screen below the dialogue page is revealed, just like real people put away the keyboard after sending.
        compose.runOnUiThread {
            val w = compose.activity.window
            compose.activity.currentFocus?.clearFocus()
            WindowCompat.getInsetsController(w, w.decorView).hide(WindowInsetsCompat.Type.ime())
        }
        val chat = (context.applicationContext as MaxApp).chat
        chat.ui.value.blocked?.let { error("blocked by prerequisites: $it") }
        // Sent, there is this question in the conversation; if not, report it immediately, don’t wait in vain until it times out.
        check(chat.ui.value.exchanges.any { it.goal == goal.trim() }) {
            "send did not go out: composer=${chat.ui.value.composer} exchanges=${chat.ui.value.exchanges.size} task=${DeviceTaskState.state.value}"
        }
        val t0 = System.currentTimeMillis()
        // Chat to the front desk: This sentence goes to the front desk first, and is dispatched as a background task (running in its own sub-session), followed by the dispatched task;
        // When the front desk only replies and does not dispatch orders, the reply from the front desk is the answer for this round.
        val dispatched: Any? = DeviceSupport.pollUntil(timeoutMs) {
            compose.mainClock.advanceTimeBy(250)
            DeviceTaskState.runs.value.firstOrNull { it !in before }
                ?: chat.ui.value.exchanges.lastOrNull { it.goal == goal.trim() }
                    ?.takeIf { it.status != com.hmx.assistant.chat.ui.ExchangeStatus.Working && it.deskTasks.isEmpty() }
                    ?.let { it.deskReply.orEmpty() }
        }
        val task = dispatched as? TaskRun
        val deskOnly = dispatched as? String
        note("desk dispatched=${task?.key} child=${task?.conversationId} deskOnlyReply=${deskOnly?.take(300)}")

        var lastStep = -1
        var takeovers = 0
        var movedAway = false
        var pausesHandled = 0
        var end: TaskState? = null
        var last: TaskState? = null
        while (task != null && System.currentTimeMillis() - t0 < timeoutMs) {
            val s = task.state.value
            if (s != last) {
                note("state $s")
                last = s
            }
            if (s is TaskState.Running && s.step != lastStep) {
                lastStep = s.step
                frame(dir, "step-%02d".format(s.step))
            }
            if (moveAwayAt > 0 && !movedAway && s is TaskState.Running && s.step >= moveAwayAt) {
                val shell = DeviceSupport.shell()
                val task = shell.topTaskId(testTasks.agentDisplayId.value)
                movedAway = true
                note("moving task $task (${shell.packageOfTask(task)}) to the main screen: ${task >= 0 && shell.moveTask(task, 0)}")
            }
            if (cancelAt > 0 && !cancelled && s is TaskState.Running && s.step >= cancelAt) {
                cancelled = true
                note("stopping at step ${s.step}")
                TaskService.cancel(context, task.key)
            }
            if (s is TaskState.Held && s.reason.resumable && pausesHandled == 0) {
                pausesHandled++
                Thread.sleep(3000)
                val shell = DeviceSupport.shell()
                note("paused; still paused after 3s: ${task.state.value}; main top task=${shell.topTaskId(0)} pkg=${shell.packageOfTask(shell.topTaskId(0))}")
                note("notifications: " + mikaNotifications())
                mainShot(dir, "paused-main")
                TaskService.resume(context, task.key)
                note("resume requested")
            }
            if (s is TaskState.WaitingTakeover && takeovers == 0) {
                takeovers++
                Thread.sleep(800)
                frame(dir, "takeover-agent")
                mainShot(dir, "takeover-main")
                note("takeover requested; action=$onTakeover")
                if (onTakeover == "handback") TaskService.handBack(context, runKey = task.key) else TaskService.cancel(context, task.key)
            }
            if (s is TaskState.Succeeded || s is TaskState.Failed || s == TaskState.Cancelled) {
                end = s
                note("desk board at end: ${chat.ui.value.deskTasks.joinToString { "${it.taskId} ${it.state}" }}")
                break
            }
            // The clock of the interface test only runs when the test is pushed: push it forward while waiting, and the steps, timing, and small screen of the dialogue page will be refreshed as usual (used for recording demonstrations)
            compose.mainClock.advanceTimeBy(250)
            Thread.sleep(250)
        }
        val wall = (System.currentTimeMillis() - t0) / 1000.0
        if (end == null && task != null) {
            note("timeout, cancelling")
            TaskService.cancel(context, task.key)
        }
        Thread.sleep(1500)
        compose.waitForIdle()
        mainShot(dir, "end-main")
        // Handover after stopping: The task runs in the sub-session dispatched by the front desk, and waits for it to be recorded in the sub-session as the answer for that round.
        val app = context.applicationContext as MaxApp
        val summary = if (end == TaskState.Cancelled) DeviceSupport.pollUntil(30_000) {
            app.conversations.turns(task!!.conversationId).lastOrNull()?.let(com.hmx.assistant.core.agent.Conversation::stopSummary)
        }.also {
            note("stop summary: $it")
            compose.waitForIdle()
            mainShot(dir, "stopped-summary")
        } else null
        val outcome = when (end) {
            is TaskState.Succeeded -> "succeeded"
            is TaskState.Failed -> "failed"
            TaskState.Cancelled -> if (takeovers > 0) "takeover(cancelled)" else "cancelled"
            else -> if (deskOnly != null) "desk_reply" else "timeout"
        }
        val answer = when (end) {
            is TaskState.Succeeded -> end.answer
            is TaskState.Failed -> end.reason
            else -> deskOnly.orEmpty()
        }
        // liveSettleSec: Wait until the ending judgment and learning after handing over are completed, and write what you learned into learned.txt
        val settleMs = (args.getString("liveSettleSec")?.toLong() ?: 0) * 1000
        if (settleMs > 0) {
            val settled = DeviceSupport.pollUntil(settleMs) { true.takeIf { learningJob.children.count { it.isActive } <= resident } } != null
            note("learning settled=$settled")
            File(dir, "learned.txt").writeText(learned(memory))
        }
        val keepSec = args.getString("liveKeepCheckSec")?.toLongOrNull() ?: 0
        val kept = if (keepSec > 0) keptPageCheck(keepSec, dir, ::note) else ""
        File(dir, "result.txt").writeText(
            "model=${cfg.model}\ngoal=$goal\noutcome=$outcome\nsteps=${recorder.calls}\nmaxStep=$lastStep\n" +
                "takeovers=$takeovers\npauses=$pausesHandled\nwallSec=$wall\ninputTokens=${recorder.inTokens}\noutputTokens=${recorder.outTokens}\n" +
                "answer=$answer\n" + (summary?.let { "summary=$it\n" } ?: "") + kept,
        )
    }

    /**
     * The chat page goes through multiple rounds of acceptance at the front desk: press [deskScript] to proceed step by step, write in the input box through the real interface, click Send, and watch each round at the front desk read-only
     * ([DeskWatch]): The first word, the first task, how long it took to finish, what was assigned, the small tool labels on the top, and every change on the task board.
     * Take a screenshot of the main screen at each step, and write each round and task board into result.txt at the end.
     */
    @Test
    fun runDesk() {
        val script = args.getString("deskScript")
        assumeTrue(script != null)
        val run = args.getString("deskRun") ?: "desk"
        val waitMs = (args.getString("deskWaitSec")?.toLong() ?: 300) * 1000
        testTasks.evalHooks.operatingPace = OperatingPace.parse(args.getString("livePace")) ?: OperatingPace.FAST
        val dir = File(context.getExternalFilesDir(null), "acceptance/$run").apply { deleteRecursively(); mkdirs() }
        val log = File(dir, "log.txt")
        fun note(s: String) = log.appendText("[${System.currentTimeMillis()}] $s\n")
        DeviceSupport.shell()
        DeviceSupport.service()
        val app = context.applicationContext as MaxApp
        val chat = app.chat
        val flags = FeatureFlags.get(context)
        val parallelBefore = flags.parallelMax()
        // The upper limit of parallelism will only be temporarily changed during this acceptance period (MAX to your own settings), and will be changed back at the end.
        args.getString("deskParallelMax")?.toInt()?.let { flags.setParallelMax(it) }
        val recorder = Recorder(::note)
        testTasks.modelFactory = { ctx, s -> TaskEnvironment.defaultModelFactory(ctx, s)?.let { recorder.wrap(it) } }
        if (args.getString("deskNew") != "false") compose.runOnUiThread { chat.newConversation() }
        compose.waitForIdle()
        note("parallelMax=${flags.parallelMax()} (was $parallelBefore) limit=${app.taskState.parallelLimit.value} script=$script")
        val watch = DeskWatch(chat.ui, ::note, System::currentTimeMillis).apply { start() }
        val sent = mutableListOf<Pair<String, Long>>()
        val results = StringBuilder()
        fun board() = chat.ui.value.deskTasks
        fun waitUntil(what: String, cond: () -> Boolean): Boolean {
            val ok = DeviceSupport.pollUntil(waitMs) {
                compose.mainClock.advanceTimeBy(250)
                true.takeIf { cond() }
            } != null
            note("wait $what: ${if (ok) "ok" else "TIMEOUT"} board=${board().joinToString { "${it.taskId} ${it.state}${it.position?.let { p -> "#$p" } ?: ""}" }}")
            return ok
        }
        val ended = setOf(DeskTaskPhase.Done, DeskTaskPhase.Failed, DeskTaskPhase.Cancelled)
        try {
            script!!.split("||").map { it.trim() }.filter { it.isNotEmpty() }.forEachIndexed { i, step ->
                val (kind, value) = step.substringBefore(':') to step.substringAfter(':', "")
                note("step $i: $step")
                val ok = when (kind) {
                    "say" -> {
                        val seen = watch.turns().map { it.runId }.toSet()
                        val at = System.currentTimeMillis()
                        compose.typeAndSend(value)
                        compose.runOnUiThread {
                            val w = compose.activity.window
                            compose.activity.currentFocus?.clearFocus()
                            WindowCompat.getInsetsController(w, w.decorView).hide(WindowInsetsCompat.Type.ime())
                        }
                        chat.ui.value.blocked?.let { error("blocked by prerequisites: $it") }
                        sent += value.trim() to at
                        // This time the front desk has finished returning (finishing the conversation or just placing the order) before going downstairs.
                        waitUntil("reply to \"$value\"") { watch.turnFor(value.trim(), seen)?.doneAt != null }
                    }
                    "wait" -> when {
                        value == "running" -> waitUntil(value) { board().any { it.state == DeskTaskPhase.Running } }
                        value == "needsyou" -> waitUntil(value) { board().any { it.state == DeskTaskPhase.NeedsYou } }
                        value == "queued" -> waitUntil(value) { board().any { it.state == DeskTaskPhase.Queued } }
                        value == "idle" -> waitUntil(value) {
                            board().isNotEmpty() && board().all { it.state in ended } && watch.turns().none { it.doneAt == null }
                        }
                        value.startsWith("tasks=") -> value.removePrefix("tasks=").toInt().let { n -> waitUntil(value) { board().size >= n } }
                        value == "report" -> watch.turns().count { it.isReport }.let { n -> waitUntil(value) { watch.turns().count { it.isReport && it.doneAt != null } > n } }
                        else -> error("unknown wait $value")
                    }
                    "sleep" -> { Thread.sleep(value.toLong() * 1000); true }
                    // The page retreats to the background: subsequent reporting should be done in detail (write back the session, send notifications); when it comes back, reopen it from the entrance on the desktop
                    "home" -> { sh("input keyevent KEYCODE_HOME"); Thread.sleep(1500); true }
                    "notifications" -> { note("notifications: " + mikaNotifications()); true }
                    else -> error("unknown step $step")
                }
                compose.mainClock.advanceTimeBy(500)
                runCatching { compose.waitForIdle() }
                mainShot(dir, "step-%02d".format(i))
                results.append("step$i=$step ok=$ok\n")
            }
        } finally {
            watch.stop()
            flags.setParallelMax(parallelBefore)
            val turns = watch.turns()
            sent.forEachIndexed { i, (text, at) ->
                val turn = turns.firstOrNull { it.goal == text && it.seenAt >= at }
                results.append("turn$i.text=$text\nturn$i.${turn?.describe(at) ?: "missing"}\n")
            }
            turns.filter { it.isReport }.forEachIndexed { i, t -> results.append("report$i.${t.describe()}\n") }
            results.append("board=" + board().joinToString(" ; ") { "${it.taskId} ${it.state}${it.position?.let { p -> "#$p" } ?: ""} ${it.title}" } + "\n")
            results.append("conversationId=${chat.ui.value.conversationId}\n")
            // Saved rounds: The report when the page is no longer written back to the session (status = desk_report), which can be seen here
            chat.ui.value.conversationId?.let { id ->
                app.conversations.turns(id).forEachIndexed { i, t ->
                    results.append("saved$i=${t.status} user=${t.userText.take(40)} said=${t.outcome.replace('\n', ' ').take(160)}\n")
                }
            }
            results.append("backendSteps=${recorder.calls} backendTools=${recorder.toolCalls.map { it.first }.distinct().joinToString(",")}\n")
            results.append("notifications=${mikaNotifications()}\n")
            File(dir, "result.txt").writeText(results.toString())
            // If you're still running, stop it and don't stay on your phone.
            board().filter { it.state !in ended }.forEach { v ->
                DeviceTaskState.runs.value.firstOrNull { it.conversationId == v.taskId }?.let { TaskService.cancel(context, it.key) }
            }
        }
    }

    /**
     * Is the page left in the background after the task still running: read the playback progress of the media on the page twice every [seconds] seconds and a count-only timer (only put into the page for this acceptance,
     * Do not touch the page's own things), save a picture of its display. Returns the number of lines written into result.txt.
     */
    private fun keptPageCheck(seconds: Long, dir: File, note: (String) -> Unit): String {
        val keeper = (context.applicationContext as MaxApp).pageKeeper
        val page = keeper.page.value
        val tab = keeper.keptTab()
        if (page == null || tab == null) {
            note("no kept page after the run")
            return "keptPage=none\n"
        }
        val probe = "(function(){if(!window.__keepCheck){window.__keepCheck=0;setInterval(function(){window.__keepCheck++},200);}" +
            "return JSON.stringify({timer:window.__keepCheck,media:Array.from(document.querySelectorAll('video,audio')).map(function(m){return {t:m.currentTime,paused:m.paused}})});})()"
        fun read(): org.json.JSONObject? {
            val latch = java.util.concurrent.CountDownLatch(1)
            var raw: String? = null
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                if (tab.destroyed) latch.countDown() else tab.view.evaluateJavascript(probe) { raw = it; latch.countDown() }
            }
            latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
            return raw?.let { r -> runCatching { org.json.JSONObject(org.json.JSONTokener(r).nextValue() as String) }.getOrNull() }
        }
        val first = read()
        Thread.sleep(seconds * 1000)
        val second = read()
        note("kept page ${page.host}: before=$first after=$second")
        fun times(o: org.json.JSONObject?) = o?.optJSONArray("media")?.let { a -> (0 until a.length()).map { a.getJSONObject(it).optDouble("t") } }.orEmpty()
        val before = times(first)
        val after = times(second)
        val mediaAdvanced = after.indices.any { i -> before.getOrNull(i)?.let { after[i] > it } == true }
        val timerAdvanced = (second?.optInt("timer") ?: 0) > (first?.optInt("timer") ?: 0)
        kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeoutOrNull(5_000) { keeper.frames().filterNotNull().first() } }?.let { bmp ->
            File(dir, "kept-frame.png").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        val notified = mikaNotifications().contains(appString(R.string.kept_notif_title))
        // WebView Can only be asked on the main thread
        var keptUrl: String? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { keptUrl = if (tab.destroyed) null else tab.view.url }
        return "keptPage=${page.host}\nkeptUrl=$keptUrl\nkeptMedia=${before.size}\nkeptMediaAdvanced=$mediaAdvanced\n" +
            "keptTimerAdvanced=$timerAdvanced\nkeptPageAlive=${!tab.destroyed && keeper.page.value?.id == page.id}\nkeptNotification=$notified\n"
    }

    @Test
    fun runPageAsk() {
        val url = args.getString("liveUrl")
        val goal = args.getString("liveGoal")
        assumeTrue(url != null && goal != null)
        val run = args.getString("liveRun") ?: "page"
        val timeoutMs = (args.getString("liveTimeoutSec")?.toLong() ?: 600) * 1000
        val onTakeover = args.getString("liveOnTakeover") ?: "cancel"
        val touchAt = args.getString("liveTouchAtStep")?.toInt() ?: -1
        val resumeAfterMs = (args.getString("liveResumeAfterSec")?.toLong() ?: 5) * 1000
        testTasks.evalHooks.operatingPace = OperatingPace.parse(args.getString("livePace")) ?: OperatingPace.FAST
        val dir = File(context.getExternalFilesDir(null), "acceptance/$run").apply { deleteRecursively(); mkdirs() }
        val log = File(dir, "log.txt")
        fun note(s: String) = log.appendText("[${System.currentTimeMillis()}] $s\n")
        val instr = InstrumentationRegistry.getInstrumentation()
        val app = context.applicationContext as MaxApp
        val store = ProviderStore.get(context)
        val cfg = store.configFor(ModelRole.Main) ?: error("no main model configured")
        val recorder = Recorder(::note)
        testTasks.modelFactory = { ctx, s -> TaskEnvironment.defaultModelFactory(ctx, s)?.let { recorder.wrap(it) } }
        note("model=${cfg.model} url=$url goal=$goal")

        // Enter the browser from the sidebar, open the URL, and wait for the page to load.
        compose.onNodeWithContentDescription(appString(R.string.chat_menu)).performClick()
        compose.awaitOne(appString(R.string.drawer_browser)).performClick()
        compose.waitForIdle()
        val browser = UserBrowser.of(context)
        compose.runOnUiThread { browser.open(url!!)?.let { error("cannot open $url: $it") } }
        fun loaded() = DeviceSupport.pollUntil(30_000) { browser.page.value?.takeIf { !it.loading && it.progress >= 100 } } != null
        note("page loaded=${loaded()}")
        if (args.getString("liveDesktop") == "true") {
            compose.runOnUiThread { browser.setDesktop(true) }
            Thread.sleep(1000)
            note("desktop page loaded=${loaded()}")
        }
        Thread.sleep(1500)
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("page-ask-bar").fetchSemanticsNodes().isNotEmpty() }
        if (args.getString("liveNew") == "true" && compose.onAllNodesWithTag("page-ask-fresh").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithTag("page-ask-fresh").performClick()
        }
        mainShot(dir, "step-00")
        val before = DeviceTaskState.runs.value.toSet()
        compose.onNodeWithTag("page-ask-field").performTextInput(goal!!)
        compose.onNodeWithTag("page-ask-send").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        val task = DeviceSupport.pollUntil(15_000) {
            DeviceTaskState.runs.value.firstOrNull { it !in before && AttachedPage.parse(it.goal).words == goal.trim() }
        } ?: error("the page question did not start a task: runs=${DeviceTaskState.runs.value.map { it.goal.take(60) }}")
        val conversationId = task.conversationId
        note("task ${task.key} conversation=$conversationId")
        val t0 = System.currentTimeMillis()

        var lastStep = -1
        var last: TaskState? = null
        var borrowed = false
        var pauses = 0
        var userPauses = 0
        var takeovers = 0
        var asked = false
        var touched = false
        var pausedByTouch = false
        var resumed = false
        var end: TaskState? = null
        // Pause is calculated based on every occurrence that appears in the status stream (polling will miss short pauses, and will also miss the period between touching and testing yourself before resuming)
        val seen = java.util.Collections.synchronizedList(mutableListOf<TaskState>())
        val watch = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
            var prev: TaskState? = null
            task.state.collect { st ->
                if (st is TaskState.Held && prev !is TaskState.Held) seen += st
                prev = st
            }
        }
        while (System.currentTimeMillis() - t0 < timeoutMs) {
            val s = task.state.value
            if (browser.loans.lentTo.value == conversationId) borrowed = true
            if (s != last) {
                note("state $s")
                if (s is TaskState.WaitingInput) asked = true
                last = s
            }
            if (s is TaskState.Running && s.step != lastStep) {
                lastStep = s.step
                compose.mainClock.advanceTimeBy(250)
                mainShot(dir, "step-%02d".format(s.step))
            }
            if (touchAt > 0 && !touched && s is TaskState.Running && s.step >= touchAt) {
                touched = true
                note("finger swipe on the page at step ${s.step}: ${swipeOnPage()}")
                pausedByTouch = DeviceSupport.pollUntil(3_000) { true.takeIf { PageAskModel.pausedForUser(task.state.value) } } != null
                compose.mainClock.advanceTimeBy(500)
                compose.waitForIdle()
                val banner = compose.onAllNodesWithTag("page-paused-banner").fetchSemanticsNodes().isNotEmpty()
                val card = compose.onAllNodesWithTag("page-card").fetchSemanticsNodes().isNotEmpty()
                note("paused by touch=$pausedByTouch banner=$banner card=$card state=${task.state.value}")
                mainShot(dir, "paused")
                Thread.sleep(resumeAfterMs)
                note("still paused after ${resumeAfterMs / 1000}s: ${PageAskModel.pausedForUser(task.state.value)}")
                if (banner) compose.onNodeWithTag("page-paused-resume").performClick() else TaskService.resume(context, task.key)
                resumed = DeviceSupport.pollUntil(5_000) { true.takeIf { !PageAskModel.pausedForUser(task.state.value) } } != null
                note("resumed=$resumed state=${task.state.value}")
                compose.waitForIdle()
                mainShot(dir, "resumed")
            }
            if (s is TaskState.WaitingTakeover && takeovers == 0) {
                takeovers++
                Thread.sleep(800)
                mainShot(dir, "takeover")
                note("takeover requested; action=$onTakeover")
                if (onTakeover == "handback") TaskService.handBack(context, runKey = task.key) else TaskService.cancel(context, task.key)
            }
            if (s is TaskState.Succeeded || s is TaskState.Failed || s == TaskState.Cancelled) {
                end = s
                break
            }
            compose.mainClock.advanceTimeBy(250)
            Thread.sleep(250)
        }
        val wall = (System.currentTimeMillis() - t0) / 1000.0
        if (end == null) {
            note("timeout, cancelling")
            TaskService.cancel(context, task.key)
        }
        Thread.sleep(1500)
        watch.cancel()
        synchronized(seen) {
            pauses = seen.size
            userPauses = seen.count(PageAskModel::pausedForUser)
            note("pauses: ${seen.joinToString { (it as TaskState.Held).reason.why }}")
        }
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        mainShot(dir, "end")
        val userTabUrl = browser.page.value?.url
        val origin = app.conversations.pageOrigin(conversationId)
        val urls = recorder.toolCalls.filter { it.first == "web_navigate" }.mapNotNull { Regex("\"url\"\\s*:\\s*\"([^\"]+)\"").find(it.second)?.groupValues?.get(1) }
        val reopened = urls.any { PageConversations.pageKey(it) == PageConversations.pageKey(url!!) }
        // Return to the conversation page and open the sidebar: This conversation has a small label "Web Page". First, hide the notification bar and floating notification (covering it will not cut off the sidebar);
        // The clock for interface testing needs to be pushed until the animation that slides out of the sidebar is completed.
        fun menuShown() = compose.onAllNodesWithContentDescription(appString(R.string.chat_menu)).fetchSemanticsNodes().isNotEmpty()
        for (i in 0 until 8) {
            if (menuShown()) break
            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            compose.mainClock.advanceTimeBy(600)
            compose.waitForIdle()
        }
        var listedAsWeb = false
        for (attempt in 1..3) {
            sh("cmd statusbar collapse")
            Thread.sleep(1500)
            runCatching { compose.onNodeWithContentDescription(appString(R.string.chat_menu)).performSemanticsAction(SemanticsActions.OnClick) }
                .onFailure { note("menu not clickable: $it") }
            repeat(8) {
                compose.mainClock.advanceTimeBy(250)
                Thread.sleep(150)
            }
            compose.waitForIdle()
            listedAsWeb = DeviceSupport.pollUntil(5_000) {
                compose.mainClock.advanceTimeBy(250)
                true.takeIf { compose.onAllNodesWithTag("conversation-web", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            } != null
            val drawerOpen = compose.onAllNodesWithTag("drawer").fetchSemanticsNodes().isNotEmpty()
            note("drawer attempt $attempt: open=$drawerOpen webTag=$listedAsWeb")
            if (drawerOpen) break
        }
        mainShot(dir, "drawer")
        val outcome = when (end) {
            is TaskState.Succeeded -> "succeeded"
            is TaskState.Failed -> "failed"
            TaskState.Cancelled -> if (takeovers > 0) "takeover(cancelled)" else "cancelled"
            else -> "timeout"
        }
        val answer = when (end) {
            is TaskState.Succeeded -> end.answer
            is TaskState.Failed -> end.reason
            else -> ""
        }
        File(dir, "result.txt").writeText(
            "model=${cfg.model}\nurl=$url\ngoal=$goal\noutcome=$outcome\nsteps=${recorder.calls}\nmaxStep=$lastStep\n" +
                "takeovers=$takeovers\nasked=$asked\npauses=$pauses\nuserPauses=$userPauses\nwallSec=$wall\n" +
                "inputTokens=${recorder.inTokens}\noutputTokens=${recorder.outTokens}\n" +
                "borrowed=$borrowed\nfirstToolCalls=${recorder.toolCalls.take(5).joinToString(" ; ") { "${it.first} ${it.second.take(120)}" }}\n" +
                "urlsOpened=${urls.joinToString(" ")}\nreopenedSameUrl=$reopened\nuserTabUrlAtEnd=$userTabUrl\n" +
                "touchAtStep=$touchAt\npausedByTouch=$pausedByTouch\nresumed=$resumed\n" +
                "conversationId=$conversationId\npageOrigin=${origin?.let { "${it.host} ${it.url} ${it.title}" }}\nlistedAsWeb=$listedAsWeb\n" +
                "answer=$answer\n",
        )
        // MAX Your own clicking and scrolling should not make the task think that the user is operating
        if (touchAt <= 0) check(userPauses == 0) { "the run paused as if the user touched the page ($userPauses times) though nobody did" }
        else check(pausedByTouch && resumed) { "touch at step $touchAt: paused=$pausedByTouch resumed=$resumed" }
    }

    /** Use your finger to swipe up a short section of the web page on the browser page through the window (the upper half of the web page cannot be covered by the panel; the swipe will not click on the link); return to where you swiped. */
    private fun swipeOnPage(): String {
        val instr = InstrumentationRegistry.getInstrumentation()
        var at: IntArray? = null
        var size = 0 to 0
        instr.runOnMainSync {
            fun find(v: android.view.View): android.webkit.WebView? = when (v) {
                is android.webkit.WebView -> v.takeIf { it.isShown }
                is android.view.ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it)) }
                else -> null
            }
            find(compose.activity.window.decorView)?.let { w ->
                at = IntArray(2).also(w::getLocationOnScreen)
                size = w.width to w.height
            }
        }
        val o = at ?: return "no page view"
        val x = o[0] + size.first / 2f
        val y0 = o[1] + size.second * 0.3f
        val down = android.os.SystemClock.uptimeMillis()
        fun send(action: Int, y: Float, t: Long) {
            val e = android.view.MotionEvent.obtain(down, t, action, x, y, 0).apply { source = android.view.InputDevice.SOURCE_TOUCHSCREEN }
            instr.sendPointerSync(e)
            e.recycle()
        }
        send(android.view.MotionEvent.ACTION_DOWN, y0, down)
        for (i in 1..5) send(android.view.MotionEvent.ACTION_MOVE, y0 - i * 12f, down + i * 16L)
        send(android.view.MotionEvent.ACTION_UP, y0 - 60f, down + 100)
        return "x=$x y=$y0"
    }

    /** Everything I have learned so far: personal skills (current and draft), various supplements of App knowledge, and the number of memorized routes. */
    private fun learned(memory: MemoryRuntime): String = buildString {
        val skills = memory.skills()
        skills.list().forEach { appendLine("skill ${it.name} status=${it.status} outcomes=${it.outcomes}\n${it.markdown}\n") }
        skills.drafts().forEach { (id, s) -> appendLine("skill-draft $id ${s.name}\n${s.markdown}\n") }
        memory.appKnowledge().all().forEach { appendLine("app ${it.appName} stage=${it.stage} lesson=${it.lesson} revises=${it.revises} trials=${it.trialOutcomes}\n${it.markdown}\n") }
        appendLine("routes=${(context.applicationContext as MaxApp).routes.count()}")
    }

    /** MAX The title, text, and button of the current notification (taken from dumpsys notification. */
    private fun mikaNotifications(): String = sh("dumpsys notification --noredact")
        .split("NotificationRecord(").drop(1).filter { "pkg=com.hmx.assistant " in it }
        .joinToString(" || ") { rec ->
            rec.lines().map { it.trim() }
                .filter { it.startsWith("android.title=") || it.startsWith("android.text=") || it.startsWith("[") && "\"" in it }
                .joinToString(" | ")
        }.take(1500)

    private fun frame(dir: File, name: String) {
        val bmp = DeviceTaskState.frames.value ?: return
        runCatching { File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    private fun mainShot(dir: File, name: String) {
        val bmp = InstrumentationRegistry.getInstrumentation()
            .getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES).takeScreenshot() ?: return
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 80, it) }
    }

    /** Only records, no changes: each reply of the real model and the tool results of the previous step are written into the log. */
    private class Recorder(private val note: (String) -> Unit) {
        @Volatile var calls = 0
        @Volatile var inTokens = 0
        @Volatile var outTokens = 0
        /** Tools (names, parameters) that the model has adjusted, in order. */
        val toolCalls: MutableList<Pair<String, String>> = java.util.Collections.synchronizedList(mutableListOf())

        fun wrap(inner: ChatModel) = object : ChatModel {
            override val capabilities = inner.capabilities
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
                messages.lastOrNull()?.parts?.filterIsInstance<Part.ToolResult>()?.forEach {
                    note("  result${if (it.isError) " ERROR" else ""}: ${it.content.take(400).replace('\n', ' ')}")
                }
                messages.lastOrNull()?.parts?.filterIsInstance<Part.Text>()?.forEach {
                    note("  user/tool text: ${it.text.take(300).replace('\n', ' ')}")
                }
                val t = System.currentTimeMillis()
                val reply = try {
                    inner.complete(system, messages, tools)
                } catch (e: Exception) {
                    note("model error: $e")
                    throw e
                }
                calls++
                reply.usage?.let { inTokens += it.inputTokens; outTokens += it.outputTokens }
                note("call#$calls ${System.currentTimeMillis() - t}ms stop=${reply.stopReason}")
                reply.parts.forEach { p ->
                    when (p) {
                        is Part.Text -> note("  say: ${p.text.take(500).replace('\n', ' ')}")
                        is Part.ToolCall -> {
                            toolCalls += p.name to p.argsJson
                            note("  tool: ${p.name} ${p.argsJson.take(300)}")
                        }
                        is Part.Thinking -> note("  think: ${p.text.take(200).replace('\n', ' ')}")
                        else -> Unit
                    }
                }
                return reply
            }
        }
    }
}
