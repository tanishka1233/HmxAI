package com.hmx.assistant.task

import org.junit.Rule
import com.hmx.assistant.ChineseUi
import com.hmx.assistant.DeviceTaskState
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.graphics.BitmapFactory
import android.os.PowerManager
import android.view.Display
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hmx.assistant.cap.phone.a11y.DeviceSupport
import com.hmx.assistant.cap.phone.a11y.DeviceSupport.SETTINGS
import com.hmx.assistant.cap.phone.a11y.DeviceSupport.pollUntil
import com.hmx.assistant.cap.phone.a11y.DeviceSupport.sh
import com.hmx.assistant.MaxApp
import com.hmx.assistant.core.agent.FailKind
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.core.model.Capabilities
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.ModelReply
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.StopReason
import com.hmx.assistant.core.model.ToolSpec
import com.hmx.assistant.core.personal.PersonalTask
import com.hmx.assistant.core.trigger.TriggerDefinition
import com.hmx.assistant.core.trigger.TriggerWindowState
import com.hmx.assistant.core.safety.verify.Verifier
import com.hmx.assistant.settings.FeatureFlags
import com.hmx.assistant.shell.IMikaShell
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger
import java.util.UUID
import kotlinx.coroutines.runBlocking

/**
 * Real machine test: Use the script model to drive TaskService, open the system settings on the virtual screen, and check the constant light, mute, pause when removed, and lock screen waiting.
 * Requires the built-in assistant to be running and MAX accessibility services to be turned on.
 */
