package com.hmx.assistant.task

import android.content.pm.ApplicationInfo
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.KeyEvent
import android.webkit.MimeTypeMap
import com.hmx.assistant.cap.phone.a11y.AndroidScreen
import com.hmx.assistant.cap.phone.a11y.AppCopyReader
import com.hmx.assistant.cap.phone.a11y.ScreenAccessibility
import com.hmx.assistant.cap.phone.display.AgentDisplay
import com.hmx.assistant.cap.phone.display.LazyAgentDisplay
import com.hmx.assistant.cap.phone.display.PipInput
import com.hmx.assistant.cap.phone.shell.AppAudioKey
import com.hmx.assistant.cap.sandbox.AndroidSandbox
import com.hmx.assistant.cap.sandbox.SandboxDirs
import com.hmx.assistant.cap.sandbox.WorkspaceKey
import com.hmx.assistant.core.agent.RunProgress
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.core.cap.sandbox.SandboxStatus
import com.hmx.assistant.core.workspace.SandboxPaths
import com.hmx.assistant.media.AudioShareExporter
import com.hmx.assistant.media.ShareableFile
import com.hmx.assistant.settings.FeatureFlags
import com.hmx.assistant.shell.IMikaShell
import com.hmx.assistant.takeover.Takeover
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Connected mobile phone side: shell, accessibility, virtual screen, mute. */
internal class PhoneSide(
    val shell: IMikaShell, val a11y: ScreenAccessibility, val screen: AndroidScreen,
    val display: LazyAgentDisplay, val audio: AppMuter,
)

/**
 * The opening for direct operation of the small window: convert the normalized coordinates on the preview screen into logical coordinates of the virtual screen and give them to the built-in assistant for injection.
 * Injection into the background thread: injectStroke will be done point by point according to the duration of the handwriting sleep, and cannot occupy the interface thread.
 */
internal class PipInputImpl(
    private val shell: IMikaShell,
    private val display: AgentDisplay,
) : PipInput {
    override suspend fun tap(fx: Float, fy: Float) {
        withContext(Dispatchers.IO) {
            runCatching { shell.injectTap(display.displayId, (fx * display.width).toInt(), (fy * display.height).toInt()) }
        }
    }

    override suspend fun swipe(points: List<Pair<Float, Float>>, durationMs: Long) {
        if (points.size < 2) {
            if (points.size == 1) tap(points[0].first, points[0].second)
            return
        }
        withContext(Dispatchers.IO) {
            val n = points.size
            runCatching {
                shell.injectStroke(
                    display.displayId,
                    IntArray(n) { (points[it].first * display.width).toInt() },
                    IntArray(n) { (points[it].second * display.height).toInt() },
                    LongArray(n) { durationMs * it / (n - 1) },
                )
            }
        }
    }

    override suspend fun back() {
        withContext(Dispatchers.IO) {
            runCatching { shell.injectKey(display.displayId, KeyEvent.KEYCODE_BACK) }
        }
    }
}

/**
 * When running on the mobile phone: floating layer sound, mute rules, target App monitoring, browser page touch pause, and several small assistants on the mobile phone.
 * The corresponding functions in the original TaskRun are moved here as a whole; the TaskRun transient fields that need to be read/written are injected through lambda.
 */
