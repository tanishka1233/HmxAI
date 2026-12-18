package com.hmx.assistant.task

import com.hmx.assistant.cap.sandbox.SandboxDirs
import android.util.Log
import com.hmx.assistant.MaxApp
import com.hmx.assistant.i18n.AppLanguage
import com.hmx.assistant.core.agent.AgentPlan
import com.hmx.assistant.core.agent.AgentPrompts
import com.hmx.assistant.core.agent.AgentTaskRequest
import com.hmx.assistant.core.agent.AssistantMode
import com.hmx.assistant.core.agent.BuiltInAgentIds
import com.hmx.assistant.core.agent.BuiltInAgents
import com.hmx.assistant.core.agent.SystemPrompt
import com.hmx.assistant.core.prompt.PersonaPrompt
import com.hmx.assistant.core.run.record.Redactor
import com.hmx.assistant.core.learn.memory.UserUtterances
import com.hmx.assistant.core.agent.Turn
import com.hmx.assistant.core.run.RunId
import com.hmx.assistant.core.run.RunProfile
import com.hmx.assistant.core.run.RunSpec
import com.hmx.assistant.core.run.RunOrigin
import com.hmx.assistant.core.learn.knowledge.KnowledgeStore
import com.hmx.assistant.core.learn.knowledge.GuideCatalog
import com.hmx.assistant.core.run.record.RunSink
import com.hmx.assistant.record.RunStore
import com.hmx.assistant.settings.FeatureFlags
import kotlinx.coroutines.CancellationException
import androidx.webkit.WebViewCompat
import com.hmx.assistant.cap.web.LazyWebPort
import com.hmx.assistant.cap.web.WebStack
import com.hmx.assistant.cap.web.KeptOrigin
import com.hmx.assistant.cap.web.WebTab
import com.hmx.assistant.browser.PageLoans
import com.hmx.assistant.browser.UserBrowser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.hmx.assistant.core.assembly.legacyNames
import com.hmx.assistant.core.cap.web.WEB
import com.hmx.assistant.task.TaskRun.Companion.WEB_FRAME_MS
import com.hmx.assistant.task.TaskRun.Companion.TAG

// Running assembly: model, running records, memory and knowledge, web pages, prompt words
internal suspend fun TaskRun.assembleModels(snapshot: TaskModelSnapshot): RunModels? {
    val model = snapshot.main ?: return null
    // The user asked a page on the browser page: Which page is lent to this task as the current web page label (see PageLoans); it can only be borrowed when the page is still open when running.
    val pageLoan = if (provenance.origin == RunOrigin.Ui) withContext(Dispatchers.Main) { UserBrowser.existing()?.claim(conversationId, key) } else null
    val light = snapshot.light
    val decision = env.decisionModel(service)
    // Splitting the same model into two instances is not cheaper or faster; disabling it for bulk/finishing tools will only increase rerouting and step-by-step operations.
    // This only skips the step-by-step division of labor, and lightweight roles can still be used for auxiliary calls such as intention judgment, titles, and closings.
    val routedLight = light?.takeIf { snapshot.routeLightSeparately }
    val vision = snapshot.vision
    val visionFallbacks = snapshot.visionFallbacks
    val lightFallbacks = snapshot.lightFallbacks

    val (knowledge, skills) = withContext(Dispatchers.IO) {
        // The user's additions to a App/ site are placed in private directories personal/apps, personal/sites
        val userNotes = KnowledgeStore.loadNotes(File(service.filesDir, "personal"))
        // Self-taught App The tool name written before the name change in the knowledge was replaced with the current one
        val learnedNotes = legacyNames().let { legacy -> memoryRuntime.appKnowledge().notes().mapValues { it.value.copy(text = legacy.rewrite(it.value.text)) } }
        KnowledgeStore(KnowledgeStore.loadBundled(), userNotes, learnedNotes) to GuideCatalog.loadBundled()
    }
    return RunModels(model, pageLoan, light, decision, routedLight, vision, visionFallbacks, lightFallbacks,
        snapshot.mainFallbacks, snapshot.mainProviderIds, knowledge, skills)
}

internal suspend fun TaskRun.assembleRecord(a: RunAssembly): RunRecord {
    var record by a::record
    var runStore by a::runStore
    val resources = a.resources
    val traces = a.traces
    val traceTicket = a.traceTicket
    // If the record cannot be opened, it will not be recorded and the task will continue to run.
    val sink: RunSink = withContext(Dispatchers.IO) {
        runCatching {
            val runs = RunStore(service).also { runStore = it }
            runs.open(goal).also { opened ->
                record = opened
                runState._runId.value = opened.runId
                service.rememberRecord(this@assembleRecord, opened.runId)
                mcpExternalId?.let { ext ->
                    (service.application as? com.hmx.assistant.MaxApp)?.remoteTasks?.rememberRun(ext, opened.runId)
                }
            }
        }.onFailure { Log.w(TAG, "run record unavailable, running without it", it) }.getOrNull()
    } ?: RunSink.NONE
    val trace = record?.takeIf { traceTicket != null }?.let { run ->
        resources.acquire(Dispatchers.IO, traces.store::finish) { traces.start(traceTicket, run.runId) }
    }
    return RunRecord(sink, trace)
}

