package com.hmx.assistant.task

import android.os.Build
import android.util.Log
import android.view.Display
import com.hmx.assistant.MaxApp
import com.hmx.assistant.cap.web.LazyWebPort
import com.hmx.assistant.cap.web.WebHandover
import com.hmx.assistant.cap.web.WebSites
import com.hmx.assistant.core.action.OutwardPacing
import com.hmx.assistant.core.agent.AgentLoop
import com.hmx.assistant.core.agent.ModelRouter
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.core.agent.Turn
import com.hmx.assistant.core.cap.web.WEB
import com.hmx.assistant.core.learn.knowledge.ChannelFacts
import com.hmx.assistant.core.run.record.RunEvent
import com.hmx.assistant.core.learn.replay.RouteMatcher
import com.hmx.assistant.core.run.RunInput
import com.hmx.assistant.core.run.RunOrigin
import com.hmx.assistant.core.tool.HandBack
import com.hmx.assistant.settings.FeatureFlags
import com.hmx.assistant.takeover.HandoverActivity
import com.hmx.assistant.takeover.HandoverActivityCounter
import com.hmx.assistant.takeover.Takeover
import com.hmx.assistant.takeover.TakeoverPort
import com.hmx.assistant.takeover.stoppedAt
import com.hmx.assistant.task.TaskRun.Companion.TAG
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Run assembly:Agent Loops and takeovers
internal suspend fun TaskRun.assembleAgent(a: RunAssembly, m: RunModels, ph: RunPhone, taskGate: TaskGate, mem: RunMemory, rec: RunRecord, pr: RunPrompt, web: LazyWebPort?, t: RunTools, priorTurns: List<Turn>): AgentLoop {
    var runStore by a::runStore
    var dispatcher by a::dispatcher
    var mcpEvents by a::mcpEvents
    var liveFeed by a::liveFeed
    val model = m.model
    val light = m.light
    val decision = m.decision
    val routedLight = m.routedLight
    val lightFallbacks = m.lightFallbacks
    val knowledge = m.knowledge
    val phoneScreen = ph.phoneScreen
    val apps = mem.apps
    val speed = mem.speed
    val switches = mem.switches
    val memory = mem.memory
    val profileSnapshot = mem.profileSnapshot
    val utterances = mem.utterances
    val catalog = mem.catalog
    val sink = rec.sink
    val trace = rec.trace
    val userScreens = pr.userScreens
    val basePrompt = pr.basePrompt
    val personaLabel = pr.personaLabel
    val runSpec = pr.runSpec
    val runApproval = t.runApproval
    val promptHook = t.promptHook
    val tools = t.tools
    // The period when active abilities are saved from notifications and qualified to be brought into tasks: only tasks initiated by the user on the mobile phone are given (no time, channel, computer handed in, nor condition checks and subtasks);
    // Don't touch it when the active ability is not activated (even the object is not built)
    val observed = if (provenance.origin == RunOrigin.Ui && !conditionCheck && FeatureFlags.get(service).proactive()) {
        try {
            (service.application as MaxApp).proactive.observedForTasks()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "could not read what was gathered from notifications: ${e.javaClass.simpleName}")
            null
        }
    } else null

    // The main model and backup service provider are all from the snapshot taken at the start of the process; changing the settings during operation will only affect the next task.
    val chainModels = m.mainFallbacks
    val chainProviderIds = m.mainProviderIds
    val agent = AgentLoop(
        model, tools,
        basePrompt,
        promptTransform = { promptHook.transform(it) },
        // If the assistant is disconnected or moved, it will only be checked when a mobile phone is used in this step.
        gate = { w ->
            if (phoneScreen.acquired && dispatcher?.surface != WEB) phone?.screen?.let { phoneRuntime.awaitUserPick(it, taskGate, w) }
            // A lock screen cycle occurs during the level: the action prepared on the old screen is invalidated, and the execution entry is replaced with a description of the result and fed back to the model.
            if (taskGate.pass({ phoneScreen.acquired && dispatcher?.surface != WEB }, w))
                throw com.hmx.assistant.core.safety.gate.ScreenRecoveryRequired()
        }, knowledge = knowledge, screenMaps = memoryRuntime.screenMaps(), sink = sink, trace = trace, installedApps = { apps },
        // Facts used to select channels: Which App are installed, which websites have been logged into MAX, and whether there is a built-in browser
        channelFacts = {
            val registry = WebSites.registry(service)
            ChannelFacts(
                installed = apps.map { it.first }.toSet(),
                loggedInSites = withContext(Dispatchers.IO) { registry.list().filter { it.loggedInByUser }.map { it.host }.toSet() },
                webAvailable = web != null,
                challengedSites = withContext(Dispatchers.IO) { registry.challengedSites() },
            )
        },
        maxSteps = env.evalHooks.maxSteps ?: runSpec.stepBudget ?: AgentLoop.UNLIMITED_STEPS,
        reviewFinalAnswer = false,
        inputTimeoutMs = TaskService.INPUT_TIMEOUT_MS,
        // Inquiry / Autonomy: When inquiring, you only have to ask first to spend money (there is a confirmation level and request_confirmation); when you are autonomous, you don’t even ask about payment.
        // Ask when starting work, change to independent in the middle, and no longer ask from the next step; ask autonomously when starting, change to asking and leave it to the next task
        confirmations = runApproval.gate(),
        approvals = runApproval,
        autonomous = runApproval.startedAutonomous,
        observed = observed,
        deskNote = brief,
        confirmTimeoutMs = TaskService.CONFIRM_TIMEOUT_MS,
        selfPackage = service.packageName,
        flags = speed,
        // It only takes effect when lightSteps is opened, the lightweight model adjustment tool is not the same configuration or the same model group as the main model.
        modelFallbacks = chainModels, modelChainProviderIds = chainProviderIds,
        router = routedLight?.let { ModelRouter(model, it, fallbacks = lightFallbacks) },
        intentJudge = if (provenance.origin == RunOrigin.Ui) light ?: model else null,
        intentDecision = if (provenance.origin == RunOrigin.Ui) decision else null,
        // Route selection is an auxiliary judgment: use a lightweight model, not a main model
        routes = if (speed.replay) RouteMatcher(light ?: model, routeStore, knowledge, decision) { detail ->
            sink.event(RunEvent.State(System.currentTimeMillis(), "jev_route", detail))
        } else null,
        skills = catalog,
        memory = memory,
        // Product default: inject the whole (budget-capped) memory whenever it fits, so recall does not depend on the
        // user's exact wording; only large memories fall back to relevance search. "Full memory" forces full even then.
        memoryMode = if (switches.fullMemory) com.hmx.assistant.core.learn.memory.MemoryContext.Mode.Full
            else com.hmx.assistant.core.learn.memory.MemoryContext.Mode.Auto,
        interaction = service.interaction(conversationId, channelPeer),
        profileSnapshot = profileSnapshot,
        streamReplies = true,
        stages = chipStages.takeIf { Build.VERSION.SDK_INT >= 36 && provenance.origin == RunOrigin.Ui },
        userScreens = userScreens,
        // Contacting and submitting to others continuously on the same website, App: a random period of time between the two times
        outwardPacing = OutwardPacing.human(),
        personaLabel = personaLabel,
    )
    loop = agent
    liveFeed = agent.events.subscribe(liveEvents)
    mcpExternalId?.let { mcpEvents = (service.application as MaxApp).remoteTasks.attach(it, agent.events) }
    kit = LearnKit(switches, memory, utterances, tools, agent, catalog, knowledge, model, light, runStore, agent.flags.replay, priorTurns)
    return agent
}