@RunWith(AndroidJUnit4::class)
class TaskServiceTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var shell: IMikaShell
    /**
     * One script model for each task: the call number of the model and the number of verification times for each task. When sharing one, the previous task has not taken away the call
     * (Verification, closing) will be fetched by the next task, and the test will run to the front of the task.
     * In a task, it is not only the task itself that requires the model from the factory: the title of a new conversation and the explanation after it is finished are also required once each, and they are concurrent with the task.
     * No one can tell who will get it first. Therefore, the factory does not issue models according to "how many times they are requested", but always issues models from the most recently started mission (see [model]).
     */
    private val models = List(MAX_TASKS) { ScriptedModel() }
    /** The factory reads it on the task service's thread. */
    @Volatile private var started = 0
    /** The model of the task that was started last [start] (it is used for the first task before starting the task). */
    private val model: ScriptedModel get() = models[maxOf(0, started - 1)]

    private fun start(goal: String) {
        started++
        TaskService.start(context, goal)
    }
    private var settingsTask = -1
    private lateinit var priorAudio: String

    @Before
    fun setUp() {
        shell = DeviceSupport.shell()
        DeviceSupport.service()
        sh("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
        priorAudio = shell.getAudioMode(SETTINGS)!!
        // The tasks here are all initiated from the interface. It is recommended that when the first tool is called, the intention will be asked again; always answer "want to operate" and do not occupy the script.
        models.forEach { it.intent = "ACT" }
        testTasks.modelFactory = { _, _ -> model }
        testTasks.lightModelFactory = { _, _ -> null }
        testTasks.visionModelFactory = { _, _ -> null }
    }

    @After
    fun tearDown() {
        TaskService.cancel(context)
        pollUntil(10_000) { DeviceTaskState.state.value.takeIf { !it.running() } }
        pollUntil(10_000) { DeviceTaskState.busy.value.takeIf { !it } }
        // When the test fails in the middle, the settings may still remain on the home screen: only end the test and move the tasks to it.
        if (settingsTask >= 0 && shell.topTaskId(Display.DEFAULT_DISPLAY) == settingsTask) sh("am force-stop $SETTINGS")
        testTasks.modelFactory = TaskEnvironment.defaultModelFactory
        testTasks.lightModelFactory = TaskEnvironment.defaultLightModelFactory
        testTasks.visionModelFactory = TaskEnvironment.defaultVisionModelFactory
    }

    private fun TaskState.running() = this !is TaskState.Succeeded && this !is TaskState.Failed && this !is TaskState.Cancelled

    /** Open the task and let it open the settings on the virtual screen and return the virtual screen number; at this time the model is waiting for the second step. */
    private fun startWithSettingsOpen(): Int {
        start("测试任务")
        assertEquals(1, model.awaitCall().number)
        model.feed("phone_launch_app", """{"package":"$SETTINGS"}""")
        assertEquals(2, model.awaitCall().number)
        val displayId = testTasks.agentDisplayId.value
        assertTrue(displayId > 0)
        settingsTask = shell.topTaskId(displayId)
        assertTrue(settingsTask >= 0)
        return displayId
    }

    /** Submit an answer without verifiable value and wait for the task to end: there is nothing to be correct in the literal verification, so no additional verification is required, and the result is completed. [appOpened] is only for legibility at the call site. */
    private fun finishAndAwait(@Suppress("UNUSED_PARAMETER") appOpened: Boolean = true) {
        model.answer("done")
        val end = pollUntil(15_000) { DeviceTaskState.state.value.takeIf { !it.running() } }
        assertTrue("$end", end is TaskState.Succeeded && end.answer == "done" && !end.doubtful)
        // The status changes to End first, and the sound is restored until the finishing touches are completed busy before changing back to false
        pollUntil(10_000) { DeviceTaskState.busy.value.takeIf { !it } }
    }

    private fun awaitState(predicate: (TaskState) -> Boolean): TaskState =
        pollUntil(10_000) { DeviceTaskState.state.value.takeIf(predicate) } ?: error("state never matched: ${DeviceTaskState.state.value}")

    private fun mikaScreenLock(): String? =
        sh("dumpsys power").lines().map { it.trim() }.firstOrNull { "'Mika:task'" in it }

    /**
     * The answer on the product path does not require additional verification (the task is run with reviewFinalAnswer = false): the answer given by the model is handed over as it is, and the outcome is completed without verification;
     * Neither the main model nor the lightweight model receives verification requests. The rules for verification itself are managed by core unit tests.
     */
    @Test
    fun answerHandedOverWithoutReview() {
        val lightChecks = AtomicInteger()
        testTasks.lightModelFactory = { _, _ ->
            object : ChatModel {
                override val capabilities = Capabilities(toolCalls = false, vision = false, contextTokens = 8_000, reasoning = false)
                override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
                    // When equipped with a lightweight model, judge the intention and ask it first; the rest can only be verification and counting.
                    if (system == INTENT) return ModelReply(listOf(Part.Text("ACT")), StopReason.EndTurn, null)
                    if (system == TITLE) return ModelReply(listOf(Part.Text("测试对话")), StopReason.EndTurn, null)
                    if (system == Verifier.PROMPT) lightChecks.incrementAndGet()
                    return ModelReply(listOf(Part.Text(ScriptedModel.CANNOT_VERIFY)), StopReason.EndTurn, null)
                }
            }
        }
        model.verdict = ScriptedModel.CANNOT_VERIFY
        start("测试任务")
        assertEquals(1, model.awaitCall().number)
        model.feed("phone_observe")
        assertEquals(2, model.awaitCall().number)
        model.answer("电量是 9731 毫安时")
        val end = pollUntil(15_000) { DeviceTaskState.state.value.takeIf { !it.running() } }
        assertTrue("$end", end is TaskState.Succeeded && end.answer == "电量是 9731 毫安时" && !end.reviewed && end.unconfirmed.isEmpty())
        assertEquals(0, lightChecks.get())
        assertEquals(0, model.verifierRequests.get())
        pollUntil(10_000) { DeviceTaskState.busy.value.takeIf { !it } }
    }

    /** The task of not opening App does not create a virtual screen: the reading screen is a blank screen and prompts phone_launch_app first, the writing operation fails no_app_open, and there is no screen. */
    @Test
    fun noDisplayUntilLaunchApp() {
        start("你好")
        assertEquals(1, model.awaitCall().number)
        model.feed("phone_observe")
        val second = model.awaitCall()
        assertTrue(second.messages.last().toString(), "Start with phone_launch_app" in second.messages.last().toString())
        model.feed("phone_tap", """{"x":500,"y":500}""")
        val third = model.awaitCall()
        assertTrue(third.messages.last().toString(), "no_app_open" in third.messages.last().toString())
        assertEquals(-1, testTasks.agentDisplayId.value)
        assertEquals(null, DeviceTaskState.frames.value)
        assertEquals(null, DeviceTaskState.runs.value.single().phoneFrames.value)
        finishAndAwait(appOpened = false)
        assertEquals(-1, testTasks.agentDisplayId.value)

        // The first time phone_launch_app was built, and only one screen was built. The second task has its own script model, called starting from 1
        start("测试任务")
        assertEquals(1, model.awaitCall().number)
        assertEquals(-1, testTasks.agentDisplayId.value)
        model.feed("phone_launch_app", """{"package":"$SETTINGS"}""")
        assertEquals(2, model.awaitCall().number)
        val first = testTasks.agentDisplayId.value
        assertTrue(first > 0)
        settingsTask = shell.topTaskId(first)
        model.feed("phone_launch_app", """{"package":"$SETTINGS"}""")
        assertEquals(3, model.awaitCall().number)
        assertEquals(first, testTasks.agentDisplayId.value)
        assertNotNull(pollUntil(5_000) { DeviceTaskState.frames.value })
        val run = DeviceTaskState.runs.value.single()
        assertNotNull(pollUntil(5_000) { run.phoneFrames.value })
        finishAndAwait()
        assertEquals(-1, testTasks.agentDisplayId.value)
        assertEquals(null, run.phoneFrames.value)
    }

    @Test
    fun personalReplayKeepsAFrameFromTheTaskDisplay() {
        val personal = (context.applicationContext as MaxApp).personal
        val id = UUID.randomUUID().toString()
        val task = PersonalTask(id, id, "打开设置", "打开设置", "test", System.currentTimeMillis())
        personal.store.update { it.copy(tasks = it.tasks + task) }
        try {
            started++
            TaskService.start(context, task.goal, task.conversationId)
            assertEquals(1, model.awaitCall().number)
            model.feed("phone_launch_app", """{"package":"$SETTINGS"}""")
            assertEquals(2, model.awaitCall().number)
            val replay = pollUntil(8_000) { runBlocking { personal.replayFrames(id).firstOrNull() } }
            assertNotNull(replay)
            requireNotNull(BitmapFactory.decodeFile(replay!!.file.path)).recycle()
            finishAndAwait()
            assertTrue(replay.file.isFile)
        } finally {
            personal.store.update {
                it.copy(tasks = it.tasks.filterNot { t -> t.id == id }, messages = it.messages.filterNot { m -> m.taskId == id })
            }
        }
    }

    @Test
    fun openingSameAppPauses() {
        val displayId = startWithSettingsOpen()
        // Mute follows the opened App in the bypass coroutine, wait a moment
        assertEquals("ignore", pollUntil(5_000) { shell.getAudioMode(SETTINGS)?.takeIf { it == "ignore" } } ?: shell.getAudioMode(SETTINGS))

        // The simulated user opens the same App: task on the home screen and is moved to the home screen.
        assertTrue(shell.moveTask(settingsTask, Display.DEFAULT_DISPLAY))
        // The pause should be displayed immediately when the model is still "inferring" (before it reaches gate)
        assertEquals(TaskState.Held(TaskGate.paused(TaskGate.MOVED_AWAY)), awaitState { it is TaskState.Held })
        model.feed("phone_back")
        assertEquals(TaskState.Held(TaskGate.paused(TaskGate.MOVED_AWAY)), awaitState { it is TaskState.Held })
        // Does not automatically move back during pause
        Thread.sleep(1_500)
        assertEquals(settingsTask, shell.topTaskId(Display.DEFAULT_DISPLAY))

        TaskService.resume(context)
        assertEquals(3, model.awaitCall().number)
        assertEquals(settingsTask, pollUntil(5_000) { shell.topTaskId(displayId).takeIf { it == settingsTask } })
        assertTrue(shell.topTaskId(Display.DEFAULT_DISPLAY) != settingsTask)

        finishAndAwait()
        assertEquals(priorAudio, shell.getAudioMode(SETTINGS))
    }

    /**
     * Only see dumpsys power without changing any global settings: temporarily turn off "Insert USB Always on" to wait for the actual screen-off timeout.
     * If it has been a long time since the last user operation, the home screen will be turned off and locked immediately (actually tested), which is unacceptable when unattended.
     * When the lock is disabled by the system (such as background restrictions) dumpsys is marked with DISABLED, which is excluded here.
     */
    @Test
    fun keepsScreenOnDuringTask() {
        startWithSettingsOpen()
        val line = mikaScreenLock()
        assertNotNull("Mika holds no screen wake lock while running", line)
        // Some systems add the lock object number before the type (mLock:<id>), and only recognize the type word
        // Only keep the screen on, allow the system to dim, do not lock in full brightness
        assertTrue(line!!, "SCREEN_DIM_WAKE_LOCK" in line)
        assertFalse(line, "DISABLED" in line)
        val summary = sh("dumpsys power").lines().map { it.trim() }.first { it.startsWith("mWakeLockSummary=") }
        // The summary is a bitmask (0x..), AOSP of WAKE_LOCK_SCREEN_DIM = 1 shl 2; partial version printed as text
        val bits = Regex("0x([0-9a-fA-F]+)").find(summary)?.groupValues?.get(1)?.toInt(16)
        assertTrue(summary, if (bits != null) bits and (1 shl 2) != 0 else "SCREEN_DIM" in summary)

        finishAndAwait()
        val released = pollUntil(3_000) { if (mikaScreenLock() == null) true else null }
        assertTrue("screen wake lock still held after the task: ${mikaScreenLock()}", released == true)
    }

    /** The preparation before the first step (opening the model, reading knowledge, choosing a route) is also considered as running: the screen lock is already on before the model is opened. */
    @Test
    fun keepsScreenOnWhilePreparing() {
        val opening = java.util.concurrent.CountDownLatch(1)
        testTasks.modelFactory = { _, _ -> opening.await(); model }
        start("测试任务")
        val held = pollUntil(5_000) { mikaScreenLock() }
        opening.countDown()
        assertNotNull("Mika holds no screen wake lock while preparing", held)
        assertEquals(1, model.awaitCall().number)
        finishAndAwait()
    }

    /**
     * Stop: The interface is stopped on the spot, and then a paragraph of explanation is added as the answer of this round (the ending is still cancelled). Please write lightweight models and do not provide tools;
     * When there is an error in the lightweight model, change to the main model. If the main model cannot be written, just press the record and spell it directly.
     */
    @Test
    fun stopLeavesASummaryAsTheAnswer() {
        val asked = AtomicInteger()
        val gate = java.util.concurrent.CountDownLatch(1)
        testTasks.lightModelFactory = { _, _ ->
            object : ChatModel {
                override val capabilities = Capabilities(toolCalls = false, vision = false, contextTokens = 8_000, reasoning = false)
                override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
                    // The question and answer about the intention of starting the game "requires operation". For other lightweight calls, the only way to explain it is to write it this time.
                    if (system == INTENT) return ModelReply(listOf(Part.Text("ACT")), StopReason.EndTurn, null)
                    if (system != SUMMARY) throw IllegalStateException("not for this test")
                    assertTrue(tools.isEmpty())
                    asked.incrementAndGet()
                    // Don’t finish writing yet: you can see “organizing”
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { gate.await(10, java.util.concurrent.TimeUnit.SECONDS) }
                    return ModelReply(listOf(Part.Text("停止前打开了设置,还没看任何页面。")), StopReason.EndTurn, null)
                }
            }
        }
        startWithSettingsOpen()
        val conversation = DeviceTaskState.conversationId.value!!
        TaskService.cancel(context)
        assertEquals(TaskState.Cancelled, awaitState { !it.running() })
        val runId = pollUntil(5_000) { DeviceTaskState.endedRunIds.value[conversation] }!!
        assertTrue(runId in pollUntil(5_000) { DeviceTaskState.summarizing.value.takeIf { runId in it } }.orEmpty())
        val store = com.hmx.assistant.chat.ConversationStore.shared(context)
        // Write down "cancelled" first, stop waiting for explanation
        val placeholder = pollUntil(5_000) { store.turns(conversation).lastOrNull { it.runId == runId } }!!
        assertEquals("cancelled" to "已取消", placeholder.status to placeholder.outcome)
        gate.countDown()
        val turn = pollUntil(15_000) { store.turns(conversation).lastOrNull { it.runId == runId && it.outcome != "已取消" } }!!
        assertEquals("停止前打开了设置,还没看任何页面。", turn.outcome)
        assertEquals("cancelled", turn.status)
        assertEquals(1, asked.get())
        assertNotNull(pollUntil(5_000) { DeviceTaskState.summarizing.value.takeIf { runId !in it } })
        pollUntil(10_000) { DeviceTaskState.busy.value.takeIf { !it } }

        // The lightweight model is wrong and the main model is in vain: press the record to spell it directly
        testTasks.lightModelFactory = { _, _ ->
            object : ChatModel {
                override val capabilities = Capabilities(toolCalls = false, vision = false, contextTokens = 8_000, reasoning = false)
                override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
                    if (system == INTENT) ModelReply(listOf(Part.Text("ACT")), StopReason.EndTurn, null) else throw IllegalStateException("down")
            }
        }
        startWithSettingsOpen()
        val second = DeviceTaskState.conversationId.value!!
        val secondRun = pollUntil(5_000) { DeviceTaskState.run(second)?.runId?.value }!!
        TaskService.cancel(context)
        assertEquals(TaskState.Cancelled, awaitState { !it.running() })
        val plain = pollUntil(20_000) { store.turns(second).lastOrNull { it.runId == secondRun && it.outcome != "已取消" } }!!
        assertTrue(plain.outcome, plain.outcome.startsWith("已经停下,停止前做了这些:"))
        assertEquals(1, model.summaryRequests.get())
    }

    // It must not be enabled when unattended: it will send KEYCODE_SLEEP to turn off the screen and lock the phone. Only people can enter the password to unlock.
    // Only manually remove @Ignore and run when the user is present and ready to unlock.
    @Ignore("needs user to unlock: pressing power locks the phone and only a person can unlock it")
    @Test
    fun lockPausesAndUnlockResumes() {
        startWithSettingsOpen()
        sh("input keyevent KEYCODE_SLEEP")
        model.feed("phone_back")
        assertEquals(TaskState.Held(TaskGate.LOCKED), awaitState { it == TaskState.Held(TaskGate.LOCKED) })
        // Unlocked by someone; it should continue automatically after unlocking, no need to click continue
        val resumed = pollUntil(120_000) { DeviceTaskState.state.value.takeIf { it is TaskState.Running } }
        assertNotNull(resumed)
        assertEquals(3, model.awaitCall().number)
        finishAndAwait()
    }

    @Test
    fun scheduledTaskFailsAndNotifiesWhenUnlockIsNotAllowed() {
        val access = (context.applicationContext as MaxApp).deviceAccess
        val wasEnabled = access.settings.config.value.enabled
        val power = context.getSystemService(PowerManager::class.java)
        val notifications = context.getSystemService(NotificationManager::class.java)
        val before = notifications.activeNotifications.map { it.key }.toSet()
        val conversation = "test-scheduled-unlock-${System.nanoTime()}"
        access.settings.setEnabled(false)
        try {
            TaskService.startTrigger(context, "测试定时任务", conversation, conversation, null)
            assertEquals(1, model.awaitCall().number)
            sh("input keyevent KEYCODE_SLEEP")
            assertNotNull("screen did not turn off", pollUntil(5_000) { true.takeIf { !power.isInteractive } })

            model.feed("phone_launch_app", """{"package":"$SETTINGS"}""")
            val end = awaitState { it is TaskState.Failed } as TaskState.Failed
            val expected = context.getString(com.hmx.assistant.R.string.trigger_unlock_failed) + " [disabled]"
            assertEquals(expected, end.reason)
            assertEquals(FailKind.Environment, end.kind)

            val posted = pollUntil(5_000) {
                notifications.activeNotifications.firstOrNull {
                    it.key !in before && it.notification.channelId == TaskService.CHANNEL_RESULT &&
                        it.notification.extras.getCharSequence(Notification.EXTRA_TEXT) == expected
                }
            }
            assertNotNull("missing scheduled-task failure notification", posted)
        } finally {
            access.settings.setEnabled(wasEnabled)
            sh("input keyevent KEYCODE_WAKEUP")
        }
    }

    @Test
    fun scheduledPartialOutcomeKeepsOneShotPlan() {
        val id = "test-partial-trigger-${System.nanoTime()}"
        val plan = TriggerDefinition(id, "thread-$id", "执行部分结果测试", System.currentTimeMillis() + 86_400_000)
        val judge = object : ChatModel {
            override val capabilities = Capabilities(toolCalls = false, vision = false, contextTokens = 8_000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
                ModelReply(listOf(Part.Text("""{"outcome":"partial","reason":"只完成了一部分"}""")), StopReason.EndTurn, null)
        }
        started++
        testTasks.lightModelFactory = { _, _ -> judge }
        val flags = FeatureFlags.get(context)
        val oldQuit = flags.quitRequested()
        flags.setQuitRequested(false)
        try {
            TriggerRuntime.schedule(context, plan)
            TriggerRuntime.runNow(context, id)
            assertEquals(1, model.awaitCall().number)
            model.answer("已完成一部分")

            val key = pollUntil(5_000) {
                TriggerRuntime.snapshot(context).windows.firstOrNull { it.triggerId == id }?.key
            } ?: error("trigger window was not created")
            val failed = pollUntil(20_000) {
                TriggerRuntime.snapshot(context).windows.firstOrNull { it.key == key }?.state
                    ?.takeIf { it == TriggerWindowState.Failed }
            }
            assertEquals(TriggerWindowState.Failed, failed)
            assertNotNull(TriggerRuntime.list(context).singleOrNull { it.id == id })
        } finally {
            TriggerRuntime.remove(context, id)
            testTasks.lightModelFactory = TaskEnvironment.defaultLightModelFactory
            flags.setQuitRequested(oldQuit)
        }
    }

    @Test
    fun uiTaskStillWaitsForManualUnlock() {
        val power = context.getSystemService(PowerManager::class.java)
        try {
            start("测试普通任务")
            assertEquals(1, model.awaitCall().number)
            sh("input keyevent KEYCODE_SLEEP")
            assertNotNull("screen did not turn off", pollUntil(5_000) { true.takeIf { !power.isInteractive } })

            model.feed("phone_launch_app", """{"package":"$SETTINGS"}""")
            assertEquals(TaskState.Held(TaskGate.LOCKED), awaitState { it == TaskState.Held(TaskGate.LOCKED) })
            Thread.sleep(1_500)
            assertEquals("ordinary task attempted unattended unlock", TaskState.Held(TaskGate.LOCKED), DeviceTaskState.state.value)
        } finally {
            sh("input keyevent KEYCODE_WAKEUP")
        }
    }

    private companion object {
        const val MAX_TASKS = 4
        val INTENT by lazy { com.hmx.assistant.core.prompt.Prompts.role("intent_gate") }
        val SUMMARY by lazy { com.hmx.assistant.core.prompt.Prompts.role("stop_summary") }
        val TITLE by lazy { com.hmx.assistant.core.prompt.Prompts.role("conversation_title") }
    }
}
