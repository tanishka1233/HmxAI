package com.hmx.assistant.core.assembly

import com.hmx.assistant.core.agent.CoreSections
import com.hmx.assistant.core.agent.DO_STEPS_TOOL
import com.hmx.assistant.core.cap.phone.AppPacing
import com.hmx.assistant.core.cap.phone.AppTempo
import com.hmx.assistant.core.cap.phone.PHONE
import com.hmx.assistant.core.cap.phone.PhoneCapability
import com.hmx.assistant.core.cap.root.RootCapability
import com.hmx.assistant.core.cap.root.RootGroup
import com.hmx.assistant.core.cap.root.RootPort
import com.hmx.assistant.core.cap.sandbox.SandboxCapability
import com.hmx.assistant.core.cap.sandbox.SANDBOX
import com.hmx.assistant.core.cap.sandbox.SANDBOX_BUDGET_MS
import com.hmx.assistant.core.cap.sandbox.SandboxGroup
import com.hmx.assistant.core.cap.sandbox.SandboxPort
import com.hmx.assistant.core.cap.sandbox.FolderFileImporter
import com.hmx.assistant.core.cap.devicefiles.DEVICE_FILES
import com.hmx.assistant.core.cap.devicefiles.DeviceFilesCapability
import com.hmx.assistant.core.cap.devicefiles.DeviceFilesGroup
import com.hmx.assistant.core.cap.web.WEB
import com.hmx.assistant.core.cap.web.WebCapability
import com.hmx.assistant.core.cap.web.WebGroup
import com.hmx.assistant.core.cap.web.WebPort
import com.hmx.assistant.core.screen.uistate.IdleScroll
import com.hmx.assistant.core.cap.web.PagePacing
import com.hmx.assistant.core.screen.uistate.PlacePace
import com.hmx.assistant.core.cap.mcp.McpConnection
import com.hmx.assistant.core.tool.PluginCapability
import com.hmx.assistant.core.tool.PluginScriptTool
import com.hmx.assistant.core.tool.PluginToolSpec
import com.hmx.assistant.core.tool.ScriptRunner
import com.hmx.assistant.core.general.GeneralGroup
import com.hmx.assistant.core.learn.knowledge.GuideCatalog
import com.hmx.assistant.core.learn.memory.MemoryStore
import com.hmx.assistant.core.run.record.RunRecords
import com.hmx.assistant.core.learn.memory.ProfileStore
import com.hmx.assistant.core.learn.memory.UserUtterances
import com.hmx.assistant.core.learn.skills.PersonalSkills
import com.hmx.assistant.core.screen.uistate.ScreenPort
import com.hmx.assistant.core.tool.AgentTool
import com.hmx.assistant.core.tool.LegacyNames
import com.hmx.assistant.core.tool.ToolConfig
import com.hmx.assistant.core.tool.ToolDispatcher
import com.hmx.assistant.core.tool.ToolIndex
import com.hmx.assistant.core.screen.vision.ImageOps
import com.hmx.assistant.core.screen.vision.VisionService
import com.hmx.assistant.core.workspace.WorkspacePathCheck
import com.hmx.assistant.core.run.RunId
import com.hmx.assistant.core.run.RunSpec
import com.hmx.assistant.core.run.Attendance
import com.hmx.assistant.core.run.RunOrigin
import com.hmx.assistant.core.trigger.Scheduled
import com.hmx.assistant.core.trigger.TriggerDefinition
import com.hmx.assistant.core.trigger.ScheduleAdmin
import com.hmx.assistant.core.run.ChildRunHost
import com.hmx.assistant.core.screen.user.UserScreenSource
import java.io.File

private val helperFileTools = DeviceFilesGroup.withSearchAndCopy(searchAndCopyTools(DEVICE_FILES))

/**
 * A tool for one task: equipped with three capabilities and core tools: mobile phone, web page, and sandbox. This is the only place where several abilities are recognized simultaneously.
 * Capabilities that are not provided with ports are still installed (no tools are provided), and their tools can also be found when searching for declarations by name. root Command exception: If no port is given, it will not be installed at all.
 */
