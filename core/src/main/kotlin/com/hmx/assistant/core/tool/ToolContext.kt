package com.hmx.assistant.core.tool

import com.hmx.assistant.core.safety.gate.ConfirmationRequest
import com.hmx.assistant.core.learn.knowledge.GuideCatalog
import com.hmx.assistant.core.learn.memory.Change
import com.hmx.assistant.core.learn.memory.MemoryStore
import com.hmx.assistant.core.learn.memory.ProfileStore
import com.hmx.assistant.core.learn.memory.UserUtterances
import com.hmx.assistant.core.screen.vision.ImageOps
import com.hmx.assistant.core.screen.vision.VisionService
import com.hmx.assistant.core.screen.visual.Shots
import com.hmx.assistant.core.capability.CapabilityKey
import com.hmx.assistant.core.learn.knowledge.BundledScripts
import com.hmx.assistant.core.trigger.Scheduled
import com.hmx.assistant.core.trigger.TriggerDefinition
import com.hmx.assistant.core.trigger.ScheduleAdmin
import com.hmx.assistant.core.run.ChildRunHost
import com.hmx.assistant.core.run.RunSpec

/** The configuration of this task (model, skills, memory, switches); the respective ports and switches of the abilities are in the abilities. */
internal class ToolConfig(
    val visionEnabled: Boolean,
    val skills: GuideCatalog?,
    val recordFrames: Boolean,
    val vision: VisionService?,
    val inlineScreen: Boolean,
    /** Element priority: readable pages do not send screenshots to the main model, and automatically add pictures when they cannot be read. */
    val adaptiveVision: Boolean,
    val memory: MemoryStore?,
    val profile: ProfileStore?,
    val utterances: UserUtterances?,
    val conversationId: String?,
    val imageOps: ImageOps?,
    /** Save a scheduled task and indicate whether it can be on time (see [Scheduled]). */
    val scheduleTrigger: ((TriggerDefinition) -> Scheduled)? = null,
    val scheduleAdmin: ScheduleAdmin? = null,
    val runSpec: RunSpec? = null,
    val childHost: ChildRunHost? = null,
    /** The screen sent by the user in this conversation; view_user_screen will not be provided if there is none. */
    val userScreens: com.hmx.assistant.core.screen.user.UserScreenSource? = null,
    /** The user's personal skills; skill_save will only be provided if given (and there is a skill catalog and what the user said this time). */
    val personalSkills: com.hmx.assistant.core.learn.skills.PersonalSkills? = null,
    /** Change MAX to the whitelist entry set by yourself; when it is empty (the user does not allow it), settings_list and settings_set will not be provided. */
    val selfConfig: com.hmx.assistant.core.self.SelfConfig? = null,
    /** Saved run record; provided history_read when this conversation has previously recorded a run. */
    val runRecords: com.hmx.assistant.core.run.record.RunRecords? = null,
    /** Web search configured and enabled by the user; does not provide web_search when empty. */
    val webSearch: com.hmx.assistant.core.search.WebSearch? = null,
    /** Read MAX own status; only for mobile phones with user UI main tasks. */
    val self: com.hmx.assistant.core.self.SelfPort? = null,
    /** Operate MAX own interface/files/notifications/clipboard; only given when the user turns on "Allow MAX to operate own interface". */
    val selfOperate: com.hmx.assistant.core.self.SelfPort? = null,
    /** Save a captured PNG in this task's workspace; screen tools do not depend on the sandbox capability. */
    val saveScreenshot: (suspend (String, ByteArray) -> String)? = null,
    /** Cross-session task summary; provided only if given task_memory_search / task_memory_timeline / task_memory_step. */
    val taskMemory: com.hmx.assistant.core.learn.memory.TaskMemoryStore? = null,
    /** The original notices of these two days and the saved summaries of each day, week, and month (saved by the initiative) will be provided upon request notices_read. */
    val notices: com.hmx.assistant.core.proactive.NoticeSource? = null,
    /** Optional semantic embedder for hybrid memory retrieval. Null means BM25-only fallback. */
    val memoryEmbedder: com.hmx.assistant.core.learn.memory.MemoryEmbedder? = null,
    /** Local embedding cache keyed by memory id + semantic key. */
    val memoryEmbeddings: com.hmx.assistant.core.learn.memory.MemoryEmbeddingCache? = null,
)

/** Memory writes that are not accepted according to the rules in a task will not be counted as consecutive failures until this many; any more will be counted as normal (see [ToolContext.noteMemoryRefusal]). */
internal const val MAX_QUIET_MEMORY_REFUSALS = 12

/**
 * Things shared when the tool is executed: configuration, verification materials, things put in by capabilities ([get]), and a small amount of status across tools (rejected payment declarations, allowed links to be opened...).
 * The tool itself is stateless, everything is taken from here. The screen reading status with the interface capability is also put in and is accessed from the interface status side.
 */