internal suspend fun TaskRun.assembleTakeover(a: RunAssembly, agent: AgentLoop, ph: RunPhone, t: RunTools) {
    var webStack by a::webStack
    val side = a.side
    val tools = t.tools
    suspend fun <T> io(fallback: T, call: () -> T): T =
        withContext(Dispatchers.IO) { runCatching(call).getOrDefault(fallback) }
    // Only subscribe to the accessibility events of the home screen during the takeover period: no one subscribes to them normally, and the service does not copy the events.
    var counter: HandoverActivityCounter? = null
    var counting: Job? = null
    val handover = Takeover(object : TakeoverPort {
        override suspend fun agentTopTask() = phone?.let { p -> p.display.current?.let { d -> io(-1) { p.shell.topTaskId(d.displayId) } } } ?: -1
        override suspend fun targetTask() = phone?.screen?.target?.value?.taskId ?: -1
        override fun targetPackage() = phone?.screen?.target?.value?.packageName
        override suspend fun packageOf(taskId: Int) = phone?.let { p -> io(null) { p.shell.packageOfTask(taskId) } }
        override suspend fun displayOf(taskId: Int) = phone?.let { p -> io(-1) { p.shell.displayOfTask(taskId) } } ?: -1
        override suspend fun moveToMain(taskId: Int) = moveTask(taskId, Display.DEFAULT_DISPLAY)
        override suspend fun moveBack(taskId: Int) = moveBackToAgent(taskId)
        override suspend fun restoreTarget() = moveBackTarget(ph, fromMainOnly = true)
        override fun setSound(packageName: String, on: Boolean) {
            val p = phone ?: return
            // If the object App is handed over, it will be counted according to the object's share; otherwise, it will be counted according to the original share.
            val user = p.screen.target.value?.takeIf { it.packageName == packageName }?.let { phoneRuntime.copyUser(it.userId) }
            if (on) {
                if (!p.audio.release(packageName, user)) Log.w(TAG, "could not restore sound of $packageName for takeover")
            } else {
                p.audio.opened(packageName, user)
            }
        }
        override fun unmute(packageName: String) {
            val p = phone ?: return
            val user = p.screen.target.value?.takeIf { it.packageName == packageName }?.let { phoneRuntime.copyUser(it.userId) }
            if (!p.audio.unmute(packageName, user)) Log.w(TAG, "could not restore sound of $packageName from pip takeover")
        }
        override fun muteAgain(packageName: String) {
            val p = phone ?: return
            val user = p.screen.target.value?.takeIf { it.packageName == packageName }?.let { phoneRuntime.copyUser(it.userId) }
            if (!p.audio.muteAgain(packageName, user)) Log.w(TAG, "could not mute again $packageName from pip takeover")
        }
        override fun watchInput(packageName: String) {
            counting?.cancel()
            val c = HandoverActivityCounter(packageName).also { counter = it }
            // Subscribe now: The first action that happens next cannot be missed
            val a11y = phone?.a11y ?: return
            counting = side.launch(start = CoroutineStart.UNDISPATCHED) {
                a11y.eventsFor(Display.DEFAULT_DISPLAY).collect { e ->
                    c.onEvent(Display.DEFAULT_DISPLAY, e.packageName, e.eventType, e.className, e.eventTime, e.windowId to e.source?.hashCode())
                }
            }
        }
        override suspend fun handoverActivity(): HandoverActivity? {
            val c = counter ?: return null
            val pm = service.packageManager
            val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(c.packageName, 0)).toString() }.getOrNull()
            return HandoverActivity(c.inputCount, stoppedAt(phone?.a11y?.let { phoneRuntime.mainWindowTitle(it, c.packageName) }, label, c.lastActivity))
        }
        override fun stopWatching() {
            counting?.cancel()
            counting = null
            counter = null
        }
        override suspend fun resume(result: HandBack) { inbox.send(RunInput.HandBack(result)) }
        override fun cancel() { inbox.cancel() }

        // Web interface: take the current tab (the same page) to the takeover interface of the home screen; the mobile interface returns to null to move tasks
        override suspend fun showWeb(reason: String, key: Int): Boolean? {
            // If you have not opened the web page, you will not be on the web interface.
            val w = webStack ?: return null
            if (tools.surface != WEB) return null
            val message = takeoverMessage(runState._state.value)
            return withContext(Dispatchers.Main) {
                w.showForTakeover(reason, message, key, WebHandover.taskActions(service, key, this@assembleTakeover.key)) { takeover?.waitKey }
            }
        }

        override fun webBusy() = WebHandover.loginOpen

        override suspend fun returnWeb(loggedIn: Boolean): HandoverActivity? =
            webStack?.let { w -> withContext(Dispatchers.Main) { w.returnFromTakeover(loggedIn) } }
    }, side, queue = service.takeoverQueue, remind = { service.refreshNotifications(this@assembleTakeover) })
    takeover = handover
    handoverRef = handover

    side.launch {
        agent.state.collect {
            if (it == TaskState.Idle) return@collect
            if (it is TaskState.Running && it.preview != null && (gate?.movedAwayPending == true || gate?.userOnPagePending == true || manualControl.state.value != com.hmx.assistant.core.run.ManualControl.State.Automatic)) return@collect
            val previous = runState._state.value as? TaskState.Running
            if (it is TaskState.Running && previous != null && previous.preview != it.preview &&
                previous.copy(preview = it.preview) == it) {
                // Text increments only refresh the chat; notifications, takeovers, and device wakeups do not need to be rerun every token.
                synchronized(runState.publishLock) { if (!runState.ended) runState.setState(it) }
                return@collect
            }
            handover.onState(it)
            publish(it)
            env.evalHooks.answerFor(it)?.let { answer -> agent.answerInput(answer) }
            env.evalHooks.decisionFor(it)?.let { approved -> agent.answerConfirmation(approved) }
        }
    }
    // When the acceptance of other tasks enters and exits the queue, the acceptance notification of this task must be changed accordingly (it will be queued to the front, or there will be one more at the end)
    side.launch { service.takeoverQueue.changes.collect { service.refreshNotifications(this@assembleTakeover) } }
    side.launch {
        combine(handover.stage, handover.problem) { stage, _ -> stage }.collect {
            runState._takeoverStage.value = it
            service.refreshNotifications(this@assembleTakeover)
        }
    }
}