fun toolDispatcher(
    screen: ScreenPort,
    visionEnabled: Boolean = false,
    /** Read-only knowledge and skills directory; not provided when empty knowledge_search / knowledge_read / skill_search / skill_read. */
    skills: GuideCatalog? = null,
    /** When reading the screen, take another screenshot for the running record (the model that cannot see the picture also keeps the screenshot). */
    recordFrames: Boolean = false,
    /** Picture viewing model; when it is empty (there is no model that can view pictures in the settings), no visual tools are provided. */
    vision: VisionService? = null,
    /** Built-in browser; when empty, no web tools are provided, only the mobile interface. */
    web: WebPort? = null,
    /** Workspace path checking for web page uploads (normalization, symbolic link resolution is done by app side). */
    workspacePath: ((String) -> WorkspacePathCheck)? = null,
    /** The rhythm of reading web pages page by page (complementary pause before page change, see [PagePacing]); the default is not equal. */
    webPacing: () -> PagePacing = { PagePacing.Off },
    /** The website's browsing speed requirements (by host name); the default is pace in the site knowledge [skills]. */
    webPlacePace: (String) -> PlacePace = { host -> PlacePace.of(skills?.sitePace(host)) },
    /** When the web page stays, gently scroll the page a few times (see [IdleScroll]); do not scroll by default. */
    webIdleScroll: () -> IdleScroll? = { null },
    /** The rhythm of step-by-step operations in App (complement the pause before changing the action on the screen, see [AppPacing]); the default is not equal. */
    appPacing: () -> AppPacing = { AppPacing.Off },
    /** The actual operation rhythm of App (by package name, see [AppTempo]); the default is [skills] in App knowledge pace. */
    appTempo: (String) -> AppTempo = { pkg -> AppTempo.of(skills?.appPace(pkg)) },
    /** Which App limits browsing speed (by package name, screen count, upper limit); the default is the same as [appTempo] and App knowledge mark careful. */
    appCapped: (String) -> Boolean = { pkg -> PlacePace.of(skills?.appPace(pkg)) == PlacePace.CAREFUL },
    /** App Scroll gently a few times when staying on a new screen (see [IdleScroll]); do not scroll by default. */
    appIdleScroll: () -> IdleScroll? = { null },
    /** Stable numbering across reading screens: Screen reading gives the model number and s<N>, which is translated back to the port number before action. */
    stableRefs: Boolean = false,
    /** After the write operation is successful, wait for the interface to stabilize before reading another screen, and put the difference with the previous screen into the screen field of the result; implicit [stableRefs]. */
    inlineScreen: Boolean = false,
    /** A table of model elements is given first; drawings are automatically attached only when the element information is obviously insufficient. Action still brings back elemental changes. */
    adaptiveVision: Boolean = false,
    /** The speed-up switch deepLinks: provides tools for opening links. */
    deepLinks: Boolean = false,
    /** Memory; and [utterances] are both given before providing memory_search / memory_save / memory_edit. */
    memory: MemoryStore? = null,
    profile: ProfileStore? = null,
    /** What the user said this time, the citations of memory_save / memory_edit are checked accordingly; AgentLoop is added. */
    utterances: UserUtterances? = null,
    /** The conversation in which this mission is located; the source of recording it into memory. */
    conversationId: String? = null,
    /** Linux Sandbox; sandbox tool is provided when the device supports it (the tool call will wait for it when it is not ready). */
    sandbox: SandboxPort? = null,
    /** The workspace of this task (dialog ID). */
    workspace: () -> String = { "default" },
    /** When the sandbox starts running a command or script (the task card displays "Sandbox:..."). */
    onSandboxCommand: (String) -> Unit = {},
    /** The progress reported by `mika progress` in the sandbox. */
    onSandboxProgress: (String) -> Unit = {},
    /** The sandbox tool is waiting for the running environment to be ready (the task card shows "Preparing"). */
    onSandboxPreparing: () -> Unit = {},
    /** When starting to run the skill script; if not, press [onSandboxCommand] to report. */
    onSandboxScript: ((String) -> Unit)? = null,
    /** How long the sandbox command in this task can run in total (Settings › Gear when working); default [SANDBOX_BUDGET_MS]. */
    sandboxBudgetMs: Long = SANDBOX_BUDGET_MS,
    /** The pictures sent to the main model are uniformly encoded; when empty, they are sent as they are. */
    imageOps: ImageOps? = vision?.ops,
    /** Deployment constraints allow capabilities; old callers do not still get today's tools when passed. */
    runSpec: RunSpec = RunSpec(RunId("legacy"), "legacy", "legacy"),
    /** All external MCP endpoints connected to this task (regardless of source, the caller puts them together in one place); each becomes a capability, distinguished by serverId. */
    mcpServers: List<McpConnection> = emptyList(),
    /** Save a scheduled task and indicate whether it can be on time (see [Scheduled]). */
    scheduleTrigger: ((TriggerDefinition) -> Scheduled)? = null,
    scheduleAdmin: ScheduleAdmin? = null,
    childHost: ChildRunHost? = null,
    /** The screen sent by the user in this conversation; view_user_screen was given this time or when the screen was brought in during previous rounds. */
    userScreens: UserScreenSource? = null,
    /** The user's personal skills; and [skills], [utterances] will be provided before skill_save (the user writes down or changes a personal skill when requested). */
    personalSkills: PersonalSkills? = null,
    /** Change MAX to the whitelist entry set by yourself; when it is empty, settings_list and settings_set will not be provided (see [SelfConfig]). */
    selfConfig: com.hmx.assistant.core.self.SelfConfig? = null,
    /** Saved running records; provided history_read (check what was read in previous rounds) if this conversation has previously been run in rounds. */
    runRecords: RunRecords? = null,
    /** Sound generation/save; when empty, the audio capability is not installed (the sound model is not configured or the user does not open it). */
    audio: com.hmx.assistant.core.cap.audio.AudioPort? = null,
    /** Users are allowed to save audio to the music library; default is off. */
    audioSaveEnabled: Boolean = false,
    /** Whether to ask the user before each save; asked by default. */
    audioAskBeforeSave: Boolean = true,
    /** User allows model to actively speak; default is off. */
    audioSpeakTool: Boolean = false,
    /** Video viewing/save; when empty, the video capability will not be installed. */
    video: com.hmx.assistant.core.cap.video.VideoPort? = null,
    /** Video generation; video_generate is not provided when empty. */
    videoGeneration: com.hmx.assistant.core.cap.video.VideoGenerationPort? = null,
    /** A maximum of several videos are generated per task. */
    videoMaxPerTask: Int = 1,
    /** Default duration/frame/definition when video generation is not specified (from user settings). */
    videoDurationSec: Int = 5,
    videoAspect: String = "16:9",
    videoResolution: String = "720p",
    /** Fixed audio transcoding port; no transcoding capability is installed when it is empty and [transcribeProvider] is not given. */
    transcribe: com.hmx.assistant.core.cap.transcribe.TranscribePort? = null,
    /** With the current STT selection, dynamically parse and transcribe the port; both directory and execution are rechecked, and other states within the task are not reconstructed. */
    transcribeProvider: (() -> com.hmx.assistant.core.cap.transcribe.TranscribePort?)? = null,
    /** Picture generation/modification/save in album; when empty, the picture ability is not installed (the picture model is not configured or the user does not open it). */
    image: com.hmx.assistant.core.cap.image.ImagePort? = null,
    /** Users are allowed to save pictures to photo albums; default is off. */
    imageSaveEnabled: Boolean = false,
    /** Whether to ask the user before each save; asked by default. */
    imageAskBeforeSave: Boolean = true,
    /** Each task can generate a maximum number of pictures; after exceeding the number, the tool will reject it without spending the service provider’s money. */
    imageMaxPerTask: Int = 8,
    /** Run the command as root (only if the user has turned on "Allow MAX to execute root commands" on the root phone); when it is empty, the root tool will not be registered. */
    root: RootPort? = null,
    /** Universal web search configured and enabled by the user; when empty, the original browser search path is maintained. */
    webSearch: com.hmx.assistant.core.search.WebSearch? = null,
    /** Read MAX own status; only for mobile phones with user UI main tasks. */
    self: com.hmx.assistant.core.self.SelfPort? = null,
    /** Operate MAX own interface/files/notifications/clipboard; only given when the user turns on "Allow MAX to operate own interface". */
    selfOperate: com.hmx.assistant.core.self.SelfPort? = null,
    phoneCalls: com.hmx.assistant.core.calls.PhoneCallPort? = null,
    smsLogin: com.hmx.assistant.core.cap.phone.sms.SmsLoginPort? = null,
    /** Cross-session task summary; provided only if given task_memory_search / task_memory_timeline / task_memory_step. */
    taskMemory: com.hmx.assistant.core.learn.memory.TaskMemoryStore? = null,
    /** The original text of these two days' notifications and the saved summary of each day, week, and month (those that have been saved by active ability and qualified to be brought into the task) will be provided notices_read after being given. */
    notices: com.hmx.assistant.core.proactive.NoticeSource? = null,
    /** Device file accessible when user initiates task at UI. */
    deviceFiles: com.hmx.assistant.core.cap.devicefiles.DeviceFilesPort? = null,
    /** Deliver the task results to the WeChat exit bound by the machine owner; if it is empty (the task does not explicitly want to be sent to WeChat), wechat_send_owner will not be provided. When it is not bound, the exit is still there, and sending true reports is unavailable. */
    wechatOwner: com.hmx.assistant.core.cap.wechat.WechatOwnerPort? = null,
    /** The enabled plug-in tool (the name is spelled plugin_<id>_<name>); [pluginScriptRunner] is given before being put into the task. */
    pluginTools: List<PluginToolSpec> = emptyList(),
    /** The entry point for running plug-in scripts in the App process; when empty, the plug-in tool will not be registered. */
    pluginScriptRunner: ScriptRunner? = null,
    /** Where to put the temporary file of plug-in script parameters; App uses cacheDir, JVM uses java.io.tmpdir for testing. */
    pluginArgsDir: File = File(System.getProperty("java.io.tmpdir"), "mika-plugin-args"),
    /** Streams a document from a system-granted folder to this task's workspace. */
    folderFileImporter: FolderFileImporter? = null,
    /** Optional semantic embedder for hybrid memory retrieval. Null means BM25-only fallback. */
    memoryEmbedder: com.hmx.assistant.core.learn.memory.MemoryEmbedder? = null,
    /** Local embedding cache keyed by memory id + semantic key. */
    memoryEmbeddings: com.hmx.assistant.core.learn.memory.MemoryEmbeddingCache? = null,
): ToolDispatcher {
    val attendedUi = runSpec.provenance.origin == RunOrigin.Ui && runSpec.provenance.attendance != Attendance.Unattended
    val helper = deviceFiles?.takeIf { attendedUi && (runSpec.capabilities == null || DEVICE_FILES in runSpec.capabilities) }
    val screenshotStore = sandbox?.takeIf {
        it.status() !is com.hmx.assistant.core.cap.sandbox.SandboxStatus.Unsupported &&
            !runSpec.readOnly && runSpec.provenance.origin != com.hmx.assistant.core.run.RunOrigin.Child &&
            (runSpec.capabilities == null || "sandbox" in runSpec.capabilities)
    }?.let { com.hmx.assistant.core.cap.sandbox.WorkspaceScreenshots(it, workspace) }
    val config = ToolConfig(visionEnabled, skills, recordFrames, vision, inlineScreen, adaptiveVision, memory, profile, utterances, conversationId,
        imageOps, scheduleTrigger, scheduleAdmin, runSpec, childHost, userScreens, personalSkills, selfConfig, runRecords, webSearch, self, selfOperate,
        screenshotStore?.let { store -> { path, png -> store.save(path, png) } }, taskMemory = taskMemory, notices = notices,
        memoryEmbedder = memoryEmbedder, memoryEmbeddings = memoryEmbeddings)
    val providers: List<CapabilityProvider> = listOf(
        object : CapabilityProvider {
            override val id = PHONE
            override fun open(spec: RunSpec) = PhoneCapability(screen, deepLinks, appPacing(), appTempo, appCapped, appIdleScroll(), smsLogin)
        },
        object : CapabilityProvider {
            override val id = WEB
            override fun open(spec: RunSpec) = WebCapability(web, workspacePath, webPacing(), webPlacePace, webIdleScroll())
        },
        object : CapabilityProvider {
            override val id = SANDBOX
            override fun open(spec: RunSpec) = SandboxCapability(sandbox, workspace, visionEnabled,
                onSandboxCommand, onSandboxProgress, onSandboxPreparing, onSandboxScript,
                folderAccess = attendedUi && !spec.readOnly,
                folderFileImporter = folderFileImporter,
                // When both sources are available, the helper group already registers the shared tools.
                folderTools = if (helper == null) searchAndCopyTools(SANDBOX) else emptyList(),
                budgetMs = sandboxBudgetMs)
        },
        // When the port is empty, the entire capability will not be assembled (the task is not clearly sent to WeChat)
        object : CapabilityProvider {
            override val id = com.hmx.assistant.core.cap.wechat.WechatOwnerCapability.WECHAT_OWNER
            override fun open(spec: RunSpec) =
                wechatOwner?.let { com.hmx.assistant.core.cap.wechat.WechatOwnerCapability(it) }
        },
    ) + listOfNotNull(video?.let { port ->
        object : CapabilityProvider {
            override val id = com.hmx.assistant.core.cap.video.VIDEO
            override fun open(spec: RunSpec) = com.hmx.assistant.core.cap.video.VideoCapability(port, videoGeneration, videoMaxPerTask, videoDurationSec, videoAspect, videoResolution)
        }
    }) + listOfNotNull(if (transcribe != null || transcribeProvider != null) {
        object : CapabilityProvider {
            override val id = com.hmx.assistant.core.cap.transcribe.TRANSCRIBE
            override fun open(spec: RunSpec) = com.hmx.assistant.core.cap.transcribe.TranscribeCapability(transcribe, transcribeProvider)
        }
    } else null) + listOfNotNull(audio?.let { port ->
        object : CapabilityProvider {
            override val id = com.hmx.assistant.core.cap.audio.AUDIO
            override fun open(spec: RunSpec) = com.hmx.assistant.core.cap.audio.AudioCapability(port, audioSaveEnabled, audioAskBeforeSave, audioSpeakTool)
        }
    }) + listOfNotNull(image?.let { port ->
        object : CapabilityProvider {
            override val id = com.hmx.assistant.core.cap.image.IMAGE
            override fun open(spec: RunSpec) = com.hmx.assistant.core.cap.image.ImageCapability(
                port, imageSaveEnabled, imageAskBeforeSave, imageMaxPerTask,
            )
        }
    }) + listOfNotNull(root?.let { port ->
        object : CapabilityProvider {
            override val id = RootCapability.KEY.name
            override fun open(spec: RunSpec) = RootCapability(port)
        }
    }, phoneCalls?.let { port ->
        object : CapabilityProvider {
            override val id = "calls"
            override fun open(spec: RunSpec) = com.hmx.assistant.core.calls.PhoneCallsCapability(port, spec.threadId, spec.preauthorizedCallNumber)
        }
    }, helper?.let { port ->
        object : CapabilityProvider {
            override val id = DEVICE_FILES
            override fun open(spec: RunSpec) = DeviceFilesCapability(port, workspace, helperFileTools)
        }
    }, pluginScriptRunner?.takeIf { pluginTools.isNotEmpty() }?.let { runner ->
        object : CapabilityProvider {
            override val id = "plugin"
            override fun open(spec: RunSpec) = PluginCapability(pluginTools.map { PluginScriptTool(it, runner, pluginArgsDir) })
        }
    }) + mcpServers.map(::McpClientProvider)
    return RunAssembler(providers).assemble(runSpec, config, stableRefs, FORMER_PREFIX, RENAMED, RETIRED, MOVED)
}

