package com.hmx.assistant.task

import android.os.IBinder
import android.util.DisplayMetrics
import com.hmx.assistant.browser.PageLoans
import com.hmx.assistant.cap.phone.a11y.LazyPhoneScreen
import com.hmx.assistant.cap.web.WebStack
import com.hmx.assistant.cap.web.WebTab
import com.hmx.assistant.core.device.access.AppAccessDenied
import com.hmx.assistant.core.agent.SpeedFlags
import com.hmx.assistant.core.cap.phone.AppPacePlan
import com.hmx.assistant.core.model.decision.DecisionModel
import com.hmx.assistant.core.learn.knowledge.GuideCatalog
import com.hmx.assistant.core.learn.knowledge.KnowledgeStore
import com.hmx.assistant.core.learn.memory.MemoryStore
import com.hmx.assistant.core.learn.memory.ProfileEntry
import com.hmx.assistant.core.learn.memory.TaskMemoryStore
import com.hmx.assistant.core.learn.memory.UserUtterances
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.run.record.RunSink
import com.hmx.assistant.core.run.ResourceScope
import com.hmx.assistant.core.run.trace.RunTrace
import com.hmx.assistant.core.model.usage.RunUsageTally
import com.hmx.assistant.core.model.usage.DeepSeekRunCost
import com.hmx.assistant.core.run.RunSpec
import com.hmx.assistant.core.tool.ToolDispatcher
import com.hmx.assistant.core.screen.user.UserScreenSource
import com.hmx.assistant.record.DetailedTraces
import com.hmx.assistant.record.RunHandle
import com.hmx.assistant.record.RunStore
import com.hmx.assistant.settings.RunApproval
import com.hmx.assistant.settings.MemorySwitches
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * A state that is shared by all stages of the assembly process and released at the end.
 * At each stage ([assembleModels], [assemblePhone]...), record what has been built here; without "recording it in the variable after it is built", it will not be missed if it is canceled in the middle.
 */
internal class RunAssembly(
    val traces: DetailedTraces,
    // The entire run shares a reported Token budget; subtasks inherit this one in the coroutine context and do not open a new quota.
    val tokenBudget: Long?,
    showCost: Boolean,
    // Inquiry / Autonomy: Take a copy when starting work, and change it when the switch is changed in the developer options; return it at the end
    val approvalControl: com.hmx.assistant.settings.ApprovalControl,
    // Bypass coroutine during the task (assistant connection status, mute and removal monitoring, status release), canceled when the task ends
    val side: CoroutineScope,
) {
    // Virtual screens, web page displays, etc.: Return them immediately after they are built, and put them away together when finishing.
    val resources = ResourceScope()
    val traceTicket = traces.ticket()
    // The measured model requests (including bypass calls) in this run will be recorded in the run record at the end.
    val tally = RunUsageTally(tokenBudget, if (showCost) DeepSeekRunCost() else null)
    // One side of the phone (built-in assistant, accessibility, virtual screen) is only connected for the first time launch_app: they are not required for tasks that only use web pages and sandboxes
    var connection: com.hmx.assistant.cap.phone.shell.ShellBinding? = null
    var smsLogin: com.hmx.assistant.cap.phone.sms.AndroidSmsLogin? = null
    var watcher: DeviceStateWatcher? = null
    var mute: AudioMute? = null
    // At the end of the task under the model mark, where will each App go (on the mobile phone port); hand it over to the built-in assistant at the end
    var afterTask: com.hmx.assistant.core.screen.uistate.AfterTaskMarks? = null
    var shellDeath: IBinder.DeathRecipient? = null
    var shellBinder: IBinder? = null
    var record: RunHandle? = null
    var runStore: RunStore? = null
    // It will be created only when the URL is opened for the first time; if it has not been created before, there is no need to close it.
    var webStack: WebStack? = null
    // The current interface (mobile phone/web page) depends on the distributor; the source of the picture-in-picture picture is switched with it.
    var dispatcher: ToolDispatcher? = null
    var mcpEvents: AutoCloseable? = null
    var liveFeed: AutoCloseable? = null
    var approval: RunApproval? = null
    // Application access boundary: The tool and preview screen share one copy (built when connecting to the mobile port). When the window does not change, the verification result is directly used. The preview does not need to ask the window every frame.
    var accessGuard: com.hmx.assistant.core.screen.uistate.AppAccessScreenPort? = null
    var smsPrivacy: com.hmx.assistant.core.cap.phone.sms.SmsPrivateScreen? = null

    suspend fun previewAllowed(): Boolean {
        if (smsPrivacy?.imagesPrivate == true) return false
        val guard = accessGuard ?: return false
        return try {
            guard.checkAppAccess()
            true
        } catch (e: CancellationException) { throw e }
        catch (_: AppAccessDenied) { false }
    }
}

internal class RunModels(
    val model: ChatModel,
    // The user asked the page on the browser page: Which page is lent to this task as the current web page label?
    val pageLoan: PageLoans.Loan<WebTab>?,
    val light: ChatModel?,
    val decision: DecisionModel?,
    val routedLight: ChatModel?,
    val vision: ChatModel?,
    val visionFallbacks: List<ChatModel>,
    val lightFallbacks: List<ChatModel>,
    val mainFallbacks: List<ChatModel>,
    val mainProviderIds: List<String?>,
    val knowledge: KnowledgeStore,
    val skills: GuideCatalog,
)

internal class RunPhone(
    val appAccess: com.hmx.assistant.settings.AppAccessStore,
    val metrics: DisplayMetrics,
    val pace: AppPacePlan,
    val shellUp: MutableStateFlow<Boolean>,
    val states: DeviceStateWatcher,
    val phoneScreen: LazyPhoneScreen,
    val accessedPhone: com.hmx.assistant.core.screen.uistate.AppAccessScreenPort,
    val privatePhone: com.hmx.assistant.core.cap.phone.sms.SmsPrivateScreen,
)

internal class RunRecord(val sink: RunSink, val trace: RunTrace?)

internal class RunMemory(
    val apps: List<Pair<String, String>>,
    val speed: SpeedFlags,
    val switches: MemorySwitches,
    val memory: MemoryStore?,
    val taskMemory: TaskMemoryStore?,
    val profileSnapshot: List<ProfileEntry>,
    val utterances: UserUtterances,
    val catalog: GuideCatalog,
)

internal class RunPrompt(val userScreens: UserScreenSource, val basePrompt: String, val personaLabel: String?, val runSpec: RunSpec)

internal class RunTools(val runApproval: RunApproval, val promptHook: com.hmx.assistant.plugin.PluginPromptHook, val tools: ToolDispatcher)