internal suspend fun TaskRun.assembleMemory(m: RunModels, ph: RunPhone): RunMemory {
    val skills = m.skills
    val phoneScreen = ph.phoneScreen
    // What is installed? App: Read each task once. If you can’t read it, just ignore it; use it for reference.
    val apps = try { phoneScreen.listApps() } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
    val speed = FeatureFlags.get(service).speedFlags()
    // Memory and personal skills: the same copy in the process; no memory is given when the master switch is turned off (no retrieval, no injection, no extraction, no memory tool)
    val switches = memoryRuntime.settings().switches.value.let { sw ->
        sw.copy(learnSkills = env.evalHooks.learnSkills ?: sw.learnSkills, autoRemember = env.evalHooks.rememberMemory ?: sw.autoRemember)
    }
    val memory = if (switches.useMemory) withContext(Dispatchers.IO) { memoryRuntime.store() } else null
    val taskMemory = if (switches.taskMemoryEnabled) withContext(Dispatchers.IO) { memoryRuntime.taskMemory() } else null
    val profileSnapshot = if (switches.useMemory) withContext(Dispatchers.IO) {
        runCatching { memoryRuntime.profile().snapshot() }.onFailure { Log.w(TAG, "profile unavailable", it) }.getOrDefault(emptyList())
    } else emptyList()
    // What the user said this time: memorized quotations and quotations of skills written according to user requirements are all checked accordingly (only in memory, the task starts to be cleared)
    val utterances = UserUtterances()
    // Personal skills accumulated before the name change: the old tool names inside are replaced with the current ones when loading
    // Plug-in skills take a snapshot at the beginning of the task: starting and stopping the plug-in midway through the task will not take effect until the next task.
    val catalog = GuideCatalog.withPersonal(
        skills, memoryRuntime.skills(), legacyNames()::rewrite,
        plugins = (service.application as MaxApp).plugins.skillsSnapshot(),
    )
    return RunMemory(apps, speed, switches, memory, taskMemory, profileSnapshot, utterances, catalog)
}

internal suspend fun TaskRun.assembleWeb(a: RunAssembly, ph: RunPhone): LazyWebPort? {
    var webStack by a::webStack
    var dispatcher by a::dispatcher
    val resources = a.resources
    val side = a.side
    val metrics = ph.metrics
    // Built-in browser: Each task has its own background web page display, tag pool and script engine, which are built when the URL is opened for the first time (not built for tasks that only use mobile phones);
    // The web tool is not provided when there is no WebView in the system.
    val webInstalled = runCatching { WebViewCompat.getCurrentWebViewPackage(service) != null }.getOrDefault(false)
    val web = if (!webInstalled) null else LazyWebPort {
        val stack = resources.acquire(Dispatchers.Main, WebStack::close) { WebStack.create(
                service, key, metrics.widthPixels, metrics.heightPixels, metrics.densityDpi,
                // Download and upload the workspace parsed by the current task: just the folder in the App private directory, which does not require the sandbox to be installed.
                workspace = SandboxDirs(service).let { d -> WebStack.Workspace(d.workspace(workspaceKey), d.gate, d.tree) },
            ) }
        webStack = stack
        // The page marked by the model with web_keep_open will be left in the background when the task is over, and will be recorded under the name of this round (the bottom of the round will be displayed in the dialogue, and a sentence will be added if it is turned off)
        stack.keepOrigin = { KeptOrigin(conversationId, runState._runId.value, goal) }
        side.launch {
            // In the web interface, picture-in-picture displays the screen displayed on the web page; when changing the interface, first clear the previous screen; how to display it, see WebPreview
            var last: String? = null
            while (true) {
                delay(WEB_FRAME_MS)
                val surface = dispatcher?.surface
                if (surface == WEB) runState._phoneFrames.value = null
                if (surface != last) {
                    runState._frames.value = null
                    last = surface
                }
                // When the current label is the borrowed page, it will be right in front of the user, and the screen will not be displayed as in the takeover.
                val show = WebPreview.of(onWeb = surface == WEB, hasTab = stack.hasVisibleTab, handedOver = stack.handedOver || stack.onBorrowedTab)
                when (show) {
                    WebPreview.Frames -> withContext(Dispatchers.IO) { stack.host.latestFrame() }?.let { runState._frames.value = it }
                    WebPreview.Hidden, WebPreview.NoPage -> runState._frames.value = null
                    WebPreview.Off -> Unit
                }
                runState._webOpen.value = show.open
            }
        }
        stack.screen
    }
    return web
}