/** The prefix of each ability tool name before the name change: there is no prefix for the mobile phone, and browser_ for the web page. */
private val FORMER_PREFIX = mapOf(PHONE to "", WEB to "browser_")
/** When the screen tool is renamed for the second time, the change in the verb part (previous → now) is the same for mobile phones and web pages. */
private val SCREEN_VERBS_MOVED = mapOf(
    "dump_elements" to "list_elements", "locate_on_screen" to "find_visually",
    "screen_description" to "describe", "check_screen" to "diagnose",
)

/** Except for the prefix, the rest has also been changed (current name → earliest name; the screen tool that was renamed for the second time was the earliest name shared by several screens). */
private val RENAMED = mapOf("web_wait_for" to "browser_wait") +
    SCREEN_VERBS_MOVED.flatMap { (old, now) -> listOf(PHONE, WEB).map { "${it}_$now" to old } }

/**
 * The entire name has been changed (previous name → current name). One is divided into two columns: knowledge and skills: when renaming the model, select according to parameters (see [LegacyNames.replacements]),
 * Write both the old names in the text.
 */
private val MOVED: Map<String, List<String>> = mapOf(
    "find_skills" to listOf("knowledge_search", "skill_search"),
    "skill_view" to listOf("knowledge_read", "skill_read"),
    "run_script" to listOf("run_bundled_script"),
    "report_barrier" to listOf("handle_obstacle"),
    "report_failure" to listOf("end_not_done"),
    "request_input" to listOf("ask_user"),
    "user_takeover" to listOf("hand_to_user"),
    "recall_screenshot" to listOf("view_past_screens"),
) + SCREEN_VERBS_MOVED.flatMap { (old, now) -> listOf(PHONE, WEB).map { "${it}_$old" to listOf("${it}_$now") } }

