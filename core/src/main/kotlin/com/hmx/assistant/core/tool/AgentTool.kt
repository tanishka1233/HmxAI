package com.hmx.assistant.core.tool

import com.hmx.assistant.core.screen.observation.Observation
import com.hmx.assistant.core.safety.gate.GateTarget
import com.hmx.assistant.core.action.Risk as ApprovalRisk
import kotlinx.serialization.json.JsonObject

/**
 * The tool itself declares what it will do to the outside world.
 * Read: Read-only (read screen, read web page, check memory, report failure), read-only calls can be made directly;
 * Write:Changing the screen, page or sandbox can only be done through the execution entry;
 * External: In addition to changing the interface, it is also possible to issue, pay, and submit according to the target element (the determination of irreversibility depends on its target).
 */
enum class Risk { Read, Write, External }

/** Entry tool: [Opens] expands its group after being called; [Alone] alone is enough (listing App, reading the text of a URL), the call does not expand. */
enum class Entry { Opens, Alone }

/** Can it be done at the same time as other calls? The default is one at a time. */
enum class Concurrency { Serial, ParallelSafe }

/**
 * What action does the tool do? Where judgments are made based on actions (guarding, cropping, routes, batches, model division of labor...) all look at it, not the tool name;
 * On-screen actions and screen reading each have a tool with the same verb on several interfaces.
 */
enum class Verb {
    Observe, ListElements, Query, Collect, PhoneRun, DoEach, PhoneFind, PhoneExtract, PhoneDialog, PhoneEvent, PhoneGesture, PhoneCommand, Screenshot, ViewPastScreens, ViewUserScreen, Describe, FindVisually, Diagnose,
    Tap, TypeText, ClearText, Scroll, Swipe, Back, PressKey,
    ListApps, LaunchApp, OpenLink, ShareText, ShareAudio, ShareImage, ShareVideo, AppAfterTask, SmsLogin,
    SetAlarm, SetTimer, ShowAlarms, AddCalendarEvent, BulkAddCalendarEvents, SetWheel,
    Navigate, ReadPage, EvaluateJs, SiteCommand, Tabs, Downloads, Upload, SiteMode, Script, Interact, Capture, WaitFor, KeepOpen,
    RunCommand, RunBundledScript, PluginScript, ReadFile, WriteFile, SearchFiles, ShareFile, ViewImage, ListFolderFiles,
    ListDeviceFiles, CopyDeviceFile, SearchDeviceFiles, ListDeviceDirectoryHints, UpdateDeviceDirectoryDescription,
    AudioGenerate, AudioSave, AudioTranscribe, Speak,
    ImageGenerate, ImageEdit, ImageSave,
    VideoFrames, VideoInfo, VideoSave, VideoGenerate,
    RootCommand,
    CallState, CallDial, CallAnswer, CallHangup, CallTakeover,
    Wait, AskUser, RequestConfirmation, HandToUser, HandleObstacle, EndNotDone,
    KnowledgeSearch, KnowledgeRead, SkillSearch, SkillRead, SkillSave, MemorySearch, MemorySave, MemoryEdit, ProfileEdit, HistoryRead, NoticesRead, WebSearch, WechatSendOwner,
    TaskMemorySearch, TaskMemoryTimeline, TaskMemoryStep,
    ScheduleTask,
    SpawnAgent, SettingsList, SettingsSet,
    SelfStatus, SelfOpenScreen, SelfOpenFile, SelfNotify, SelfCopy,
    SelfOpenBrowser, SelfSearch, SelfSites, SelfLogin, SelfConfirmLogin, SelfFavorites, SelfUserPage,
    Help,
}

/** Tool declarations retrieved by name. */
interface ToolInfo {
    val name: String
    val verb: Verb
    /** The capabilities are id; the core's own tools are null. */
    val capability: String?
    /** Multiple steps can be entered at once (do_steps). */
    val batchable: Boolean
    /** Record it and replay it through the experience route. */
    val routable: Boolean
    /** It is said on the interface; when it is not available, the tool name is displayed. */
    val label: String?
    /** In the sandbox, `mika phone <operation>` can call it (phone capabilities whose result is text); everything else is always rejected. */
    val sandboxCallable: Boolean get() = false
}

/**
 * Search tool declarations by name; unknown names are null. [former] Recognize the name before the name change as the current name (used when reading old running records, see LegacyNames);
 * [names] Only the currently registered name.
 */
class ToolIndex(tools: Collection<ToolInfo>, private val former: (String) -> String? = { null }) {
    private val byName: Map<String, ToolInfo> = tools.associateBy { it.name }

    val names: Set<String> get() = byName.keys

    operator fun get(name: String?): ToolInfo? = name?.let { byName[it] ?: former(it)?.let(byName::get) }

    fun verb(name: String?): Verb? = get(name)?.verb

    /** The name of the tool that performs this action: [capability]. If it is given, only the one with that ability will be found (the core tool is the group of null). If it is not given, the one registered first will be used. */
    fun nameOf(verb: Verb, capability: String? = null): String? =
        byName.values.firstOrNull { it.verb == verb && (capability == null || it.capability == capability) }?.name

    /** Screen capabilities [from] What is the name of the tool in the [to] set that does the same action? There is no null. */
    fun counterpart(name: String, to: String): String? = get(name)?.let { nameOf(it.verb, to) }
}

