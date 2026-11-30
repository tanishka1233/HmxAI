package com.hmx.assistant.capsule

import android.animation.ValueAnimator
import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewConfiguration
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import android.graphics.Rect
import com.hmx.assistant.record.RunStore
import com.hmx.assistant.cap.web.KeptPage
import com.hmx.assistant.core.cap.web.KeptPageClose
import com.hmx.assistant.chat.ConversationStore
import kotlinx.coroutines.withContext
import com.hmx.assistant.MaxApp
import com.hmx.assistant.cap.phone.a11y.OverlayDrag
import com.hmx.assistant.cap.phone.a11y.OverlayHold
import com.hmx.assistant.cap.phone.a11y.OverlayPlacement
import com.hmx.assistant.cap.phone.a11y.OverlayWindow
import com.hmx.assistant.cap.phone.a11y.ScreenAccessibility
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.core.assembly.knownTools
import com.hmx.assistant.core.run.record.RunEvent
import com.hmx.assistant.settings.FeatureFlags
import com.hmx.assistant.task.DeviceStateWatcher
import com.hmx.assistant.task.TaskCenterState
import com.hmx.assistant.task.TaskRun
import com.hmx.assistant.task.TaskService
import com.hmx.assistant.task.TaskService.Companion.isActive
import com.hmx.assistant.takeover.TakeoverQueue
import com.hmx.assistant.chat.ui.FollowUpMode
import com.hmx.assistant.chat.ui.ChatViewModel
import com.hmx.assistant.chat.ui.Exchange
import com.hmx.assistant.chat.ui.ExchangeStatus
import com.hmx.assistant.ui.ToolLabels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * The wiring of the suspension capsule: the status of each task ([TaskCenterState.runs] and the status, takeover stage, activity of each [TaskRun], switch,
 * MAX Whether the interface is in the foreground ([AppForeground]), whether the screen is on ([DeviceStateWatcher]), whether accessibility services are present [CapsuleModel],
 * Click its result to add, move or remove the overlay window via [com.hmx.assistant.cap.phone.a11y.OverlayHost].
 * Click one or the capsule to expand the card ([CapsuleCards] determines the content and only says one thing), click outside the card, close the button or return to retract it into one (the ones you have seen will not be expanded, the model will remember); the buttons on the cards and capsules are converted into existing actions of the task service.
 * The star and the card are each in a window, each in its own position (see [window]): When expanded, the window of the star is explicitly hidden, and the card zooms and fades in from the direction of that star in its own window.
 * When retracted, it retracts and one pops out on the edge ([OverlayMotion]: only moves the layer, does not move the window, and does not change the window size frame by frame).
 * Double-click a card or capsule (see [DoubleTap]: the single click must wait until the double-click time limit has passed before expanding, and the two clicks must be from the same source and landing point.) The user's current screen will be cut into the input box preview of that card,
 * It is not sent directly; the user takes the same path as sending a sentence in the card after viewing the preview and pressing send. The screenshot button on the left side of the card input box is also hung above the input box, so you can add a sentence and send it again.
 * When cutting, the floating layer is hidden first, and then comes out after cutting, and one of them flashes up.
 * The floating layer can receive the keyboard only when the input box at the bottom of the card is clicked open. It can be sent, folded, clicked outside, and returned immediately when pressing return; when the input method pops up, the capsule and card move to it.
 * Press and hold a capsule or a capsule to speak (see [CapsuleTalk], [CapsuleVoicePanel]): When pressed, the entire screen will be darkened, a panel will pop up next to the capsule, and two drop-down points will be "Cancel" and "Change".
 * Release and send directly to the card that will expand when you click it (the same as double-clicking to send the screen to find the target), drag it to "Change" to open the card, put the words in the input box, drag it to "Cancel" and discard it;
 * When the message is issued, not heard clearly, or cannot be used, the capsule will flash a sentence ([note]). The panel is in another window below that window and cannot be touched.
 * Only when the card is expanded will the scene of that incident be collected (at most [PREVIEW_FPS] pictures per second, no changes will be made. It is usually an icon, but expands into a capsule when you have something to say (model determined);
 * You can drag it, let go and stick it to the nearest left or right side; the parked position is recorded in [FeatureFlags] according to the side and height ratio, and it can be repositioned according to the ratio after the screen is turned.
 * When the welt auto-hide ([CapsuleEdge] is turned on and the welt is shrunk into a semicircle: the window is always as big as a star, but it is moved entirely outside the screen and only [SLIVER_DP] is left.
 * When changing states, only the window is moved and the window size is not changed (the system will not perform window zoom transition). Collapse and then release the collapse animation effect ([CapsuleOverlays]), click on the semicircle as usual
 * Expand, only **drag it out from the semicircle** this time directly into place, and follow the hand from the first frame.
 * Center the card left and right (conversation cards have a fixed height, task cards are as high as the content, or at most the same height), drag up and down according to the title bar, and record the ratio of the upper part, and the upper part does not move when changing cards;
 * The back and forth of the dialogue card is read from [ConversationStore] (same copy as the dialogue page),
 * The operated App is read from the running record of that round ([RunStore).
 * When the floating layer cannot be drawn (the service has just been disconnected and the system refuses to allow it), the service instance will not be retried, the capsule will not appear, and the notification will remain the same. All on the main thread.
 */
class CapsuleController(
    internal val context: Context,
    internal val tasks: TaskCenterState,
    internal val foreground: AppForeground,
    /** A takeover queue shared by several tasks: the card and that one are read from here one after another. */
    internal val takeoverQueue: TakeoverQueue,
) {
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val model = CapsuleModel(::reasonLabel)
    internal val flags = FeatureFlags.get(context)
    /** The page left running in the background after the task is completed (the capsule says it when there is no task, and you can see the picture in the card and close it). */
    internal val keeper get() = (context.applicationContext as MaxApp).pageKeeper
    internal val toolLabels by lazy { ToolLabels(knownTools()) }
    internal val appLabels = HashMap<String, String>()
    /** The questions and answers for each task look like this at the moment, and they follow the same reasoning method as the dialogue page (steps, what you are asked to do, and the result). */
    internal val exchanges = HashMap<String, Exchange>()

    internal var view by mutableStateOf<CapsuleView.Shown?>(null)
    internal var card by mutableStateOf<CardView?>(null)
    /** The queue of the same process; the card specifies the queued items according to its own conversation number. */
    internal var followUps by mutableStateOf<List<com.hmx.assistant.task.QueuedFollowUp>>(emptyList())
    internal var preview by mutableStateOf<Bitmap?>(null)
    internal var zoomed by mutableStateOf(false)
    internal var dock by mutableStateOf(flags.capsuleDock())
    internal var edgeHidden by mutableStateOf(false)
    internal var inputUi by mutableStateOf(CardInputUi())
    /** When a screenshot is taken, add one: one will flash up. */
    internal var flash by mutableIntStateOf(0)
    internal val taps = DoubleTap(
        ViewConfiguration.getDoubleTapTimeout().toLong(),
        ViewConfiguration.get(context).scaledTouchSlop.toFloat(),
    )
    internal data class Touch(val at: Long, val x: Float, val y: Float, val source: Int)
    /** ACTION_DOWN of the latest capsule window; onClick of Compose does not contain touch information, so add it here. */
    internal var capsuleTouch: Touch? = null
    internal var tapJob: Job? = null

    /** Any interaction that is not a normal second click interrupts the pending click from here, avoiding spelling out double clicks across operations. */
    internal fun resetTaps() {
        tapJob?.cancel()
        taps.reset()
        capsuleTouch = null
    }

    /** Taking a screenshot (hidden in the floating layer): Clicking and taking screenshots at this time will not count. */
    internal var capturing = false
    /** The conversation that was spoken in the card: follow its task when it is expanded so that you can see the answer. */
    internal var follow: String? = null
    /** The most recent conversation following the idle card (read once when clicking on the idle icon). */
    internal var idle: CardView.Chat? = null
    /** The power button in the card title bar was clicked: the card was replaced with a confirmation of "Complete Exit", and the card was not logged out immediately. */
    internal var quitConfirm by mutableStateOf(false)

    /** Press and hold to speak; [talkIdle] is the most recent conversation to read when you start speaking on the idle icon (and send it to it after speaking). */
    internal val talk = CapsuleTalk(context, { (context.applicationContext as MaxApp).voice }, scope, ::spoken)
    internal var talkIdle: Deferred<CardView.Chat>? = null
    /** A temporary flashing message on the capsule (sent, not heard, unavailable) will disappear by itself. */
    internal var note by mutableStateOf<CapsuleNote?>(null)
    internal var noteJob: Job? = null
    internal var noteCount = 0

    /**
     * Round trip of dialogue card: [threadOf] All turns recorded in that dialogue ([past], read from [ConversationStore] in the background, the same as the dialogue page; not yet read as null),
     * The last [shownTurns] round is arranged to take over the tasks that have not yet been recorded; [thread] is given to the interface at this moment. [threadMark] is what tasks were in this conversation when I last read it, and whether it has ended.
     * If it changes (the task is over, removed, and that round is only recorded in the dialogue at this time), reread it. [placesOf] Remember the App and websites operated in that round according to the running record number.
     */
    internal var thread by mutableStateOf<ChatThread?>(null)
    internal var threadOf: String? = null
    internal var past: List<PastTurn>? = null
    /** Give this conversation a good title (if not, use the first sentence of the card). */
    internal var pastTitle: String? = null
    internal var shownTurns = CapsuleThreads.PAGE
    internal var threadMark: Any? = null
    internal var threadJob: Job? = null
    internal val placesOf = HashMap<String, List<String>>()
    internal val runStore by lazy { RunStore(context) }

    /** The maximum visible height of the card (in pixels, as defined by screen and input); 0 means it has not been moved yet. [cardFraction] is the ratio of the top of the card, recorded in [FeatureFlags]. */
    internal var cardHeight by mutableIntStateOf(0)
    internal var cardFraction = flags.capsuleCardFraction()
    /** The position of the card title bar in the window: it can only drag the card by pressing it. */
    internal var cardHandle: Rect? = null
    /** The top of the input method on the user's screen; does not pop up as null. Capsules and cards get out of its way. */
    internal var imeTop: Int? = null
    /**
     * During the pop-up of this round of input method, the upper part is used to place the cards: when the keyboard becomes taller, it will follow immediately, and when it becomes shorter, the height of the candidate row and the toolbar will be ignored.
     * (See [CapsuleDocking.tallestImeTop]). When typing Pinyin with the Chinese input method, the input method has one more line and one less line, and the card does not repeatedly change height or move up and down.
     * Clear it when the input method is closed, and remember it again next time it pops up.
     */
    internal var cardImeTop: Int? = null
    internal var imeJob: Job? = null

    /** The transparency of the capsule at this moment (it will fade away after a few seconds if you don’t touch it); [lastActive] is the time when it was last touched or its status changed. */
    internal var alpha by mutableStateOf(1f)
    internal var lastActive = 0L
    internal var look: CapsuleLook? = null
    internal var lastLook: CapsuleLook? = null
    internal var fadeJob: Job? = null

    /** The card is unfolding; [closing] is retracting the capsule (it is actually retracted after the animation is completed). */
    internal var expanded = false
    internal var closing by mutableStateOf(false)
    /** The cards really started to come out: only then did one move out of the way (card layout, before coming out, one card was still there, not empty); when the cards started to retract, one card came back. */
    internal var cardOut by mutableStateOf(false)
    /** The center of the one before expansion (the vertical coordinate of the screen) and the top of the card window: the card grows out and retracts from the position of that one. */
    internal var anchorY = 0
    internal var cardTop by mutableIntStateOf(0)
    internal var previewKey: String? = null
    internal var previewJob: Job? = null

    /** The height ratio of the "you handle" one (only remembered in this run). */
    internal var barFraction = 0f
    internal var dragging = false
    /** This time it is dragged out from the edge semicircle: one is directly in place (see [CapsuleOverlay]), and the animation is expanded without moving, and it follows the hand from the first frame. */
    internal var revealInstant by mutableStateOf(false)
    /** The animation effect is being played and closed: this one is shrinking and fading out towards the edge, and it will be replaced with a semicircle on the edge after playing ([finishTuck]). */
    internal var tucking by mutableStateOf(false)
    /** After the animation is finished and the window has been moved outside the screen, wait for the next frame and then change it to a semicircle (there is nothing on the screen in this frame and there will be no flickering). */
    internal var tuckPending by mutableStateOf(false)
    internal var tuckJob: Job? = null
    internal var dragStartX = 0
    internal var dragStartY = 0
    internal var placedY = 0
    /** Above the card window. */
    internal var cardY = 0
    internal var snap: ValueAnimator? = null

    /**
     * The two floating windows each stay in their own position, and no one moves when they are unfolded or folded: [window] put one, capsule and that one, and stop at the edge; [cardWindow] put the card,
     * Centered left and right (explicitly set to invisible when folded, and then empty inside, not blocking the App below). When a window moves back and forth between the position of the star and the card, the system will animate the movement as it slides over.
     * (Android's original window moving animation), it looks like a heart sliding back to the edge from the middle, and a card sliding from the edge to the middle.
     */
    internal var window: OverlayWindow? = null
    internal var cardWindow: OverlayWindow? = null
    /** Press and hold the panel when talking, which is under the window of the capsule (dark it without covering the capsule); it is usually empty and has no size. You can't press and hold to speak when you can't add it. */
    internal var panelWindow: OverlayWindow? = null
    /** Which service instance the window was added to; if the service is changed, the old window has been removed along with the old instance. */
    internal var windowOn: ScreenAccessibility? = null
    /** Failed to add a window to this service instance: don't try again and wait for the service to reconnect. */
    internal var failedOn: ScreenAccessibility? = null
    internal var tick: Job? = null
    internal val ticks = MutableStateFlow(0)
    internal var last: Snapshot? = null

    internal val _showing = MutableStateFlow(false)
    /** The capsule is now actually displayed on the illuminated screen; the task service accordingly sends the "need you" notification more quietly. */
    val showing: StateFlow<Boolean> = _showing.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start() {
        val screen = DeviceStateWatcher(context) { -1 }
        // The user clicks "Complete Exit": press the switch to turn it off until the user turns it back on MAX ([resume] clears the mark and then lights it up again)
        val mode = combine(flags.capsuleModeChanges(), flags.quitChanges()) { m, quit -> if (quit) CapsuleMode.Off else m }
        val fullscreen = combine(flags.capsuleHideFullscreenChanges(), ScreenAccessibility.instance, mode) { enabled, service, m ->
            service.takeIf { enabled && m != CapsuleMode.Off }
        }.flatMapLatest { service -> service?.overlays()?.fullscreenChanges() ?: flowOf(false) }
        scope.launch {
            combine(
                combine(
                    runs(),
                    combine(
                        mode,
                        flags.capsuleIdleOpacityChanges(),
                        flags.capsuleHideAtEdgeChanges(),
                        flags.capsuleCardScaleChanges(),
                    ) { m, opacity, hideAtEdge, cardScale -> RenderSettings(m, opacity, hideAtEdge, cardScale) },
                    foreground.visible, screen.locked, ScreenAccessibility.instance,
                ) { r, settings, f, l, a ->
                    Snapshot(r, settings.mode, f, l, a,
                        opacity = settings.opacity, hideAtEdge = settings.hideAtEdge, cardScale = settings.cardScale)
                }.combine(fullscreen) { s, full -> s.copy(fullscreen = full) },
                ticks,
                keeper.page,
                // The active ability is judged to be worthy of reminder and the number of items that have not been read yet (only a few)
                com.hmx.assistant.proactive.NoticeHintList.unseenCount(context),
            ) { s, _, kept, notices -> s.copy(kept = kept, notices = notices) }.collect(::render)
        }
        // When the speaking panel comes out, it fills the entire screen (dark the back), and when it is retracted, it is explicitly retracted (see [syncPanelWindow])
        scope.launch { snapshotFlow { talk.active }.collect { syncPanelWindow() } }
        // Queue bar: The card shows how many items are left according to its own conversation.
        scope.launch { (context.applicationContext as MaxApp).followUpQueue.changes.collect { followUps = it } }
        // Improved dialogue for the round when post-stop explanations were written (or failed to be written): reread the noted turns
        scope.launch { tasks.summarizing.collect { threadOf?.let(::loadPast) } }
        // Dialogue deleted: see [forget]
        scope.launch { ConversationStore.shared(context).deletions.collect(::forget) }
        // The title of the conversation on the card has changed (the user has changed the name in the sidebar and the title has been set in the background): "Continue to chat with "..." at the top of the card has been changed.
        scope.launch {
            val store = ConversationStore.shared(context)
            store.changes.collect { id ->
                if (id != threadOf) return@collect
                val title = withContext(Dispatchers.IO) { store.title(id) }
                if (id == threadOf && title != pastTitle) {
                    pastTitle = title
                    rebuildThread()
                }
            }
        }
        // Rotate the screen: Rearrange according to the noted sides and proportions; the system may give the new size a little later, so you can arrange it again after a while.
        context.registerComponentCallbacks(object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) {
                resetTaps()
                // When the screen size is changed, the input method position recorded in the previous round will no longer count; wait for the next change of the input method window to record it again.
                cardImeTop = null
                place()
                scope.launch {
                    delay(ROTATE_SETTLE_MS)
                    place()
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = Unit
        })
    }

    /** The user clicks "Complete Exit": the floating layer is immediately removed. The process may be restarted by the accessibility service, at which time pressing the exit mark will no longer draw (see [start]). */
    fun stopNow() {
        quitConfirm = false
        hide(clearLastLook = true)
    }

    /** The user opened MAX: again and the exit mark has been cleared. Redraw according to the current state (useful when the process is not killed and returns to the foreground). */
    fun resume() {
        quitConfirm = false
        refresh()
    }

    internal data class RenderSettings(
        val mode: CapsuleMode,
        val opacity: CapsuleIdleOpacity,
        val hideAtEdge: Boolean,
        val cardScale: CapsuleCardScale,
    )

    internal data class Snapshot(
        val runs: List<CapsuleRun>, val mode: CapsuleMode, val mikaInForeground: Boolean, val locked: Boolean,
        val service: ScreenAccessibility?,
        /** The page that remains running in the background after the task is completed. */
        val kept: KeptPage? = null,
        val opacity: CapsuleIdleOpacity = CapsuleIdleOpacity.DEFAULT,
        val notices: Int = 0,
        /** Expand the zoom level of the card, and the change will take effect immediately (see [CardOverlay]). */
        val cardScale: CapsuleCardScale = CapsuleCardScale.DEFAULT,
        val hideAtEdge: Boolean = false,
        val fullscreen: Boolean = false,
    )

    /**
     * What each task looks like at the moment. After the task is completed, it will be removed from [TaskCenterState.runs]; when removed, its state is already the final state.
     * If you still have it with you (until the task list changes again), the model can write down "done" and pause for a while. Listing it after the pause does not count as a model.
     * Those that are removed before reaching the final state (the service is destroyed) will not be counted directly.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    internal fun runs(): Flow<List<CapsuleRun>> {
        var previous = emptyList<TaskRun>()
        return tasks.runs.flatMapLatest { current ->
            val gone = previous.filter { r -> current.none { it === r } && !r.state.value.isActive() }
            previous = current
            val all = current + gone
            exchanges.keys.retainAll(all.map { it.key }.toSet())
            if (all.isEmpty()) flowOf(emptyList())
            else combine(all.map { r ->
                // At the moment you are on the operating screen: you have your own virtual screen, or you are using the built-in browser (the card selects a task card or a conversation card accordingly)
                combine(r.state, r.takeoverStage, r.activities, r.displayId, r.webOpen) { s, st, acts, display, web ->
                    CapsuleRun(
                        r.key, r.conversationId, s, st, r.goal, exchange(r, s, acts),
                        runId = r.runId.value, onScreen = display >= 0 || web,
                    )
                }.combine(r.steers) { c, steers -> c.copy(steers = steers) }
            }) { it.toList() }.combine(takeoverQueue.changes) { list, _ ->
                // Take over the order in the queue: If the queue changes (the previous item is returned), read it again, and the next item will immediately become "I need you"
                list.map { c ->
                    val owner = all.firstOrNull { it.key == c.key }?.takeover ?: return@map c
                    val ahead = takeoverQueue.ahead(owner)
                    if (ahead < 0) c else c.copy(queueAhead = ahead, queueBehind = takeoverQueue.behind(owner))
                }
            }
        }
    }

    internal fun exchange(r: TaskRun, s: TaskState, acts: List<RunEvent.Activity>): Exchange {
        val before = exchanges[r.key] ?: Exchange(r.goal, emptyList(), ExchangeStatus.Working, live = true)
        return ChatViewModel.reduce(before.copy(activities = acts), s, ::appLabel, toolLabels::label).also { exchanges[r.key] = it }
    }

    /** When the demonstration begins, retract the card so that it does not cover the area where the user is pointing. */
    fun yieldToTeaching() {
        if (expanded) collapse()
    }

    /** Press the title bar and drag the card up and down (without moving the left and right center); let go and note the proportion above, and press it next time to expand, change cards, or rotate the screen. */
    internal val cardDrag = object : OverlayDrag {
        override fun start() {
            dragging = true
            dragStartY = cardY
        }

        override fun move(dx: Float, dy: Float) {
            val w = cardWindow ?: return
            val a = cardArea() ?: return
            if (!dragging) return
            val base = area(ime = false) ?: a
            w.place(OverlayPlacement(Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, CardDocking.dragY(dragStartY, dy, base, a, cardFull(base), w.height)))
        }

        override fun end(dx: Float, dy: Float) {
            val w = cardWindow
            val a = cardArea()
            val was = dragging
            dragging = false
            if (!was || w == null || a == null) return
            val base = area(ime = false) ?: a
            val full = cardFull(base)
            cardFraction = CardDocking.release(CardDocking.dragY(dragStartY, dy, base, a, full, w.height), base, full)
            flags.setCapsuleCardFraction(cardFraction)
            place()
        }
    }

    /** Drag the capsule (left, right, up and down) or the "you handle" one (up and down only); see [cardDrag] for the card. */
    internal val drag = object : OverlayDrag {
        override fun start() {
            val w = window ?: return
            val a = area() ?: return
            resetTaps()
            snap?.cancel()
            val wasHidden = edgeHidden || tuckPending
            // Just put it away and grab it when there is still one frame left to change the semicircle: treat it as if it has been hidden.
            tuckPending = false
            // First stand up dragging: and then fade will appear in wake(). When you see dragging there, you will no longer place, and the window will not jump back to the docking position first.
            // Drag it out from the semicircle and place it directly in place (drag with your hands), click it and automatically hide it, and still play the animation effect as usual
            dragging = true
            revealInstant = wasHidden
            wake()
            // The window is always as big as the one that can be dragged (the same is true when hidden, see [CapsuleEdge.tuckedOffset]):
            // Dragging it out only moves the position and does not change the window size. The system will not run the zoom transition and will follow the hand from the first frame.
            dragStartX = if (wasHidden) CapsuleDocking.tuckedX(dock.side, a, w.width)
                else CapsuleDocking.dockedX(dock.side, a, w.width)
            dragStartY = placedY
        }

        override fun move(dx: Float, dy: Float) {
            val w = window ?: return
            val a = area() ?: return
            if (!dragging) return
            val y = CapsuleDocking.fitY(dragStartY + dy.toInt(), a, w.height)
            if (isBar()) w.place(OverlayPlacement(Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, y))
            else w.place(OverlayPlacement(Gravity.TOP or Gravity.LEFT, CapsuleDocking.dragX(dragStartX + dx.toInt(), a, w.width), y))
        }

        override fun end(dx: Float, dy: Float) {
            val w = window
            val a = area()
            if (!dragging || w == null || a == null) {
                dragging = false
                revealInstant = false
                return
            }
            dragging = false
            revealInstant = false
            val y = CapsuleDocking.fitY(dragStartY + dy.toInt(), a, w.height)
            if (isBar()) {
                barFraction = CapsuleDocking.fraction(y, a, dp(BAR_DP))
                place()
                return
            }
            val x = CapsuleDocking.dragX(dragStartX + dx.toInt(), a, w.width)
            val base = area(ime = false) ?: a
            dock = CapsuleDocking.release(x, y, w.width, w.height, a, base)
            flags.setCapsuleDock(dock)
            wake()
            snapTo(x, y, CapsuleDocking.dockedX(dock.side, a, w.width))
        }
    }

    /** A long press from that window: start speaking, move your finger to calculate the landing point, release and press the landing point to finish. */
    internal val talkHold = object : OverlayHold {
        override fun start(rawX: Float, rawY: Float) = beginTalk(byTouch = true)

        override fun move(rawX: Float, rawY: Float) {
            if (talk.byTouch) talk.move(rawX, rawY, dp(TARGET_SLOP_DP))
        }

        override fun end(rawX: Float, rawY: Float) {
            if (!talk.byTouch) return
            talk.finish(CapsuleVoice.drop(rawX, rawY, talk.cancelAt, talk.editAt, dp(TARGET_SLOP_DP)))
        }

        override fun cancel() {
            if (talk.byTouch) talk.abort()
        }
    }

    internal val actions = object : CardActions {
        override fun collapse() = this@CapsuleController.collapse()
        override fun stop(runKey: String) = TaskService.cancel(context, runKey)
        override fun takeOver(runKey: String) {
            // Just like "I'll handle it" on the notification, it also carries the number of this wait: clicking on the old wait that has been replaced does not count.
            TaskService.takeOver(context, waitKey = runFor(runKey)?.takeover?.waitKey, runKey = runKey)
            collapse()
        }
        override fun resume(runKey: String) = TaskService.resume(context, runKey)
        override fun answer(runKey: String, text: String) = TaskService.answer(context, text, runKey)
        override fun approve(runKey: String, requestKey: Int) = TaskService.approve(context, requestKey, runKey)
        override fun decline(runKey: String, requestKey: Int) = TaskService.decline(context, requestKey, runKey)
        override fun openMax(conversationId: String) {
            open(conversationId)
            collapse()
        }
        override fun zoom(on: Boolean) = this@CapsuleController.zoom(on)
        override fun openInput() = this@CapsuleController.openInput()
        override fun draft(text: String) {
            inputUi = inputUi.copy(draft = text)
        }
        override fun send() = this@CapsuleController.send()
        override fun freshChat(fresh: Boolean) = this@CapsuleController.freshChat(fresh)
        override fun loadEarlier() = this@CapsuleController.loadEarlier()
        override fun captureScreen() = captureForCard()
        override fun dropScreen() {
            inputUi = inputUi.copy(screen = null)
        }
        override fun setFollowUpMode(mode: FollowUpMode) {
            inputUi = inputUi.copy(followUpMode = mode)
        }
        override fun askQuit() {
            closeInput()
            // Make sure the card does not have its own title bar to drag. Do not use the position of the previous card as a handle.
            cardHandle = null
            applyDrag()
            quitConfirm = true
        }
        override fun cancelQuit() {
            quitConfirm = false
        }
        override fun quit() {
            com.hmx.assistant.MaxQuit.quit(context)
        }
        override fun closeKeptPage() {
            keeper.close(KeptPageClose.User)
            collapse()
        }
        override fun teach() {
            val hint = inputUi.draft.trim().takeIf { it.isNotEmpty() }
            val intent = com.hmx.assistant.task.TaskService.openAppIntent(context)
                .putExtra(com.hmx.assistant.ui.MainActivity.EXTRA_OPEN_TEACH, true)
            if (hint != null) intent.putExtra(com.hmx.assistant.ui.MainActivity.EXTRA_TEACH_GOAL, hint)
            runCatching { context.startActivity(intent) }
            collapse()
        }
        override fun voiceChat() {
            val intent = com.hmx.assistant.task.TaskService.openAppIntent(context)
                .putExtra(com.hmx.assistant.ui.MainActivity.EXTRA_OPEN_VOICE_CALL, true)
            runCatching { context.startActivity(intent) }
            collapse()
        }
        override fun hideCapsule() {
            // Same place as Settings › Select "Off" in Suspension Capsule: once the switch changes, render press CapsuleModel to close the capsule and card (hide), tasks and notifications will not be affected
            flags.setCapsuleMode(CapsuleMode.Off)
            android.widget.Toast.makeText(context, CardCopy.hiddenHint(), android.widget.Toast.LENGTH_LONG).show()
        }
    }

    internal fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()

    internal companion object {
        const val TAG = "MaxCapsule"
        /** Visible capsules are located on the left and right sides of the screen, the status bar, and the bottom. */
        const val EDGE_MARGIN_DP = 12
        const val TOP_GAP_DP = 8
        /** The window height of the capsule, that one and the shadow edge (used when setting the height proportionally). */
        const val PILL_DP = 40 + 16
        /**
         * One (circular icon) together with the window width and height of the surrounding shadow: the capsule window is usually this size, and it will not shrink when it is hidden.
         * Just move the entire block out of the screen, leaving only [SLIVER_DP]; the window size remains unchanged when it comes out, the system will not run the zoom transition, and the first frame will be dragged.
         */
        const val BALL_DP = 40 + 16
        /** The width of the semicircle that appears on the edge of the screen when hidden. */
        const val SLIVER_DP = 20
        const val BAR_DP = 48 + 16
        const val SNAP_MS = 220L
        /** After the animation is finished, wait for the next frame before changing the semicircle; if it exceeds this time and has not waited for the frame (the floating layer frame has stopped), then change it directly. */
        const val TUCK_COMMIT_MS = 50L

        const val ROTATE_SETTLE_MS = 300L
        /**
         * The input method suddenly became so much shorter (dp) that it was regarded as changing the panel (expressions, handwriting, etc.), and the cards were restored; pinyin candidate lines, toolbars
         * One more line and one less line are far less than this height and should not be followed to prevent the card from constantly changing in size when typing (see [CapsuleDocking.tallestImeTop]).
         */
        const val IME_SHRINK_JUMP_DP = 120
        /** When speaking, the two landing points are somewhat delayed. */
        const val TARGET_SLOP_DP = 14
        /** How long does it take for the sentence that flashes on the capsule to stop: Sent, not heard clearly, error or unavailable. */
        const val NOTE_SENT_MS = 1_500L
        const val NOTE_SHORT_MS = 2_000L
        const val NOTE_LONG_MS = 3_500L
        /** Put away the input method in the card before taking a screenshot. Wait for this long at most. */
        const val IME_GONE_MS = 700L
        const val IME_POLL_MS = 30L
    }
}

/** Should the two windows of One and Card be displayed at this moment? After the card is finished, no matter which frame the animation stops, it cannot be displayed again. */
internal data class CapsuleWindowVisibility(val capsule: Boolean, val card: Boolean)

internal fun capsuleWindowVisibility(expanded: Boolean, cardOut: Boolean, closing: Boolean): CapsuleWindowVisibility =
    CapsuleWindowVisibility(capsule = !expanded || !cardOut || closing, card = expanded)

/** A sentence that temporarily flashes on the capsule: [kind] Set the mark in front of it (a check if it is done, an exclamation mark if it is not done); [[opensMax] Click it to open MAX; [id] Each sentence is different (click it to reset the width of the capsule). */
internal data class CapsuleNote(val text: String, val kind: CapsuleKind, val opensMax: Boolean, val id: Int)