/** Removed and no replacement tool (previous name → how to do it now): In the past, the tool was used to deliver the results, but now the reply without the call is the answer. */
private val RETIRED = mapOf(
    "finish" to "reply to the user with your answer as text, without calling any tool",
    "phone_ask_app_ai" to "read the app's own screens yourself (asking an app's built-in AI assistant is no longer available)",
)

/** The tool name before the name change → the current name (used when reading old routes, running records, and personal skills). */
fun legacyNames(): LegacyNames =
    LegacyNames(knownTools(), FORMER_PREFIX, RENAMED, retired = RETIRED, moved = MOVED)

/** Statement of the tool used to read the running records: the old name written down before the name change is also recognized as the current tool (the actions and abilities are the same), and the old records and new ratings are the same. */
fun recordedTools(): ToolIndex = legacyNames().let { legacy -> ToolIndex(allTools()) { legacy.resolve(it) } }

/** MAX All possible tools provided, in the order in which they are issued to the model. */
internal fun allTools(): List<AgentTool> =
    GeneralGroup.tools + PhoneCapability.tools() + WebGroup.tools + SandboxGroup.tools + com.hmx.assistant.core.cap.audio.AudioGroup.tools + com.hmx.assistant.core.cap.transcribe.TranscribeGroup.tools + com.hmx.assistant.core.cap.image.ImageGroup.tools + com.hmx.assistant.core.cap.video.VideoGroup.tools + RootGroup.tools + com.hmx.assistant.core.calls.callAgentTools + helperFileTools + com.hmx.assistant.core.cap.wechat.wechatOwnerAgentTools

/** MAX A declaration of all possible provided tools. */
fun knownTools(): ToolIndex = ToolIndex(allTools())

/** MAX All possible tool names provided (the tool names mentioned in the skill document are checked against this). */
fun knownToolNames(): Set<String> = knownTools().names + DO_STEPS_TOOL