/**
 * A tool: definition (name, description, parameters) + declared risk + execution. New tool = Add an implementation and register it in the corresponding capability. The distributor does not know the specific tool.
 * The status is in [ToolContext], and the tool itself has no status.
 */
internal interface AgentTool : ToolInfo {
    val def: ToolDef
    override val capability: String? get() = null
    override val batchable: Boolean get() = false
    override val routable: Boolean get() = false
    override val label: String? get() = null
    /** Do not move the screen (sandbox type): However, the screen is locked and the screen guard is not entered. The pictures in the results are files and not screen images. */
    val offScreen: Boolean get() = false
    val risk: Risk
    /** A read tool may have an optional write mode; that invocation must use the execution entry point. */
    fun readOnly(args: JsonObject): Boolean = readOnly
    /** Non-interface capabilities can declare approval risks directly; interface tools are still judged by the target and current observation. */
    val approvalRisk: ApprovalRisk? get() = null
    /** The approval risk declared according to the parameters of this call (some calls of the same tool require it, and some do not, such as the root command); the default is the same as [approvalRisk]. */
    fun approvalRisk(args: JsonObject): ApprovalRisk? = approvalRisk
    val concurrency: Concurrency get() = Concurrency.Serial
    /** Irreversible judgment depends on the target of this call; External tools must be given, and the rest are null (no judgment). */
    val gateTarget: GateTarget? get() = null
    /** If you don't move the interface, the actions inside it will be returned one by one through the execution entrance (page script): However, the lock screen level cannot be called as a read-only call. */
    val composite: Boolean get() = false
    /**
     * The ability group also provides an entrance when closed (see [ToolGroups]): use a short description (prompts/entries/< tool name>.md) when closed; full guidance remains available through tool_help after expansion.
     * The entry is not null.
     */
    val entry: Entry? get() = null
    /** It is a general tool that does not belong to any ability and is only provided when the groups with screens are expanded (taking over, reporting obstacles, and reviewing the screen). */
    val withScreens: Boolean get() = false
    /**
     * If you cancel the call, nothing will be lost (just wait, or just ask to see the diagram model, without moving the interface): cancel as soon as the user interrupts,
     * The result is reported as [com.hmx.assistant.core.run.SKIPPED_FOR_NEW_MESSAGE]. The model reads this sentence first and adjusts it again if necessary.
     */
    val yieldsToSteer: Boolean get() = false

    override val name: String get() = def.name
    /** Definition sent to the model; according to this task there are several additional parameters of the tool (surface) to overwrite it. */
    fun def(ctx: ToolContext): ToolDef = def
    /** Indicate which file it comes from (prompts/tools/<file>.md); the default name is the same, and it is written separately when several tools share a template. */
    val promptFile: String get() = name
    val description: String get() = def.description
    /** Parameters JSON schema (the one sent to the model). */
    val params: String get() = def.spec().parametersJsonSchema

    /**
     * Which screen this call works on (screen capability id): the screen tool is the own screen; it refers to which screen is determined by the parameters of the general tool to see the parameters; the rest are null (unchanged).
     * Based on this, the dispatcher remembers which screen it is operating on before calling.
     */
    fun aimAt(o: JsonObject): String? = capability

    /** Whether this task can be called (look at the configuration: whether there is a graph model, skill catalog, web port...). */
    fun available(ctx: ToolContext): Boolean = true

    /** Whether to enter the tool list sent to the model at this time; the default is the same as [available]. */
    fun offered(ctx: ToolContext): Boolean = available(ctx)

    suspend fun execute(a: Args, ctx: ToolContext): ToolExecution

    /** After success, the result will include the screen after the action (when the screen with the action is on), and a separate frame of the main model that can be viewed. */
    val showsScreenAfter: Boolean get() = false

    /**
     * Actions that change the interface (click, enter, clear, key, return, slide...): The distributor looks at the screen (element table + screen) before and after the action,
     * Write the actual effect into the effect field of the result (see ActionEffect on the interface status side). Only reads the screen, no other actions are taken.
     */
    val reportsEffect: Boolean get() = false

    /** Enter the action list (actions that will change what or where to go in mobile phones, web pages, and sandboxes); [wideTarget] make the object longer. */
    val logged: Boolean get() = false
    val wideTarget: Boolean get() = false
    /** The object written in the action list; when writing the name of the element by number, take the latest screen read of this screen from [ctx]. */
    fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? = null
    /** The input text written in the action list (only when you are sure it is not a password box). */
    fun logTyped(o: JsonObject, r: ToolExecution): String? = null

    /**
     * The model in the result may be referenced in the final answer and executed without any other observations (which web page was opened, the output of the command...); the dispatcher combines them with the results in the result.
     * [ToolExecution.observations] Record the verification materials together. [log] contains a small amount of cross-tool status (listed App names, written files).
     */
    fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> = emptyList()
}

/** Tools that will change the status of the screen and page: pass the lock screen/pause level. Following the stated risks, non-screen and page scripts are not among them. */
internal val AgentTool.writesScreen: Boolean get() = risk != Risk.Read && !offScreen && !composite

/** Can read-only calls be made: read-only, move the screen (there are guards for those that don’t move the screen), and not page scripts. */
internal val AgentTool.readOnly: Boolean get() = risk == Risk.Read && !offScreen && !composite