internal suspend fun TaskRun.lendPage(a: RunAssembly, m: RunModels, ph: RunPhone, web: LazyWebPort?) {
    var webStack by a::webStack
    var dispatcher by a::dispatcher
    val pageLoan = m.pageLoan
    val phoneScreen = ph.phoneScreen
    // Borrowed page: Create a web page at the beginning and borrow it as the current label; it will be paused when the user touches it (it does not count when operating on the mobile phone screen at the moment)
    if (pageLoan != null && web != null && web.prepare()) webStack?.let { stack ->
        withContext(Dispatchers.Main) {
            stack.borrowedTouches = { pageLoan.touches }
            UserBrowser.existing()?.loans?.bind(pageLoan, object : PageLoans.Borrower<WebTab> {
                override fun take(tab: WebTab) = stack.borrow(tab)
                override fun giveBack(tab: WebTab) = stack.giveBack(tab)
                override fun swap(prev: WebTab, next: WebTab) = stack.swapBorrowed(prev, next)
                override fun adopt(tab: WebTab) = stack.adopt(tab)
                override fun touched() {
                    if (stack.onBorrowedTab && !(phoneScreen.acquired && dispatcher?.surface != WEB)) phoneRuntime.userOnPage()
                }
            })
        }
    }
}

internal suspend fun TaskRun.assemblePrompt(a: RunAssembly, priorTurns: List<Turn>): RunPrompt {
    val tokenBudget = a.tokenBudget
    // The screen sent by the user in this conversation (saved in the workspace along with the conversation)
    val userScreens = (service.application as MaxApp).userScreens.source(conversationId)
    // The personality is the one selected in the settings, which is the same for all dialogues; the condition check is an internal read-only JSON check, and the personality is not inherited.
    // It will not be included when the model source is changed during the evaluation (same as the backup chain): which personality is selected on this device should not change the evaluation results.
    // Bindings previously saved in the file next to the conversation are no longer read.
    val persona = if (conditionCheck || !FeatureFlags.get(service).persona() ||
        env.modelFactory !== TaskEnvironment.defaultModelFactory) null
    else (service.application as MaxApp).personas.active()
    // The title is the assistant's self-proclaimed name (default MAX): it is used in identity sentences and fixed heads at the personality level.
    val assistant = PersonaPrompt.nickname(persona?.nickname)
    // Personality is spelled after identity, principles, and general rules; use the same copy for subtasks and main tasks.
    // When the options are all default and the text is empty, there are no layers to build.
    val personaLayer = persona?.let { PersonaPrompt.layer(it.name, it.prompt, it.style, assistant) }
    val appLang = AppLanguage.current(service)
    val promptWithPersona = SystemPrompt.withPersona(SystemPrompt.identity(assistant), personaLayer)
    val languagePrompt = SystemPrompt.withLanguage(promptWithPersona, appLang.tag)
    // Freeze mode/agent at task start (from TaskModelSnapshot); inject only when a non-default mode or specialist is selected.
    val frozenMode = modelSnapshot?.mode ?: AssistantMode.Chat
    val frozenAgentId = modelSnapshot?.agentId
    val runtime = (service.application as? MaxApp)?.agentRuntime
    val selectedAgent = frozenAgentId?.let { id ->
        val def = runtime?.definition(id) ?: BuiltInAgents.all.firstOrNull { it.id == id }
        def?.takeIf { it.supports(frozenMode) && (runtime == null || runtime.isInstalled(it)) }
    }
    val automaticAgent = if (frozenAgentId == null && !conditionCheck && runtime != null &&
        conversationId.isNotBlank() && goal.isNotBlank()) {
        val plan = runCatching {
            runtime.manager.plan(
                AgentTaskRequest(conversationId, goal, frozenMode, allowAutomaticDelegation = true)
            )
        }.getOrNull()
        (plan as? AgentPlan.Selected)?.definition?.takeIf { it.id != BuiltInAgentIds.ASSISTANT }
    } else null
    val basePrompt = AgentPrompts.inject(languagePrompt, frozenMode, selectedAgent ?: automaticAgent)
    // Personality was used in this round: the personality layer was spelled out, or just the title was changed; if neither was done, it will not be remembered.
    val personaLabel = if (persona != null && (personaLayer != null || assistant != PersonaPrompt.DEFAULT_NICKNAME)) {
        Redactor.text("${persona.name} · v${persona.revision}")
    } else null
    val stepLimit = if (conditionCheck) null else FeatureFlags.get(service).taskStepLimit()
    val profile = if (conditionCheck) RunProfile.ConditionCheck else RunProfile.Chat
    val runSpec = profile.applyTo(RunSpec(RunId(key), goal, conversationId,
        priorTurns,
        provenance,
        stepBudget = stepLimit, tokenBudget = tokenBudget, preauthorizedCallNumber = preauthorizedCallNumber))
    return RunPrompt(userScreens, basePrompt, personaLabel, runSpec)
}