internal class ToolContext(
    val config: ToolConfig,
    val evidence: EvidenceLog,
    /** A statement of all tools that may be provided by this task (the page script looks for tools by action). */
    val tools: ToolIndex,
    /** The ability to run skill scripts; not available for null. */
    val scripts: BundledScripts?,
    val shots: Shots,
) {
    /** Full guidance for a tool name, set by the registry; the compact definitions sent in a request point here. */
    var toolHelp: ((String) -> String?)? = null
    private val parts = HashMap<CapabilityKey<*>, Any>()

    /** The ability is what is put in at the beginning of the mission; not put in as null. */
    @Suppress("UNCHECKED_CAST")
    operator fun <T : Any> get(key: CapabilityKey<T>): T? = parts[key] as T?

    operator fun <T : Any> set(key: CapabilityKey<T>, value: T) { parts[key] = value }

    /** The latest rejected payment declaration; when taking over the payment, make up for the goods and amounts not written in the model. */
    var refusedPay: ConfirmationRequest? = null
    /** Whether this task has been successfully opened App; if not, the checker knows that there is no screen to compare. */
    var appOpened = false
    /** The number of this call; the actions in the page script are numbered according to this number. */
    var callId = ""
    /** Which external MCP connector (the name in the configuration) went to this call; only when the distribution enters the MCP operation, it is not empty, and the running record is entered. */
    var mcpConnector: String? = null
    /** MCP is notified once at the beginning of the call (the interface marks the task as "Calling X MCP"); the returned closure is recovered at the end of the call. */
    var onMcpCallStarted: ((String) -> (() -> Unit))? = null
    /** The actions in the tools (page scripts) that do not move the interface are returned to the execution entrance through it; if the read-only call is not given in the test, the actions in it will not be executed. */
    var sub: SubActions? = null
    /** The current consent of the own tool; use AgentLoop to connect the path waiting for the user's answer, and replace it with a fake implementation in the test. */
    var ask: AskPort? = null
    /** This task has sent several self-notifications (limit 3 per task). */
    var selfNotifies = 0
    /** This task has been completed several times with user browser actions (open/search/log in, each task is limited to 5 times). */
    var selfBrowserOps = 0
    /** The round in which this call is made (the "N step" of the loop). */
    var currentStep: Int
        get() = shots.step
        set(v) { shots.step = v }

    /** The links to the models are given in the reference materials; open_link without action can only open these (uri must be consistent with the package name). */
    val allowedLinks = mutableSetOf<Pair<String, String?>>()

    private val saved = mutableListOf<Change>()
    val savedChanges: List<Change> get() = synchronized(saved) { saved.toList() }
    fun noteSaved(c: Change) = synchronized(saved) { saved += c }

    /** The most recent stable number returned by memory_search; null means that this task has not been searched yet, and an empty list means that it cannot be searched recently. */
    @Volatile private var memoryCandidates: List<String>? = null
    fun noteMemorySearch(ids: List<String>) { memoryCandidates = ids }
    fun memorySearchCandidates(): List<String>? = memoryCandidates

    private val memoryRefusals = mutableSetOf<String>()
    /**
     * Remember to write a memory that is not accepted according to the rules; returning this time does not count as "just a reply, not counted as a continuous failure": do not accept this item for the first time,
     * And there are not more than [MAX_QUIET_MEMORY_REFUSALS] items that are not accepted for this task. The same item is mentioned again as it is (I said in the reply not to try again), or the person who did not accept it saved too much,
     * Just count failures as usual and leave it to the guard who has failed continuously to stop - there is no limit on the number of steps by default on the mobile phone, so you can't expect to cover the upper limit of steps.
     */
    fun noteMemoryRefusal(key: String): Boolean =
        synchronized(memoryRefusals) { memoryRefusals.add(key) && memoryRefusals.size <= MAX_QUIET_MEMORY_REFUSALS }

    /** The actual effect of the tool called this time will be reported by the distributor (effect): "No change". In terms of effect, there is no further prompt here. */
    var reportsEffect = false

    /** The ability in this call is the time when the rhythm is intentionally stopped (see [ToolExecution.waitMs]); the ability is incremented when it stops, and the result is handed in after each clearing of the dispatcher call. */
    var pacedWaitMs = 0L

    /** When staying in this call, the page scrolled a few times (see [com.hmx.assistant.core.screen.uistate.IdleScroll]); like [pacedWaitMs], it is cleared every time it is called and only the running record is entered. */
    var idleScrolls = 0
}

/** The declaration fields written by the model are truncated so that they can be displayed as they are on the interface. */
internal fun capField(s: String): String = s.trim().let { if (it.length <= CONFIRM_FIELD_MAX) it else it.take(CONFIRM_FIELD_MAX - 1) + "…" }