internal class PhoneRuntime(
    private val service: TaskService,
    private val conversationId: String,
    private val scope: CoroutineScope,
    private val state: TaskRunState,
    private val publish: (TaskState) -> Unit,
    private val phone: () -> PhoneSide?,
    private val takeover: () -> Takeover?,
    private val gate: () -> TaskGate?,
    private val handoverRef: () -> Takeover?,
    private val sideScope: () -> CoroutineScope?,
    private val sandbox: () -> AndroidSandbox,
    private val setMuteFailedFor: (String?) -> Unit,
    private val workspaceKey: () -> WorkspaceKey = { WorkspaceKey.Conversation(conversationId) },
) {
    /** Sound switch on the floating layer: If the sound has been restored, press it again to silence it; if it has not been restored, press it once to restore it (repeat the click to retry the actual action); it will not move when there is no mobile phone side or target App. */
    fun togglePipSound() {
        scope.launch(Dispatchers.IO) {
            val restored = pipSoundRestored()
            val targetPkg = phone()?.screen?.target?.value?.packageName
            val handed = takeover()?.handedOverPackage
            Log.i(TAG, "togglePipSound restored=$restored target=$targetPkg handed=$handed unmuted=${phone()?.audio?.userUnmuted?.value}")
            if (restored) mutePipSound(takeover()) {
                val p = phone() ?: return@mutePipSound
                val target = p.screen.target.value ?: return@mutePipSound
                if (!p.audio.muteAgain(target.packageName, copyUser(target.userId))) {
                    Log.w(TAG, "could not mute again ${target.packageName} from pip")
                }
            } else restorePipSound(takeover()) {
                val p = phone() ?: return@restorePipSound
                val target = p.screen.target.value ?: return@restorePipSound
                if (!p.audio.unmute(target.packageName, copyUser(target.userId))) {
                    Log.w(TAG, "could not restore sound of ${target.packageName} from pip")
                }
            }
        }
    }

    /** Whether the sound of the current target of the small window has been restored by the user: check the handed-over package during takeover, otherwise check the virtual screen target; the key selection method is consistent with unmute/muteAgain. */
    fun pipSoundRestored(): Boolean {
        val p = phone() ?: return false
        val target = p.screen.target.value
        val pkg = takeover()?.handedOverPackage ?: target?.packageName ?: return false
        val user = target?.takeIf { it.packageName == pkg }?.let { copyUser(it.userId) }
        return AppAudioKey.of(pkg, user) in p.audio.userUnmuted.value
    }

    internal suspend fun shareWorkspaceAudio(path: String): ShareableFile? = withContext(Dispatchers.IO) {
        val trimmed = path.trim()
        val prefix = SandboxPaths.WORKSPACE + "/"
        if (!trimmed.startsWith(prefix)) return@withContext null
        val rel = trimmed.removePrefix(prefix)
        if (rel.isEmpty() || rel.split('/').any { it.isEmpty() || it == "." || it == ".." }) return@withContext null
        val dirs = SandboxDirs(service)
        val bytes = dirs.tree.shared {
            dirs.gate.openRead(dirs.workspace(workspaceKey()), rel).use { g ->
                if (g.size > 20L * 1024 * 1024) null else g.read(0, g.size.toInt())
            }
        } ?: return@withContext null
        val mime = MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(trimmed.substringAfterLast('.', "").lowercase())
            ?.takeIf { it.startsWith("audio/") } ?: "audio/wav"
        AudioShareExporter(service).save(bytes, mime, trimmed.substringAfterLast('/'))
    }

    /**
     * The mute rules for this task (see [AppMuter]): MAX will not mute itself; system packages without desktop entries will not mute (system interfaces, selection boxes, etc.);
     * If the user can see it on the home screen, it is not quiet; if it is not quiet, the task progress prompt may sound.
     */
    fun appMuter(shell: IMikaShell, audio: AudioMute): AppMuter {
        val pm = service.packageManager
        val own = service.packageName
        fun system(pkg: String) = runCatching {
            pm.getApplicationInfo(pkg, 0).flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        }.getOrElse { runCatching { shell.isSystemPackage(pkg) }.getOrDefault(false) }
        return AppMuter(
            audio,
            enabled = { FeatureFlags.get(service).muteTarget() },
            mutable = { pkg -> pkg != own && (runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull() != null || !system(pkg)) },
            onMainScreen = { pkg, user -> runCatching { shell.visibleOnMainScreen(pkg, user ?: AppCopyReader.myUser) }.getOrDefault(true) },
            failed = { pkg ->
                setMuteFailedFor(pkg)
                publish(state._state.value)
            },
        )
    }

    /** The user to whom the task belongs → Which copy to mute: the original copy (or cannot be read) is null, and the one in the other user copy is that user number. */
    fun copyUser(userId: Int): Int? = userId.takeIf { it >= 0 && it != AppCopyReader.myUser }

    /**
     * The system asks the user on the home screen which one to open (see [AndroidScreen.userPick]): Stop here. The user is asked to select the capsule on the screen, and it will automatically continue after selecting;
     * The selected App needs to be handled by the user personally and will be left on the home screen. Please continue when the user is done. Return directly without waiting.
     */
    suspend fun awaitUserPick(screen: AndroidScreen, gate: TaskGate, setWaiting: (TaskState?) -> Unit) {
        val pick = screen.userPick.value ?: return
        setWaiting(TaskState.Held(TaskGate.userStep(TaskGate.pickCopy(pick.app))))
        val r = screen.awaitUserPick() as? AndroidScreen.PickResult.NeedsUser ?: return
        gate.pauseForUser(TaskGate.finishCopy(r.app), setWaiting)
        screen.afterUserStep(r)
    }

    /**
     * After changing the target App, mute it (mostly it has been muted before starting, here are the ones that have not been muted), and keep an eye on whether it has been moved to the home screen by the user.
     */
    fun watchTarget(p: PhoneSide, states: DeviceStateWatcher) {
        val side = sideScope() ?: return
        side.launch(Dispatchers.IO) {
            p.screen.foregroundApps().collect { t ->
                if (handoverRef()?.handedOver != true) p.audio.opened(t.packageName, copyUser(t.userId))
                delay(FOREGROUND_GAP_MS)
            }
        }
        side.launch(Dispatchers.IO) {
            val stage = takeover()?.stage ?: MutableStateFlow(Takeover.Stage.None)
            combine(p.screen.target, p.audio.userUnmuted, stage) { _, _, _ -> }.collect {
                state._pipSoundOn.value = pipSoundRestored()
            }
        }
        side.launch(Dispatchers.IO) {
            p.screen.target.filterNotNull().collectLatest { t ->
                state._appShown.value = true
                if (handoverRef()?.handedOver != true) p.audio.opened(t.packageName, copyUser(t.userId))
                val displayId = p.display.current?.displayId
                if (t.taskId >= 0 && displayId != null) {
                    states.taskMovedAway(displayId, t.taskId).collect {
                        if (handoverRef()?.handedOver == true) return@collect
                        gate()?.onTaskMovedAway()
                        publish(state._state.value)
                    }
                }
            }
        }
    }

    /**
     * The user touches the page assigned to this task on the browser page: it displays pause immediately while working, and stops before the next tool that will change the screen.
     * The user clicks "Continue" and continues (see [TaskGate.onUserOnPage]). Waiting for the user to answer, taking over, and other states remain unchanged. main thread.
     */
    fun userOnPage() {
        if (state._state.value !is TaskState.Running) return
        val g = gate() ?: return
        g.onUserOnPage()
        publish(state._state.value)
    }

    /** The title of the top window of this package on the Home screen; windows are arranged from top to bottom. */
    fun mainWindowTitle(a11y: ScreenAccessibility, packageName: String): String? = runCatching {
        a11y.windowsOn(Display.DEFAULT_DISPLAY).firstNotNullOfOrNull { w ->
            w.title?.toString()?.takeIf { it.isNotBlank() && w.root?.packageName?.toString() == packageName }
        }
    }.getOrNull()

    /** The instructions for the sandbox step are written on the task card (note for the current step). */
    fun sandboxNote(text: String) {
        val s = state._state.value as? TaskState.Running ?: return
        publish(s.copy(note = text))
    }

    fun sandboxOnline() = (sandbox().status() as? SandboxStatus.Ready)?.network == true

    /**
     * During the period of waiting for another task to be released [app]: the external progress is written as "waiting for another task to be released [app]", which is still Running, which is not a pause and does not require you to deal with it;
     * After waiting (let go, unable to wait, stopped), put back the sentence before waiting. Don't change it until you are no longer working (for example, it has stopped and asked you to handle it).
     */
    suspend fun <T> waitingForApp(app: String, wait: suspend () -> T): T {
        val before = state._state.value as? TaskState.Running ?: return wait()
        val waiting = before.copy(progress = RunProgress.WaitingForApp(app))
        publish(waiting)
        try {
            return wait()
        } finally {
            if (state._state.value == waiting) publish(before)
        }
    }

    @Suppress("DEPRECATION")
    fun mainScreenMetrics(): DisplayMetrics = DisplayMetrics().also {
        service.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(it)
    }

    private companion object {
        const val TAG = "MaxTask"
        /** MAX On-screen foreground App At least this long between rereads. */
        const val FOREGROUND_GAP_MS = 300L
    }
}
