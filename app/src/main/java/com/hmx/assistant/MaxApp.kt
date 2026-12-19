package com.hmx.assistant

import android.app.Application
import android.content.ComponentCallbacks2
import android.net.Uri
import android.util.Log
import com.hmx.assistant.R
import com.hmx.assistant.voice.ondevice.OnDeviceEngines
import com.hmx.assistant.cap.phone.PhoneServices
import com.hmx.assistant.cap.sandbox.AndroidSandbox
import com.hmx.assistant.cap.sandbox.AttachmentLimits
import com.hmx.assistant.cap.sandbox.Attachments
import com.hmx.assistant.cap.sandbox.RuntimePreparer
import com.hmx.assistant.cap.sandbox.SandboxDirs
import com.hmx.assistant.cap.sandbox.SandboxOwner
import com.hmx.assistant.cap.sandbox.SandboxState
import com.hmx.assistant.cap.sandbox.ShareExporter
import com.hmx.assistant.cap.sandbox.SkillsSync
import com.hmx.assistant.cap.sandbox.WorkspaceKey
import com.hmx.assistant.cap.web.SiteRegistry
import com.hmx.assistant.cap.web.WebFiles
import com.hmx.assistant.cap.web.WebOwner
import com.hmx.assistant.cap.web.cdp.WebDevtools
import com.hmx.assistant.capsule.AppForeground
import com.hmx.assistant.capsule.CapsuleController
import com.hmx.assistant.chat.AndroidBranchWorkspace
import com.hmx.assistant.chat.AutoArchive
import com.hmx.assistant.chat.ConversationDeleter
import com.hmx.assistant.chat.ConversationStore
import com.hmx.assistant.chat.CurrentChat
import com.hmx.assistant.chat.ProjectDeleter
import com.hmx.assistant.chat.ProjectStore
import com.hmx.assistant.chat.SharedDraftStore
import com.hmx.assistant.chat.WorkspaceResolver
import com.hmx.assistant.frontdesk.DeskRegistry
import com.hmx.assistant.task.ConfirmationNotifier
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.core.cap.sandbox.SandboxStatus
import com.hmx.assistant.core.run.Outbox
import com.hmx.assistant.core.run.RunStore
import com.hmx.assistant.core.model.usage.UsageLedger
import com.hmx.assistant.core.workspace.SandboxTree
import com.hmx.assistant.i18n.AppLanguage
import com.hmx.assistant.i18n.ResourceTexts
import com.hmx.assistant.i18n.UiText
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.memory.AppLearningActions
import com.hmx.assistant.memory.MemoryRuntime
import com.hmx.assistant.record.DetailedTraces
import com.hmx.assistant.knowledge.FileRouteStore
import com.hmx.assistant.settings.ApprovalControl
import com.hmx.assistant.settings.ApprovalStore
import com.hmx.assistant.settings.FeatureFlags
import com.hmx.assistant.settings.ProviderStore
import com.hmx.assistant.settings.openCodeZenKey
import com.hmx.assistant.settings.proactiveTarget
import com.hmx.assistant.settings.proactiveTargeted
import com.hmx.assistant.settings.ttsModel
import com.hmx.assistant.task.FileChildRunStore
import com.hmx.assistant.task.FileOutboxStore
import com.hmx.assistant.task.FileRunStateStore
import com.hmx.assistant.task.LocalChannel
import com.hmx.assistant.task.RemoteTaskHub
import com.hmx.assistant.task.ResourceScheduler
import com.hmx.assistant.task.RunRecovery
import com.hmx.assistant.task.TaskCenterState
import com.hmx.assistant.task.TaskEnvironment
import com.hmx.assistant.task.TaskRecovery
import com.hmx.assistant.task.TaskService
import com.hmx.assistant.task.TriggerOutcomes
import com.hmx.assistant.task.TriggerRuntime
import com.hmx.assistant.teach.TeachRuntime
import com.hmx.assistant.chat.ui.AttachFiles
import com.hmx.assistant.chat.ui.ChatCopy
import com.hmx.assistant.chat.ui.ChatViewModel
import com.hmx.assistant.chat.ui.TaskActions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * App Container: All services shared in the process are built here and handed over to the Android portal (interface, service, broadcast, provider) through their respective Owner interfaces.
 * The rest of the code is obtained through the construction parameters. The helper processes (HelperMain, ShellService) do not have this object and do not use any services here.
 */
