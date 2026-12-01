package com.hmx.assistant.task

import com.hmx.assistant.R
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.core.screen.uistate.IdleScroll
import com.hmx.assistant.core.cap.web.PagePacing
import com.hmx.assistant.core.screen.uistate.PlacePace
import kotlin.random.Random
import com.hmx.assistant.core.action.OutwardPacing
import com.hmx.assistant.settings.ui.StatusCopy
import com.hmx.assistant.cap.sandbox.GrantedFolderFiles
import com.hmx.assistant.cap.sandbox.SandboxDirs
import com.hmx.assistant.cap.phone.setup.RootShell
import com.hmx.assistant.cap.root.RootCommands
import com.hmx.assistant.MaxApp
import com.hmx.assistant.core.agent.AgentLoop
import com.hmx.assistant.core.run.record.RunEvent
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.core.run.RunOrigin
import com.hmx.assistant.core.run.Attendance
import com.hmx.assistant.core.cap.sandbox.FolderFileImporter
import com.hmx.assistant.core.cap.wechat.explicitWechatOwnerRequest
import com.hmx.assistant.wechat.AndroidWechatOwnerPort
import com.hmx.assistant.core.run.ChildAgentRunner
import com.hmx.assistant.core.screen.vision.VisionService
import com.hmx.assistant.record.RunStore
import com.hmx.assistant.settings.FeatureFlags
import com.hmx.assistant.media.BitmapImageOps
import com.hmx.assistant.cap.web.LazyWebPort
import com.hmx.assistant.cap.web.WebStack
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import com.hmx.assistant.core.assembly.toolDispatcher
import com.hmx.assistant.core.cap.web.WEB