class MaxApp : Application(), WebOwner, SandboxOwner, TaskEnvironment.Owner, PhoneServices.Owner,
    MemoryRuntime.Owner, ProviderStore.Owner, FileRouteStore.Owner, TaskRecovery.Owner,
    com.hmx.assistant.settings.VoiceSettings.Owner {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Scope that outlives the page: the finishing touches that still need to be run after the page is destroyed (such as call transfer and writeback) are placed here. */
    val appScope: CoroutineScope get() = scope

    /** Phone-capable services: built-in assistant, shared shell connection, pairing, "go to settings" prompt. */
    override val phone: PhoneServices by lazy { PhoneServices(this) }

    /** The DevTools session entry of the web page tag: one copy of the entire process; if the connection fails, the built-in assistant will connect on behalf of you. */
    override val webDevtools: WebDevtools by lazy { WebDevtools(phone.hub::openDevtoolsSocket) }

    /** The upper limit of the total number of tags shared by the tag pools of each task. */
    val resources = ResourceScheduler()
    val detailedTraces by lazy { DetailedTraces(this) }

    val remoteTasks by lazy { RemoteTaskHub(this) }
    internal fun workflowInterrupted(attemptId: String) {
        scope.launch(Dispatchers.IO) { workflows.complete(attemptId, false, "", "interrupted") }
    }
    /** At this step, the user has paused MAX: at the task service door. The failure is recorded, and the process is stopped pending confirmation. It is up to the user to decide after resumption. */
    internal fun workflowPaused(attemptId: String) {
        scope.launch(Dispatchers.IO) { workflows.complete(attemptId, false, "", com.hmx.assistant.core.run.PauseFlag.REASON) }
    }
    val workflows by lazy {
        com.hmx.assistant.workflow.WorkflowRuntime(
            com.hmx.assistant.workflow.WorkflowStore(
                java.io.File(filesDir, com.hmx.assistant.workflow.WorkflowStore.FILE),
                com.hmx.assistant.settings.KeystoreKeyCipher("mika-workflows"),
            ),
            com.hmx.assistant.settings.MaxPause.get(this),
        ) { dispatch -> TaskService.startWorkflow(this, dispatch.attemptId) }
    }


    /** Call function: The settings page is responsible for switches and credentials; CallRuntime is the host of local status and real-time voice, and AndroidPhoneCallPort is the tool entrance to the model. */
    private val callRuntime = lazy { com.hmx.assistant.calls.CallRuntime(this) }
    val calls by callRuntime
    internal val runningCalls get() = if (callRuntime.isInitialized()) calls else null
    val callPort by lazy { com.hmx.assistant.calls.AndroidPhoneCallPort(calls) }

    /** Web Console read dialogue and running tasks; read-only, does not participate in task execution. */
    val remoteCompanion by lazy {
        com.hmx.assistant.chat.RemoteConversationReader(conversations) { taskState.runs.value }
    }

    /** WeChat channel: One copy of the entire process of credentials, monitoring and channel adapters; tasks are still performed by TaskService. */
    val wechat by lazy {
        com.hmx.assistant.wechat.WechatRuntime(this,
            com.hmx.assistant.wechat.WechatStore(java.io.File(filesDir, "wechat"),
                com.hmx.assistant.settings.KeystoreKeyCipher("mika-wechat-account")))
    }

    /** Locally authorized home screen wake/unlock; computer connection and unattended scheduled tasks share the same deterministic process. */
    val deviceAccess by lazy { com.hmx.assistant.device.AndroidDeviceAccess(this) { phone.hub.shell.value } }

    /**
     * Computer connection (MCP): switch, access token (encrypted and stored the same as the service provider's Key), monitoring. The LAN type is turned off by default;
     * USB The kind that is opened by the computer through adb until it is shut down this time (the startup number is the same as what is read in `settings get global boot_count` in shell.
     */
    val mcp by lazy {
        val settingsDir = java.io.File(filesDir, "settings")
        val settings = com.hmx.assistant.settings.McpSettings(settingsDir, com.hmx.assistant.settings.KeystoreKeyCipher("mika-mcp-token"))
        val history = com.hmx.assistant.task.PhoneHistory(conversations, com.hmx.assistant.record.RunStore(this), detailedTraces.store,
            allowed = { settings.historyEnabled.value }, live = { remoteTasks.list(100) })
        com.hmx.assistant.mcp.McpRuntime(this, settings,
            com.hmx.assistant.settings.McpUsbSettings(settingsDir,
                bootId = { android.provider.Settings.Global.getString(contentResolver, android.provider.Settings.Global.BOOT_COUNT) ?: "null" },
                infoFile = { getExternalFilesDir(null)?.let { java.io.File(it, com.hmx.assistant.core.mcp.McpUsb.INFO_FILE) } },
                migrateTaskOwner = remoteTasks::migrateUsbOwner),
            remoteTasks, deviceAccess,
            com.hmx.assistant.settings.RelaySettings(settingsDir, com.hmx.assistant.settings.KeystoreKeyCipher("mika-remote-relay")),
            history, callPort, remoteCompanion)
    }
    val childRuns by lazy { FileChildRunStore(java.io.File(filesDir, "children-v3.json")) }

    /**
     * OpenCode coding agent (AntiGem-style): the CLI lives in the sandbox rootfs and one loopback `opencode serve`
     * process is shared by the app. Free OpenCode Zen models work through that CLI, without an API key of our own.
     */
    val openCode by lazy {
        val sandbox = AndroidSandbox(this, SandboxState.get(this))
        val dirs = SandboxDirs(this)
        val api = com.hmx.assistant.core.net.NetProxy.shared.client(
            okhttp3.OkHttpClient.Builder().readTimeout(180, java.util.concurrent.TimeUnit.SECONDS),
        )
        val installer = com.hmx.assistant.opencode.OpenCodeInstaller(
            dirs = dirs,
            sandbox = sandbox,
            http = api,
            stateFile = java.io.File(filesDir, "opencode-install.properties"),
            abis = android.os.Build.SUPPORTED_ABIS.toList(),
        )
        val server = com.hmx.assistant.opencode.OpenCodeServer(
            dirs = dirs,
            sandbox = sandbox,
            health = com.hmx.assistant.core.net.NetProxy.shared.client(okhttp3.OkHttpClient.Builder()),
            scope = scope,
        )
        com.hmx.assistant.opencode.OpenCodeAgent(
            installer = installer,
            server = server,
            client = com.hmx.assistant.opencode.OpenCodeClient(server, api),
            scope = scope,
            apiKeyProvider = { providerId -> providers.openCodeZenKey(providerId) },
        )
    }

    /**
     * Unified agent runtime shared by Chat and Coding modes: one central registry (built-ins plus OpenCode) and the
     * central AgentManager. OpenCode installation is read from the existing installer state, never duplicated.
     */
    val agentRuntime by lazy {
        com.hmx.assistant.agent.MaxAgentRuntime(openCodeState = { openCode.state.value })
    }

    /** Settings for external MCP server (separate from inbound settings for Connect to Computer). */
    val mcpServers by lazy {
        com.hmx.assistant.settings.McpServerStore(
            java.io.File(filesDir, "settings"),
            com.hmx.assistant.settings.KeystoreKeyCipher("mika-mcp-servers"),
            stdio = com.hmx.assistant.core.cap.mcp.McpStdioLauncher { workspace, argv, environment ->
                val process = AndroidSandbox(this, SandboxState.get(this)).openProcess(workspace, argv, null, environment)
                object : com.hmx.assistant.core.cap.mcp.McpStdioProcess {
                    override val stdin get() = process.stdin
                    override val stdout get() = process.stdout
                    override val stderr get() = process.stderr
                    override fun close() = process.close()
                }
            },
            catalog = com.hmx.assistant.settings.McpCatalogAssets.load(this),
            packageProvisioner = com.hmx.assistant.mcp.McpPackageManager(AndroidSandbox(this, SandboxState.get(this))),
        )
    }
    /** Installed plug-ins: zip Install, start, stop and read-only skills; give a fixed snapshot of the skill directory when the task starts. */
    val plugins by lazy {
        com.hmx.assistant.plugin.PluginRegistry(filesDir, scope,
            log = { msg, e -> Log.w("MaxPlugin", msg, e) })
    }

    /** Personality: Named custom prompt word layer, exists in settings directory; not encrypted, does not contain a key. */
    val personas by lazy { com.hmx.assistant.settings.PersonaStore(java.io.File(filesDir, "settings")) }
    override val tabBudget get() = resources.tabBudget

    /** The page that stays in the background and continues to run after the task is completed; when it is closed, write down the reason in the round of the source dialogue ("Background web page has been closed" is displayed below the round of the dialogue page). */
    override val pageKeeper: com.hmx.assistant.cap.web.PageKeeper by lazy {
        com.hmx.assistant.cap.web.PageKeeper(this, tabBudget).also { k ->
            k.onClosed = { p, reason ->
                p.runId?.let { runId ->
                    scope.launch(Dispatchers.IO) {
                        runCatching { conversations.updateTurn(p.conversationId, runId) { it.copy(keptPageClosed = reason.wire) } }
                            .onFailure { android.util.Log.w("MaxApp", "could not note the kept page closing", it) }
                    }
                }
            }
        }
    }

    /** Memory, personal skills, switch and outcome card prompts. */
    override val memory: MemoryRuntime by lazy { MemoryRuntime(this) }

    /** The local token usage ledger: every call of each model created through model configuration is recorded here. */
    val usage: UsageLedger by lazy { UsageLedger(java.io.File(filesDir, "usage-v1.json")) }

    /** The model configuration is the same as Key; the built models are all measured and recorded as [usage]. */
    override val providers: ProviderStore by lazy {
        ProviderStore.create(this, usage, "MAX/${BuildConfig.VERSION_NAME}", usage::providerTokensToday,
            proactiveUsage = usage::proactiveTokensToday, proactiveLimit = { FeatureFlags.get(this).proactiveDailyTokenBudget() },
            proactiveCalls = usage::proactiveCallsToday,
            externalConfigReferences = {
                conversations.referencedModelConfigIds() +
                    com.hmx.assistant.voice.model.VoiceModelEnvironment.referencedThinkConfigIds(this)
            },
            // Free OpenCode Zen models only work through the OpenCode client; start its local server lazily when the
            // main chat builds such a model, without visiting the OpenCode agent screen first.
            openCodeChatFactory = { cfg, apiKey, _, _ -> openCode.chatModel(cfg.model, cfg.capabilities, apiKey, cfg.providerId) },
        ).also { store ->
            voiceSettings.reconcileTtsChoice(store)
            scope.launch(Dispatchers.Main.immediate) {
                store.providers.collect { voiceSettings.reconcileTtsChoice(store) }
            }
        }
    }

    /** Speech-to-text selection: one copy of the entire process, and the input box can be seen immediately after changing the settings page (the two instances cannot see each other's set). */
    val speech: com.hmx.assistant.voice.SpeechSettings by lazy { com.hmx.assistant.voice.SpeechSettings.get(this) }

    /** The voice input entrance, input box and floating capsule are shared. */
    val voice: com.hmx.assistant.voice.VoiceInput by lazy { com.hmx.assistant.voice.VoiceInput(this, speech, providers) }

    /** Log in with ChatGPT: run in the scope of App, during which the foreground service is opened to support the process (see [com.hmx.assistant.settings.ChatGptSignIns]). */
    val chatGptSignIn by lazy {
        com.hmx.assistant.settings.ChatGptSignIns(scope,
            keepAlive = { com.hmx.assistant.settings.ChatGptSignInService.start(this) },
            log = { msg, e -> Log.w("MaxChatGpt", msg, e) })
    }

    /** Experience route. */
    override val routes: FileRouteStore by lazy { FileRouteStore.create(this) }

    /** Recovery of system changes left after abnormal exit; running tasks are registered here. */
    override val taskRecovery: TaskRecovery by lazy { TaskRecovery(this, phone.sharedShell) }

    /** Running ledger and delivery ledger: one copy for the entire process, shared by the task service and recovery at startup (the same file cannot have two instances). */
    val runStore: RunStore by lazy { FileRunStateStore(java.io.File(filesDir, "runs-v3.json")) }
    val outbox: Outbox by lazy { Outbox(FileOutboxStore(java.io.File(filesDir, "outbox-v3.json"))) }

    /** The persistent queue for the next task in the same conversation: the user's explicitly queued and guided fallback are both here, and the task service is shared with the interface. */
    val followUpQueue: com.hmx.assistant.task.FollowUpQueue by lazy {
        com.hmx.assistant.task.FollowUpQueue(
            com.hmx.assistant.task.FileFollowUpQueueStore(java.io.File(filesDir, "followups-v1.json")),
        )
    }

    /** The aftermath of an unfinished operation (standard interruption, supplementary delivery, notification): only do it once in the process, and call it both when App starts and when the task service starts. */
    val runRecovery: RunRecovery by lazy {
        val app = this
        fun localChannel(scheduled: Boolean) = LocalChannel { _, delivery ->
            TaskService.ensureChannels(app)
            TaskService.notifyDelivery(app, delivery, TaskService.nextResultId(), scheduled)
        }
        val local = localChannel(scheduled = false)
        val labels = com.hmx.assistant.ui.ToolLabels(com.hmx.assistant.core.assembly.knownTools())
        RunRecovery(runStore, outbox, { id -> if (id == LocalChannel.ID) local else wechat.channelFor(id) }, object : TriggerOutcomes {
            override fun interrupted(key: String, reason: String) = TriggerRuntime.interrupted(app, key, reason)
            override fun delivered(key: String) = TriggerRuntime.delivered(app, key)
            override fun actionFailed(key: String, reason: String) = TriggerRuntime.actionFailed(app, key, reason)
        }, conversations, scope, records = com.hmx.assistant.record.RunStore(app).reader(), label = labels::label,
            appLabel = { com.hmx.assistant.task.ConfirmationNotifier.appLabel(app, it) },
            languageTag = { com.hmx.assistant.i18n.AppLanguage.resolved(app).tag },
            scheduledLocalChannel = localChannel(scheduled = true))
    }

    /** Site registration form (logged-in websites, etc.): shared by the settings page and tag pool. */
    override val webSites: SiteRegistry by lazy { SiteRegistry(java.io.File(filesDir, "web")) }

    /** `files/sandbox/`'s tree lock: installation, reset, commands, downloads, attachments are all written in its permission. */
    override val sandboxTree = SandboxTree()

    /** The task takes the model source, evaluation hook, and screen switch from App. */
    override val tasks = TaskEnvironment()

    /** Sandbox status: The installation service has been updated, and the settings page seen by Agent is the same. */
    override val sandboxState: SandboxState by lazy { SandboxState(this) }

    /** Conversation record: one copy of the entire process, shared buttons for task services, chat interface, and result cards. */
    val conversations: ConversationStore by lazy { ConversationStore(this) }

    /**
     * Requests for instructions that have not yet been answered on the phone: The question is written into the corresponding session, and the owner responds in the session or in the notification, whichever comes first counts.
     * The writing session is placed on a separate IO line, and questions and answers are placed sequentially.
     */
    val ownerQuestions: com.hmx.assistant.calls.OwnerQuestions by lazy {
        val io = kotlinx.coroutines.Dispatchers.IO.limitedParallelism(1)
        com.hmx.assistant.calls.OwnerQuestions(
            write = { id, turn -> scope.launch(io) { runCatching { conversations.append(id, turn) } } },
            askedLine = { question, notified ->
                tr(R.string.calls_owner_ask_line, question) + if (notified) "" else "\n" + tr(R.string.calls_owner_ask_notify_off)
            },
            answeredLine = { tr(R.string.calls_owner_ask_answered) },
            withdrawnLine = { tr(R.string.calls_owner_ask_withdrawn) },
        )
    }

    /** Project definition: one copy of the entire process. */
    val projects: ProjectStore by lazy { ProjectStore(this) }

    /** Parser of conversation numbers into workspaces (does not rely on [chat] to avoid loops lazy). */
    val workspaceResolver: WorkspaceResolver by lazy { WorkspaceResolver(conversations, projects) }

    /** The system shares a copy of an unsent draft and its private attachments. */
    val sharedDrafts: SharedDraftStore by lazy { SharedDraftStore(java.io.File(filesDir, "shared-drafts")) }

    /** The terminal opened by the user (according to the workspace): only enters from the interface, does not hand over any tasks, and does not write running records. */
    val terminals: com.hmx.assistant.terminal.TerminalHub by lazy {
        com.hmx.assistant.terminal.TerminalHub(this, conversations, projects)
    }

    /** Delete a project: Stop the current task of its dialog, delete the dialog and project definition in the project, and clear the shared workspace `p-<id>`. */
    val projectDeleter: ProjectDeleter by lazy {
        val app = this
        ProjectDeleter(
            projects, conversations, taskState.activeConversations,
            cancelTasks = { id -> taskState.runs.value.filter { it.conversationId == id }.forEach { TaskService.cancel(app, it.key) } },
            schedulesOf = { id -> TriggerRuntime.list(app).filter { it.threadId == id }.map { it.id } },
            deleteProjectWorkspace = { pid -> SandboxDirs(app).deleteWorkspace(WorkspaceKey.Project(pid)) },
            forgetRemoteTasks = { id ->
                if (com.hmx.assistant.core.remote.RemoteTaskService.isConversation(id)) remoteTasks.forget(id)
            },
            onDeleted = { pid, ids ->
                val imports = com.hmx.assistant.task.DeviceImportStore.get(app)
                imports.removeWorkspace(WorkspaceKey.Project(pid).wire)
                ids.forEach(imports::removeConversation)
            },
        )
    }

    private val deskRegistry = lazy { DeskRegistry(this) }

    /** There is a permanent front desk for each conversation: chat pages, voice calls, etc. have the same front desk, its tool executor and background from here. */
    val desks: DeskRegistry by deskRegistry

    /**
     * Asking the task service: When running runKey ends with end, is there a front desk that is following this run and will tell the ending (see [DeskRegistry.reportsEnding]);
     * If so, the task will no longer issue "Task Completed" by itself. A front desk has not yet been built, so why not build one for this question?
     */
    val deskReportsEnding: (runKey: String, end: TaskState) -> Boolean =
        { runKey, end -> deskRegistry.isInitialized() && desks.reportsEnding(runKey, end) }

    /** Delete a conversation (long press on the sidebar): Stop its current task and delete the workspace (the same project conversation retains the shared workspace), and retains the scheduled tasks. */
    val conversationDeleter: ConversationDeleter by lazy {
        val app = this
        ConversationDeleter(
            conversations, taskState.activeConversations,
            forgetRemoteTasks = { id ->
                if (com.hmx.assistant.core.remote.RemoteTaskService.isConversation(id)) remoteTasks.forget(id)
            },
            cancelTasks = { id -> taskState.runs.value.filter { it.conversationId == id }.forEach { TaskService.cancel(app, it.key) } },
            schedulesOf = { id -> TriggerRuntime.list(app).filter { it.threadId == id }.map { it.id } },
            deleteWorkspace = { id ->
                // There are attachments, screens sent by users, and files written by tasks in the workspace; commands in the sandbox can be accessed here, and are mutually exclusive with commands, imports, and resets.
                SandboxDirs(app).deleteWorkspace(WorkspaceKey.Conversation(id))
            },
            isSharedWorkspace = { id -> workspaceResolver.isShared(id) },
            onDeleted = { id -> com.hmx.assistant.task.DeviceImportStore.get(app).removeConversation(id) },
        )
    }

    /** Screens sent by users (stored in the workspace along with their respective conversations). */
    val userScreens: com.hmx.assistant.chat.UserScreenFiles by lazy { com.hmx.assistant.chat.UserScreenFiles(this) }

    /** Global query/autonomous: One copy for the entire process, the settings page and each task are shared. */
    val approvals: ApprovalStore by lazy { ApprovalStore(java.io.File(filesDir, "approvals.json")) }

    val appAccess: com.hmx.assistant.settings.AppAccessStore by lazy {
        com.hmx.assistant.settings.AppAccessStore(java.io.File(filesDir, "app-access.json"))
    }

    /** Active capabilities: notification whitelisting, listening and native inbox. */
    val proactive by lazy {
        com.hmx.assistant.proactive.ProactiveRuntime.create(this,
            { com.hmx.assistant.proactive.AppGate.of(appAccess.current()) },
            appAccess.state.map { com.hmx.assistant.proactive.AppGate.of(it) }.distinctUntilChanged(),
            com.hmx.assistant.proactive.TriageHooks(
            target = { providers.proactiveTarget() }, model = { call -> providers.proactiveTargeted(call) },
            tokensToday = { usage.proactiveTokensToday() }, callsToday = { usage.proactiveCallsToday() },
            usageVersion = { usage.version }, busy = taskState.busy,
        )) { phone.shellManager.commandRunner }
    }

    /** Recommended tasks on the home page. When the file does not exist yet, the interface will initialize it once with the built-in example of the current language. */
    val recommendedTasks: com.hmx.assistant.settings.RecommendedTaskStore by lazy {
        com.hmx.assistant.settings.RecommendedTaskStore(java.io.File(filesDir, com.hmx.assistant.settings.RecommendedTaskStore.FILE))
    }

    val savedChecklists by lazy {
        com.hmx.assistant.chat.SavedChecklistStore(
            java.io.File(filesDir, com.hmx.assistant.chat.SavedChecklistStore.FILE),
            com.hmx.assistant.settings.KeystoreKeyCipher("mika-saved-checklists"),
        )
    }

    /** Global inquiry/autonomy and each task's own share; the "autonomous mode" in the developer options can be changed by it. */
    val approvalControl: ApprovalControl by lazy { ApprovalControl(approvals) }

    /** The queue and display status of each Run follows the App process, and Service continues to use the same copy when rebuilding. */
    val taskState = TaskCenterState()

    /** A long-term personal master session with its independent tasks, held by a process. */
    val personal by lazy { com.hmx.assistant.personal.PersonalRuntime(this) }

    /** MAX My interface is currently invisible. */
    val foreground = AppForeground()

    /** In-process UI request for self-operation (open page/file of MAX); task service sends, MainActivity processing. */
    val selfUi = com.hmx.assistant.self.SelfUi()

    /** Update image: Users can add, delete, and change the order; check for updates and download according to this, the official GitHub always takes care of the details. */
    val updateMirrors: com.hmx.assistant.about.UpdateMirrorStore by lazy {
        com.hmx.assistant.about.UpdateMirrorStore(java.io.File(filesDir, com.hmx.assistant.about.UpdateMirrorStore.FILE))
    }

    /** Check for updates: The new version found follows the process, and the red dots on the sidebar, settings homepage, and about page are the same. */
    val updates: com.hmx.assistant.about.UpdateChecker by lazy {
        com.hmx.assistant.about.UpdateChecker(java.io.File(filesDir, "update-v1.json"), BuildConfig.VERSION_NAME,
            mirrorSettings = updateMirrors::snapshot,
            deviceAbis = android.os.Build.SUPPORTED_ABIS.toList())
    }

    internal val apkUpdater by lazy {
        com.hmx.assistant.about.ApkUpdater(this, mirrorSettings = updateMirrors::snapshot)
    }
    internal val automaticUpdates by lazy { com.hmx.assistant.about.AutomaticUpdates(this, apkUpdater) }

    /** A floating capsule that floats on top of other App. */
    val capsule: CapsuleController by lazy { CapsuleController(this, taskState, foreground, resources.takeoverQueue) }

    /** MAX Your own read-aloud player: one for the whole process. The "read-aloud" in the chat and the test of the settings page are shared. */
    val voicePlayer by lazy { com.hmx.assistant.voice.VoicePlayer(this) }
    override val voiceSettings by lazy {
        com.hmx.assistant.settings.VoiceSettings(getSharedPreferences(FeatureFlags.PREFS, MODE_PRIVATE))
    }

    /** Plays a piece of audio in the workspace (generates the result); does nothing if it cannot be read. */
    private suspend fun playWorkspaceAudio(conversationId: String, path: String) {
        val prefix = com.hmx.assistant.core.workspace.SandboxPaths.WORKSPACE + "/"
        if (!path.startsWith(prefix)) return
        val rel = path.removePrefix(prefix)
        if (rel.isEmpty() || rel.split('/').any { it.isEmpty() || it == "." || it == ".." }) return
        val dirs = com.hmx.assistant.cap.sandbox.SandboxDirs(this)
        val key = workspaceResolver.resolve(conversationId)
        val bytes = dirs.tree.shared {
            dirs.gate.openRead(dirs.workspace(key), rel).use { g ->
                if (g.size > 20L * 1024 * 1024) null else g.read(0, g.size.toInt())
            }
        } ?: return
        val mime = android.webkit.MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(path.substringAfterLast('.', "").lowercase())
            ?.takeIf { it.startsWith("audio/") } ?: "audio/wav"
        voicePlayer.play(bytes, mime)
    }

    /** Synthesize a sentence and play it locally; skip it when it is closed or not configured, and display on the chat page if it fails. */
    internal suspend fun speak(
        text: String,
        synthesize: suspend (String) -> Unit = { words ->
            val voiceModels = com.hmx.assistant.voice.model.VoiceModelEnvironment.get(this)
            if (voiceModels.tts.migrated) {
                com.hmx.assistant.media.readAloudMigrated(
                    words,
                    voiceSettings,
                    this,
                    voiceModels.tts,
                    play = { model, requests, streaming -> voicePlayer.playRequests(model, requests, streaming) },
                )
            } else {
                com.hmx.assistant.media.readAloud(
                    words,
                    voiceSettings,
                    model = { choice, caps -> ProviderStore.get(this).ttsModel(choice, caps) },
                    play = { model, requests, streaming -> voicePlayer.playRequests(model, requests, streaming) },
                )
            }
        },
    ) = synthesize(text)

    /**
     * Open a video in the workspace in the system player: copy it to the cache transfer area through the gateway and then hand it over. The workspace itself is not open.
     * Only the most recent copy is left in the transfer area (the previous section is deleted when playing another section), and the rest are cleared when starting.
     */
    private suspend fun playWorkspaceVideo(conversationId: String, path: String) {
        val dirs = com.hmx.assistant.cap.sandbox.SandboxDirs(this)
        val root = java.io.File(cacheDir, VIDEO_PLAY_DIR)
        val staging = com.hmx.assistant.cap.web.UploadStaging(
            root,
            dirs.gate,
            maxFileBytes = com.hmx.assistant.media.AndroidVideoPort.MAX_BYTES,
            maxTotalBytes = com.hmx.assistant.media.AndroidVideoPort.MAX_BYTES,
        )
        val staged = dirs.tree.shared {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                root.listFiles()?.forEach { it.deleteRecursively() }
                staging.stage(dirs.workspace(workspaceResolver.resolve(conversationId)), listOf(path))
            }
        }
        val file = (staged as? com.hmx.assistant.cap.web.UploadStaging.Result.Ok)?.staged?.files?.firstOrNull() ?: return
        val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.videoplay", file)
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW)
            .setDataAndType(uri, "video/*")
            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(intent) }
    }

    /** Take the first frame of a video in the workspace as the chat card cover (decode it directly on the gate handle, without copying the video); if it cannot be read, return null. */
    private suspend fun videoPoster(conversationId: String, path: String): android.graphics.Bitmap? =
        com.hmx.assistant.media.AndroidVideoPort(this, conversationId).poster(path, maxSide = 320)

    /** Manual demonstration. onCreate is built; accessibility events before that are not collected. */
    lateinit var teach: TeachRuntime
        private set
    val teachReady: Boolean get() = ::teach.isInitialized

    /** The status of the dialog page depends on the process: when the interface is closed and reopened, the steps of the running task are still there. */
    val chat: ChatViewModel by lazy {
        val app = this
        ChatViewModel(
            CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            taskState.state,
            taskState.takeoverStage,
            object : TaskActions {
                override fun start(goal: String, conversationId: String) = TaskService.start(app, goal, conversationId)
                override fun steer(conversationId: String, messageId: String, text: String) = TaskService.start(app, text, conversationId, messageId)
                override fun enqueueFollowUp(conversationId: String, messageId: String, text: String, startIfIdle: Boolean) =
                    TaskService.enqueueFollowUp(app, conversationId, messageId, text, startIfIdle = startIfIdle)
                override fun cancelFollowUp(conversationId: String, messageId: String): Boolean =
                    app.followUpQueue.cancel(messageId) != null
                override fun drainFollowUps(conversationId: String) = TaskService.drainFollowUps(app, conversationId)
                override fun withdrawSteer(conversationId: String, messageId: String) = taskState.run(conversationId)?.withdrawSteer(messageId) ?: false
                override fun cancel() = TaskService.cancel(app)
                override fun resume() = TaskService.resume(app)
                override fun takeOver() = TaskService.takeOver(app)
                override fun handBack() = TaskService.handBack(app)
                override fun finishedMyself() = TaskService.finishedMyself(app)
                override fun skip() = TaskService.skip(app)
                override fun answer(text: String) = TaskService.answer(app, text)
                override fun approve(key: Int) = TaskService.approve(app, key)
                override fun decline(key: Int) = TaskService.decline(app, key)
                override fun show(conversationId: String) = taskState.show(conversationId)

                // The moment you press it, it changes to the number of the dialogue task: if you switch to the dialogue or change the task, the action will not fall on other tasks.
                private fun key(conversationId: String) = taskState.run(conversationId)?.key
                override fun cancelIn(conversationId: String) { key(conversationId)?.let { TaskService.cancel(app, it) } }
                override fun resumeIn(conversationId: String) { key(conversationId)?.let { TaskService.resume(app, it) } }
                override fun takeOverIn(conversationId: String) { key(conversationId)?.let { TaskService.takeOver(app, runKey = it) } }
                override fun handBackIn(conversationId: String) { key(conversationId)?.let { TaskService.handBack(app, runKey = it) } }
                override fun finishedMyselfIn(conversationId: String) { key(conversationId)?.let { TaskService.finishedMyself(app, runKey = it) } }
                override fun skipIn(conversationId: String) { key(conversationId)?.let { TaskService.skip(app, runKey = it) } }
                override fun answerIn(conversationId: String, text: String) { key(conversationId)?.let { TaskService.answer(app, text, it) } }
                override fun approveIn(conversationId: String, key: Int) { key(conversationId)?.let { TaskService.approve(app, key, it) } }
                override fun declineIn(conversationId: String, key: Int) { key(conversationId)?.let { TaskService.decline(app, key, it) } }
                override fun togglePipSoundIn(conversationId: String) { taskState.run(conversationId)?.togglePipSound() }
            },
            conversations,
            mainModels = com.hmx.assistant.chat.ui.ProviderMainModelCatalog(providers),
            agentCatalog = agentRuntime,
            // When you are waiting for the host to reply during a call, the next sentence in the conversation is the reply.
            ownerAnswer = { id, text -> ownerQuestions.answerIn(id, text) },
            followUps = followUpQueue.changes,
            appLabel = { ConfirmationNotifier.appLabel(app, it) },
            // App has been opened on the virtual screen, or the built-in browser is used: picture-in-picture only has pictures to view (those that only have a blank screen are not counted)
            screenOpen = tasks.previewOpen
                .stateIn(scope, SharingStarted.Eagerly, tasks.agentAppShown.value || tasks.webScreenOpen.value),
            endedRunId = taskState.endedRunId,
            // Take its own task according to the conversation, and do not need to serve the external one (that is another task displayed in parallel)
            liveRunId = { taskState.run(it)?.runId?.value },
            endedRunIds = taskState.endedRunIds,
            shownTask = taskState.shownTask,
            activeConversations = taskState.activeConversations,
            runGoal = { taskState.run(it)?.goal },
            runState = { taskState.run(it)?.state },
            runStage = { taskState.run(it)?.takeoverStage },
            runNotes = memory.notes,
            learning = AppLearningActions(app, memory),
            memoryItems = memory.items(),
            // Attachments enter the workspace of the conversation, and the running environment does not need to be prepared: if the device supports it, just give the attachment button
            sandboxReady = SandboxState.get(app).status.map { it !is SandboxStatus.Unsupported }
                .stateIn(scope, SharingStarted.Eagerly, SandboxState.get(app).status.value !is SandboxStatus.Unsupported),
            sharedFiles = taskState.sharedFiles,
            generatedAudios = taskState.audios,
            generatedVideos = taskState.videos,
            playAudio = { id, path -> playWorkspaceAudio(id, path) },
            generatedPhotos = taskState.photos,
            playVideo = { id, path -> playWorkspaceVideo(id, path) },
            videoPosterLoader = { id, path -> videoPoster(id, path) },
            activities = taskState.activities,
            steers = taskState.steers,
            summarizing = taskState.summarizing,
            importAttachments = { id, uris ->
                val sandbox = AndroidSandbox(app, SandboxState.get(app))
                val dirs = SandboxDirs(app)
                val key = workspaceResolver.resolve(id)
                val flags = FeatureFlags.get(app)
                Attachments.importInto(app, uris.map(Uri::parse), dirs.workspace(key), dirs.gate, dirs.tree,
                    freeBytes = sandbox::freeBytes, workspaceBytes = { sandbox.workspaceBytes(key) },
                    limits = AttachmentLimits(flags.attachmentMaxBytes(), flags.workspaceMaxBytes()))
            },
            describeAttachments = { uris -> AttachFiles.describe(app, uris) },
            deletionImpact = conversationDeleter::impact,
            removeConversation = { id -> followUpQueue.dropConversation(id); conversationDeleter.delete(id) },
            keptPage = pageKeeper.page,
            closeKept = { pageKeeper.close(com.hmx.assistant.core.cap.web.KeptPageClose.User) },
            branchWorkspace = AndroidBranchWorkspace(app),
            // Add the "branch" suffix of the current interface language after the title; if the source title is too long, truncate it first and leave the suffix
            branchTitle = { base -> ChatCopy.branchTitle(base, tr(R.string.chat_branch_title_suffix)) },
            sharedDrafts = sharedDrafts,
            sharedDraftUri = { attachment ->
                sharedDrafts.attachmentFile(attachment.fileName)?.let { file ->
                    androidx.core.content.FileProvider.getUriForFile(
                        app, com.hmx.assistant.chat.AttachFilesProvider.authority(app.packageName), file, attachment.name,
                    ).toString()
                }.orEmpty()
            },
            paused = com.hmx.assistant.settings.MaxPause.get(app)::paused,
            onPausedBlocked = {
                android.widget.Toast.makeText(app, tr(R.string.pause_blocked_task), android.widget.Toast.LENGTH_LONG).show()
            },
            teaching = { teach.blocksTasks() },
            onTeachingBlocked = {
                android.widget.Toast.makeText(app, tr(R.string.teach_blocked_task), android.widget.Toast.LENGTH_LONG).show()
            },
            voiceReady = voiceSettings.state.map { it.enabled && it.choice != null }
                .stateIn(scope, SharingStarted.Eagerly, voiceSettings.state.value.enabled && voiceSettings.state.value.choice != null),
            autoRead = voiceSettings.state.map { it.enabled && it.autoRead }
                .stateIn(scope, SharingStarted.Eagerly, voiceSettings.state.value.let { it.enabled && it.autoRead }),
            voicePlayback = voicePlayer.state,
            speakText = { text -> speak(text) },
            stopVoice = { voicePlayer.stop() },
            voiceFailed = voicePlayer::fail,
            projectStore = projects,
            projectDeletionImpact = projectDeleter::impact,
            removeProject = { pid ->
                projectDeleter.memberConversationIds(pid).forEach(followUpQueue::dropConversation)
                projectDeleter.delete(pid)
            },
            workspaceResolver = workspaceResolver,
            // Chat in the front desk: share the front desk and ledger of this conversation with the call,
            // but the brain follows this conversation's chat model (the picker), not the call-mode Think setting.
            // When there is no main model, it is null and the user is guided to set it up when sending.
            desk = com.hmx.assistant.chat.ui.DeskChatDeps(
                desk = { id -> desks.desk(id) },
                executor = { id, words -> desks.executor(id, words) },
                brain = { id, mainOverride ->
                    com.hmx.assistant.frontdesk.deskModel(app,
                        com.hmx.assistant.core.model.ModelSession.of(id), mainOverride,
                        com.hmx.assistant.frontdesk.DeskModelSource.Chat)?.let { model ->
                        com.hmx.assistant.core.frontdesk.LlmBrain(
                            model,
                            com.hmx.assistant.core.frontdesk.DeskPrompt.user(
                                spoken = false, persona = com.hmx.assistant.frontdesk.deskPersona(app),
                            ),
                            com.hmx.assistant.core.frontdesk.DeskTools.specs(com.hmx.assistant.core.frontdesk.DeskToolSet.User)
                                .map(com.hmx.assistant.core.frontdesk.LlmBrain::toolSpec),
                            background = desks.background(id),
                            log = { Log.w("MaxDesk", it) },
                        )
                    }
                },
                // The new dialogue received at the front desk does not have a title through the task. Here, click on the first sentence to start the title; the lightweight model comes first, the main model takes the bottom, and the usage is recorded on this dialogue.
                title = { id, first ->
                    kotlinx.coroutines.withContext(conversations.meter(id)) {
                        com.hmx.assistant.chat.ConversationTitler.ensure(conversations, id, first, {
                            val session = com.hmx.assistant.core.model.ModelSession.of(id)
                            val models = tasks.modelSnapshot(session = session, context = this@MaxApp,
                                mainOverride = conversations.settings(id).main)
                            listOfNotNull(models.light, models.main)
                        }, language = AppLanguage.resolved(this@MaxApp).tag)
                    }
                },
            ),
        )
    }

    /**
     * When the system memory is tight, release the local recognition model (several hundred MB) and load it again next time it is used. The interface has just retreated to the background (UI_HIDDEN) which is not stressful:
     * The voice input in the floating capsule is still working.
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            OnDeviceEngines.shared.release()
        }
    }

    override fun onCreate() {
        super.onCreate()
        // One-time legacy voice migration before any migrated consumer is initialized; a failure retains legacy behavior.
        runCatching { migrateLegacyVoice() }
        // Temporary files left behind when the last process exited while copying or binding a shared draft; the directory retains at most one valid draft.
        runCatching { sharedDrafts.cleanup() }
        scope.launch(Dispatchers.IO) {
            runCatching { updateMirrors.ensureLoaded() }
            runCatching { com.hmx.assistant.task.AndroidDeviceFiles.cleanupStaging(SandboxDirs(this@MaxApp)) }
                .onFailure { Log.w("MaxImport", "Could not clean device import staging", it) }
            // Offline voice package: staging that was not downloaded last time, old version, package that is no longer in the list
            runCatching {
                // Use the same storage and list as the voice directory (see VoiceModelEnvironment)
                val voice = com.hmx.assistant.voice.model.VoiceModelEnvironment.get(this@MaxApp)
                val packs = voice.voicePacks
                if (packs != null) {
                    val catalog = voice.voicePackCatalog!!()
                    // The wake-word pack is deliberately not in the recognition catalog (its family is
                    // not an STT family), so name it here or cleanup would delete it on every start.
                    packs.cleanup(catalog, setOf(com.hmx.assistant.voice.wake.WakePack.ID))
                    // Last time it was killed between submission and writing into the voice directory: the file was loaded and there was no model in the directory. Please add it.
                    com.hmx.assistant.voice.ondevice.VoicePackInstaller.restoreInstalled(catalog, packs, voice.catalog)
                }
            }.onFailure { Log.w("MaxVoice", "Could not clean voice packs", it) }
        }
        // For text outside the interface (notifications, services, floating capsules), press App to select the language.
        AppLanguage.applyDefaultLocale(this)
        UiText.source = ResourceTexts { AppLanguage.resources(this) }
        teach = TeachRuntime(this, taskState)
        teach.recover()
        registerActivityLifecycleCallbacks(foreground)
        val flags = FeatureFlags.get(this)
        // The user clicked "Complete Exit": the process may be restarted by the accessibility service. The capsule is still wired (press the switch to exit to count it as closed, see CapsuleController),
        // However, the preparation of the running environment and the aftermath of the unfinished operation are not done first, so as not to pop up a notification just after exiting; the user will make up for it when he opens MAX next time (see [resumeAfterQuit]).
        val quit = flags.quitRequested()
        // Settings › Network proxy: MAX Your own connection is processed from the first request; SOCKS The agent's account password is given by the authenticator of the whole process.
        com.hmx.assistant.settings.NetProxyStore.get(this)
        com.hmx.assistant.core.net.NetProxy.shared.installSocksAuth()
        // Built-in browser: Set WebView only if the proxy is set (read settings must be decrypted and placed in the background; if no proxy is set, it will not be loaded WebView)
        scope.launch(Dispatchers.IO) { runCatching { com.hmx.assistant.cap.web.WebProxy.apply(this@MaxApp) } }
        capsule.start()
        // Hands-free listening: after the user swipes MAX out of recents the process can be brought
        // back without a visible activity (accessibility service or built-in helper), and the task
        // removal took the microphone service with it. Put the listener back if the switch is on;
        // Android may still refuse a background microphone start, in which case the next visible
        // start retries.
        if (!quit) com.hmx.assistant.voice.wake.WakeListenService.restore(this)
        // Real implementation of the built-in assistant, and start watching the assistant (MAX After the process starts, the assistant that is still alive will hand over by itself Binder)
        phone.shellManager.start()
        // Supplement several capabilities that are turned on by default as soon as the connection is available
        phone.recovery.start()
        // Tell the built-in assistant: MAX Do you want to pull it up after being killed (you only need to pull it up when the capsule is always displayed or there are tasks running; not during exit)
        com.hmx.assistant.cap.phone.setup.RestoreWishSync(
            phone.hub, flags.capsuleModeChanges(), taskState.busy, flags.handsFreeWakeChanges(),
            phone.recoverySettings.consent,
            phone.recovery.accessibility,
            // Completely exiting or pausing MAX: will not allow the assistant to pull up MAX
            kotlinx.coroutines.flow.combine(flags.quitChanges(), com.hmx.assistant.settings.MaxPause.get(this).state) { q, p -> q || p },
        ).start()
        // The changes left during the last abnormal exit (App were muted) are restored here
        scope.launch { taskRecovery.recover() }
        // The operation that was not completed when the last process was killed: mark it as interrupted now and notify it, and wait for the task to be served.
        if (!quit) runRecovery.recover().let { if (it.isNotEmpty()) Log.w("MaxTask", "${it.size} runs interrupted by process restart") }
        // Monitoring is resumed when the user has bound and opened the WeChat channel; during the complete exit period, all operating entrances will uniformly refuse to re-start.
        wechat.ensureRunning()
        if (flags.proactive()) proactive.start(paused = quit)
        // Check the device time zone first; the alarm will not be scheduled during exit and will be rescheduled when reopening.
        if (!quit) scope.launch(Dispatchers.IO) { runCatching { TriggerRuntime.syncTimeZone(this@MaxApp); TriggerRuntime.rearm(this@MaxApp) } }
        // Automatic archiving: Conversations with no new messages for a long time are archived (run only when enabled in the settings); during exit, wait until the next time you open it to replenish it.
        if (!quit) autoArchiveNow()
        // Run the "Connect via USB script for the computer; by the way, clear the USB connection information left behind by the last boot.
        scope.launch(Dispatchers.IO) { runCatching { mcp.writeUsbScript() }.onFailure { Log.w("MaxMcp", "cannot write USB script", it) } }
        // Empty shell entries left behind by being killed halfway through the last export.
        scope.launch { runCatching { ShareExporter(this@MaxApp).cleanPending() } }
        // The empty shell entry left behind when I was killed halfway through the last time I saved it to the music library.
        scope.launch { runCatching { com.hmx.assistant.cap.audio.AudioExporter(this@MaxApp).cleanPending() } }
        scope.launch { runCatching { com.hmx.assistant.media.AudioShareExporter(this@MaxApp).cleanPending() } }
        // The last photo album I saved was an empty shell entry left after I was killed halfway through writing it.
        scope.launch { runCatching { com.hmx.assistant.cap.image.ImageExporter(this@MaxApp).cleanPending() } }
        // The last time I shared pictures and videos, I copied them half way through and was killed, leaving an empty shell entry.
        scope.launch { runCatching { com.hmx.assistant.media.ShareFileExporter(this@MaxApp).cleanPending() } }
        // The last empty entry in the video library that was half-written and killed.
        scope.launch { runCatching { com.hmx.assistant.media.VideoExporter(this@MaxApp).cleanPending() } }
        // Upload a copy of the web page left by the last process
        scope.launch { runCatching { WebFiles.clearStale(this@MaxApp, SandboxDirs(this@MaxApp).gate) } }
        // Copy of video playback left by the last process
        scope.launch(Dispatchers.IO) { runCatching { java.io.File(cacheDir, VIDEO_PLAY_DIR).deleteRecursively() } }
        // The generated video that was halfway downloaded during the last process
        scope.launch(Dispatchers.IO) { runCatching { java.io.File(cacheDir, com.hmx.assistant.media.AndroidVideoGenerationPort.CACHE_DIR).deleteRecursively() } }
        // After the update has been installed, click the installation package under the About page.
        scope.launch(Dispatchers.IO) { runCatching { apkUpdater.dropInstalled() } }
        // The operating environment is not ready (first startup, after MAX upgrade) and is prepared in the background, not connected to the Internet, and invisible to users.
        if (!quit) RuntimePreparer.ensure(this)
        // When the sandbox is ready (ready at startup, or just installed), check the skill directory once: App The scripts brought by the update can be used immediately
        scope.launch {
            SandboxState.get(this@MaxApp).status.first { it is SandboxStatus.Ready }
            val state = SandboxState.get(this@MaxApp)
            runCatching { SkillsSync.sync(SandboxDirs(this@MaxApp)) { state.status.value is SandboxStatus.Ready } }
        }
    }

    /**
     * According to the settings, conversations with no new messages for a long time are archived: run once when starting, and run once when the number of days is changed in the settings.
     * The conversation that is running the task and the conversation that the user is watching at the moment will not move; if a new round of writing comes in later, the archive will be automatically cancelled.
     */
    fun autoArchiveNow() {
        val days = FeatureFlags.get(this).autoArchiveDays()
        if (days <= 0) return
        scope.launch(Dispatchers.IO) {
            runCatching {
                AutoArchive.run(
                    conversations, days,
                    running = taskState.activeConversations.value,
                    currentId = (conversations.currentChat() as? CurrentChat.Open)?.id,
                    isRunning = { it in taskState.activeConversations.value },
                )
            }.onFailure { Log.w("MaxChat", "could not auto archive conversations", it) }
        }
    }

    /** One-time legacy voice migration; builds the read-only snapshot without initializing [calls]. */
    private fun migrateLegacyVoice() {
        val environment = com.hmx.assistant.voice.model.VoiceModelEnvironment.get(this)
        val source = com.hmx.assistant.voice.model.LegacyVoiceSnapshotSource {
            val profileStore = com.hmx.assistant.calls.CallVoiceProfileStore.create(this)
            val activeProfileId = com.hmx.assistant.calls.CallSettings.create(this).state.value.activeVoiceProfileId
            com.hmx.assistant.voice.model.LegacyVoiceSnapshot(
                speech = speech.legacySnapshot(),
                tts = voiceSettings.legacySnapshot(),
                realtime = profileStore.legacySnapshot(activeProfileId),
            )
        }
        environment.migrateLegacy(source)
    }

    /** The user reopens MAX: to make up for the startup work that was skipped when exiting (see [com.hmx.assistant.MaxQuit]). */
    fun resumeAfterQuit() {
        runRecovery.recover()
        RuntimePreparer.ensure(this)
        autoArchiveNow()
        mcp.ensureRunning()
        wechat.ensureRunning()
        if (FeatureFlags.get(this).proactive()) proactive.start(paused = false)
        scope.launch(Dispatchers.IO) {
            runCatching {
                TriggerRuntime.syncTimeZone(this@MaxApp)
                TriggerRuntime.rearm(this@MaxApp)
            }.onFailure { Log.w("MaxTrigger", "could not restore schedules after quit", it) }
        }
    }
}

/** The playback copy directory (under cacheDir when the chat video card is clicked); corresponds to res/xml/video_playback_files.xml. */
private const val VIDEO_PLAY_DIR = "videoplay"