// Run Assembly: Tool Distributor
internal suspend fun TaskRun.assembleTools(a: RunAssembly, m: RunModels, ph: RunPhone, mem: RunMemory, rec: RunRecord, pr: RunPrompt, web: LazyWebPort?): RunTools {
    var smsLogin by a::smsLogin
    var webStack by a::webStack
    var dispatcher by a::dispatcher
    var approval by a::approval
    val resources = a.resources
    val approvalControl = a.approvalControl
    val side = a.side
    val model = m.model
    val vision = m.vision
    val visionFallbacks = m.visionFallbacks
    val appAccess = ph.appAccess
    val metrics = ph.metrics
    val pace = ph.pace
    val accessedPhone = ph.accessedPhone
    val privatePhone = ph.privatePhone
    val speed = mem.speed
    val memory = mem.memory
    val taskMemory = mem.taskMemory
    val utterances = mem.utterances
    val catalog = mem.catalog
    val sink = rec.sink
    val userScreens = pr.userScreens
    val basePrompt = pr.basePrompt
    val personaLabel = pr.personaLabel
    val runSpec = pr.runSpec
    // External MCP server is only accepted in the main task; subtasks/condition checks/evaluations are not accepted to avoid bypassing the approval of the parent task and affecting the reproducibility of the evaluation.
    if (!conditionCheck) {
        // When the connection is returned on the spot and resources: ends (including cancellation, failure, and the connection is stopped halfway), the scope is closed together, and the processes and sandbox leases of stdio server are released accordingly.
        mcpConnections = (service.application as MaxApp).mcpServers.connectionsFor(
            resources,
            com.hmx.assistant.mcp.ConversationMcpResultStore(SandboxDirs(service), workspaceKey),
            workspaceKey.wire,
        )
        // If the connection fails or fails to connect after the total time limit is exceeded, there will only be a prompt on the task card and the task will not be interrupted; the details are in the health status of the settings page.
        mcpConnections?.failures?.takeIf { it.isNotEmpty() }?.let { failures ->
            val store = (service.application as MaxApp).mcpServers
            val names = store.servers.value.associate { it.id to it.name }
            (runState._state.value as? TaskState.Running)?.let {
                publish(it.copy(note = tr(R.string.mcp_servers_run_failed, failures.joinToString(", ") { f -> names[f.first] ?: f.first })))
            }
        }
    }
    // When there is a notification reminder (third-party text) in the conversation, it is the same as the task handed over by the computer: regardless of whether the "autonomous mode" is turned on or not, payment will still be asked first.
    val runApproval = approvalControl.start(alwaysAsk = provenance.origin == RunOrigin.Mcp || noticeTainted).also { approval = it }
    // Plug-in: environment variables, tool specifications, and prompt word hooks share the same script entry
    val pluginRunner = com.hmx.assistant.plugin.PluginScriptRunner(
        envProvider = { com.hmx.assistant.settings.EnvVarStore.get(service).all() })
    val pluginTools = (service.application as MaxApp).plugins.toolSpecs()
    val promptHook = com.hmx.assistant.plugin.PluginPromptHook(
        (service.application as MaxApp).plugins, pluginRunner, { model.name },
        { com.hmx.assistant.settings.EnvVarStore.get(service).all() })
    // The upper limit of the cumulative duration of sandbox commands in a task (Settings › When working, the default is 30 minutes); the main task and the subtasks it dispatches are on the same schedule, and each accumulates independently
    val sandboxBudgetMs = FeatureFlags.get(service).sandboxBudgetMinutes() * 60_000L
    val childRunner = if (provenance.origin == RunOrigin.Ui && web != null) ChildAgentRunner(
        create = { childSpec, childResources ->
            val childWeb = if (childSpec.parallelChild) {
                WebStack.childPort(service, childSpec.id.value, metrics.widthPixels, metrics.heightPixels,
                    metrics.densityDpi, childResources)
            } else web
            val childTools = toolDispatcher(privatePhone, model.capabilities.vision,
                web = childWeb, webPacing = { PagePacing.human() }, webPlacePace = { PlacePace.of(catalog.sitePace(it)) },
                webIdleScroll = { IdleScroll(Random.Default) },
                appPacing = { pace.appPacing() }, appTempo = { pace.of(it).tempo }, appCapped = { pace.capped(it) }, appIdleScroll = { IdleScroll(Random.Default) },
                sandbox = sandbox, workspace = { workspaceKey.wire }, runSpec = childSpec,
                conversationId = conversationId, inlineScreen = speed.inlineScreen,
                sandboxBudgetMs = sandboxBudgetMs,
                adaptiveVision = speed.adaptiveVision)
            childTools.manualControl = manualControl
            AgentLoop(model, childTools, basePrompt, maxSteps = childSpec.stepBudget ?: AgentLoop.UNLIMITED_STEPS,
                // The subtask follows the inquiry/autonomous; it also passes the level when asked, and the step in the subtask that costs money will not be done.
                confirmations = runApproval.gate(), approvals = runApproval, autonomous = runApproval.startedAutonomous,
                promptTransform = { promptHook.transform(it) },
                reviewFinalAnswer = false, flags = speed, outwardPacing = OutwardPacing.human(), personaLabel = personaLabel)
        },
        store = (service.application as MaxApp).childRuns,
        ownerAlive = { job?.isActive == true },
    ).also { children = it } else null
    // Self port: only for mobile phones and users with UI main tasks; subtasks, condition checks, timings, channels, MCP are not available.
    // Status read-only tools always open "Allow MAX to operate their own interface" for users such as operation tools.
    val selfPort = if (provenance.origin == RunOrigin.Ui && !conditionCheck) {
        (service.application as? MaxApp)?.let { app -> com.hmx.assistant.self.AndroidSelfPort(app, conversationId, key) }
    } else null
    val deviceImports = if (provenance.origin == RunOrigin.Ui &&
        provenance.attendance != Attendance.Unattended && !runSpec.readOnly) {
        DeviceWorkspaceImports(SandboxDirs(service), sandbox::freeBytes, DeviceImportStore.get(service),
            resolveWorkspace = { workspaceKey }, conversationIdFor = { conversationId },
            limits = { FeatureFlags.get(service).attachmentLimits() }) // fetch the tier on each import, same as chat attachments
    } else null
    val folders = sandbox.folderFiles as? GrantedFolderFiles
    val tools = toolDispatcher(privatePhone, model.capabilities.vision, catalog, recordFrames = true,
        vision = vision?.let {
            VisionService(it, BitmapImageOps, fallbacks = visionFallbacks, onModelSwitch = { from, to, _ ->
                sink.event(RunEvent.State(System.currentTimeMillis(), "vision_fallback", "${from.name} -> ${to.name}"))
            })
        },
        smsLogin = if (provenance.origin == RunOrigin.Ui && !conditionCheck && !runSpec.readOnly) {
            com.hmx.assistant.cap.phone.sms.AndroidSmsLogin(service, phoneServices.smsLogin, appAccess,
                accessedPhone, privatePhone) { phone?.screen }.also { smsLogin = it }
        } else null,
        phoneCalls = (service.application as MaxApp).callPort.takeIf {
            !conditionCheck && (service.application as MaxApp).calls.settings.state.value.enabled
        },
        // Only when MAX is allowed to change itself in the settings, settings_list and settings_set will be sent to the model.
        selfConfig = if (FeatureFlags.get(service).selfConfig()) {
            com.hmx.assistant.settings.SelfConfigImpl(FeatureFlags.get(service))
        } else null,
        stableRefs = speed.inlineScreen, inlineScreen = speed.inlineScreen,
        adaptiveVision = speed.adaptiveVision,
        deepLinks = speed.deepLinks, memory = memory, profile = if (memory != null) memoryRuntime.profile() else null,
        taskMemory = taskMemory,
        utterances = utterances, conversationId = conversationId,
        web = web,
        // View the same website page by page: make up the pause before changing the page, and open it in seconds without interruption.
        webPacing = { PagePacing.human() },
        // When staying, gently scroll the page a few times like a human would
        webIdleScroll = { IdleScroll(Random.Default) },
        // Step by step operation in App: pause for a while between actions, limit browsing speed App, pause longer, and have an upper limit on the number of screens
        // (Global gear + override by app in settings)
        appPacing = { pace.appPacing() },
        appTempo = { pace.of(it).tempo },
        appCapped = { pace.capped(it) },
        appIdleScroll = { IdleScroll(Random.Default) },
        // Upload only recognizes ordinary files in the current workspace (the same set of path rules as the sandbox); the skill directory and outside the workspace are all out of bounds
        workspacePath = web?.let { { p: String -> sandbox.uploadCheck(workspaceKey, p) } },
        // Shared p:<projectId> with the same project dialogue, and the rest are isolated by dialogue
        sandbox = sandbox, workspace = { workspaceKey.wire },
        sandboxBudgetMs = sandboxBudgetMs,
        deviceFiles = if (deviceImports != null && FeatureFlags.get(service).deviceFiles()) {
            AndroidDeviceFiles(phoneServices.hub, com.hmx.assistant.settings.DeviceDirectoryStore.get(service), deviceImports)
        } else null,
        folderFileImporter = if (deviceImports != null && folders != null) {
            FolderFileImporter { path, workspace -> deviceImports.fromFolder(path, workspace, folders::openForImport) }
        } else null,
        audio = audioPort,
        image = imagePort,
        imageSaveEnabled = imageSettings.state.value.saveEnabled,
        imageAskBeforeSave = imageSettings.state.value.askBeforeSave,
        imageMaxPerTask = imageSettings.state.value.maxPerTask,
        video = videoPort,
        videoGeneration = videoGenerationPort,
        videoMaxPerTask = videoSettings.state.value.maxPerTask,
        videoDurationSec = videoSettings.state.value.durationSec,
        videoAspect = videoSettings.state.value.aspect,
        videoResolution = videoSettings.state.value.resolution,
        transcribeProvider = ::transcribePort,
        audioSaveEnabled = audioSettings.state.value.saveEnabled,
        audioAskBeforeSave = audioSettings.state.value.askBeforeSave,
        audioSpeakTool = audioSettings.state.value.speakTool,
        onSandboxCommand = { phoneRuntime.sandboxNote(StatusCopy.sandboxCommand(it, phoneRuntime.sandboxOnline())) },
        onSandboxProgress = { phoneRuntime.sandboxNote(StatusCopy.sandboxProgress(it, phoneRuntime.sandboxOnline())) },
        onSandboxPreparing = { phoneRuntime.sandboxNote(StatusCopy.RUNTIME_PREPARING) },
        onSandboxScript = { phoneRuntime.sandboxNote(StatusCopy.sandboxScript(phoneRuntime.sandboxOnline())) },
        imageOps = BitmapImageOps, runSpec = runSpec,
        userScreens = userScreens,
        scheduleTrigger = if (provenance.origin == RunOrigin.Ui) { trigger -> TriggerRuntime.schedule(service, trigger) } else null,
        scheduleAdmin = if (provenance.origin == RunOrigin.Ui) LocalScheduleAdmin(service) else null,
        childHost = childRunner,
        // Write or rewrite personal skills when requested by the user (put them in the same place as those collected by self-study, and you can see them immediately in the settings)
        personalSkills = memoryRuntime.skills(),
        // The running records of previous rounds of this dialogue (read-only; history_read only recognizes the rounds of this dialogue in runSpec)
        runRecords = RunStore(service).reader(),
        // The original text of the notifications of these two days and the saved summary of each day, week, and month (saved by the active function): only tasks initiated by the user on the mobile phone are given; do not touch it when the active function is not turned on
        notices = if (provenance.origin == RunOrigin.Ui && !conditionCheck && FeatureFlags.get(service).proactive()) {
            (service.application as MaxApp).proactive.noticeSource()
        } else null,
        // Result push to the owner: only to the mobile phone where the user explicitly said "Send me WeChat" UI Main task; binding snapshot, review and same text exponentiation are all on the sender side
        wechatOwner = if (provenance.origin == RunOrigin.Ui && !conditionCheck && explicitWechatOwnerRequest(goal)) {
            AndroidWechatOwnerPort(service.application as MaxApp, key)
        } else null,
        mcpServers = mcpEndpoints(),
        // Universal search is only provided when explicitly configured and enabled by the user; otherwise search with the browser continues.
        webSearch = com.hmx.assistant.settings.WebSearchSettings.get(service).service(),
        // The root tool must be registered only after the user has turned on "Allow MAX to execute root commands" on root's mobile phone (subtasks and condition checks are not allowed)
        root = phoneServices.shellManager.root.takeIf { !conditionCheck && it.commandsAllowed() }
            ?.let { r -> RootCommands(RootShell::su, r::commandsAllowed) { a -> if (a == null) r.suGone() else r.commandsDenied(a) } },
        // View/operate MAX yourself; only give read-only status when the switch is off
        self = selfPort,
        selfOperate = selfPort?.takeIf { FeatureFlags.get(service).selfOperate() },
        pluginTools = pluginTools, pluginScriptRunner = pluginRunner,
        pluginArgsDir = java.io.File(service.cacheDir, "plugin-args"))
    dispatcher = tools
    tools.manualControl = manualControl
    manualTargetNow = target@{
        if (stopPressed || job?.isActive != true || takeover?.handedOver == true) return@target null
        val frame = runState._frames.value ?: return@target null
        if (dispatcher?.surface == WEB) {
            val stack = webStack ?: return@target null
            val tab = stack.pool.current(key) ?: return@target null
            if (!runState._webOpen.value || stack.handedOver || stack.onBorrowedTab) return@target null
            TaskRun.ManualTarget(stack.screen, "web:${tab.id}", frame.width, frame.height, stack.host.width, stack.host.height)
        } else {
            val p = phone ?: return@target null
            val display = p.display.current ?: return@target null
            if (runState._webOpen.value || !a.previewAllowed()) return@target null
            TaskRun.ManualTarget(accessedPhone, "phone:${display.displayId}", frame.width, frame.height, display.width, display.height)
        }
    }
    side.launch { manualControl.state.collect { loop?.state?.value?.let(::publish) } }
    return RunTools(runApproval, promptHook, tools)
}
