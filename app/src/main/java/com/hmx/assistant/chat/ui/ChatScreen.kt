package com.hmx.assistant.chat.ui

import androidx.compose.foundation.gestures.scrollBy
import com.hmx.assistant.core.agent.QuoteMessage
import com.hmx.assistant.ui.components.DirectionalIcon
import com.hmx.assistant.ui.components.GlassSurface
import com.hmx.assistant.voicecall.ui.CallRecordsSheet
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hmx.assistant.MaxApp
import com.hmx.assistant.R
import com.hmx.assistant.core.frontdesk.DeskTaskPhase
import com.hmx.assistant.core.frontdesk.DeskTaskView
import com.hmx.assistant.chat.ChecklistSource
import com.hmx.assistant.chat.SavedChecklistStore
import com.hmx.assistant.settings.FeatureFlags
import com.hmx.assistant.settings.Prerequisites
import com.hmx.assistant.settings.RecommendedTask
import com.hmx.assistant.settings.TaskTemplate
import com.hmx.assistant.settings.RecommendedTaskStore
import com.hmx.assistant.ui.components.ActionSheet
import com.hmx.assistant.ui.components.SheetAction
import com.hmx.assistant.ui.components.MaxDialog
import com.hmx.assistant.ui.components.PageBackground
import com.hmx.assistant.ui.components.ScrollToBottomButton
import com.hmx.assistant.ui.components.glassSource
import com.hmx.assistant.ui.components.rememberGlassBackdrop
import com.hmx.assistant.ui.components.scrollListToBottom
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxMotion
import com.hmx.assistant.ui.theme.MaxSize
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType
import com.hmx.assistant.ui.theme.WordmarkWeight
import com.hmx.assistant.voice.HoldToTalk
import com.hmx.assistant.voice.VoiceSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import com.hmx.assistant.files.ui.DeviceFileBrowser
import com.hmx.assistant.settings.ui.PhoneSetupLine
import com.hmx.assistant.settings.ui.StatusCopy
import com.hmx.assistant.task.ui.RecommendedTaskDialog
import com.hmx.assistant.task.ui.SavedChecklistsScreen
import com.hmx.assistant.task.ui.TaskFillDialog
import com.hmx.assistant.ui.LocalAdaptiveLayout
import com.hmx.assistant.voice.ui.voiceDim
import com.hmx.assistant.workflow.ui.WorkflowsScreen

/**
 * Conversation page: top bar (open sidebar on the left, conversation title and what you are doing at the moment in the middle, new conversation on the right), the conversation scrolls between the top bar and the glass input field.
 * In progress is a line of status plus a vertical line of steps, without cards; you are asked to stop at the current step when processing, with a white card below; when completed, the process will be in one line, and the answers will be arranged directly on the background.
 * Agent's virtual screen covers the conversation with a small floating window ([AgentPip], which does not occupy the layout.
 */
@Composable
fun ChatScreen(
    vm: ChatViewModel,
    check: Prerequisites.Check,
    frames: StateFlow<Bitmap?>,
    webOpen: StateFlow<Boolean>,
    /** The entrance to direct operation of the small window (click/slide/return to be injected into the virtual screen); when the screen is not built or the task ends, it is null. */
    pipInput: StateFlow<com.hmx.assistant.cap.phone.display.PipInput?> = MutableStateFlow(null),
    /** At this time, there is a virtual screen (or a session with a web page open) where the task is located: the thing sent out by the front desk has a small window with it when there is a screen. */
    screens: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
    /** The sound of the small window target App has been restored by the user: the sound button displays "Mute", otherwise "Restore Sound". */
    pipSoundOn: StateFlow<Boolean> = MutableStateFlow(false),
    /** The user has turned on "Allow me to operate directly in a small window" in the settings. */
    pipOperateEnabled: Boolean = false,
    reduceMotion: Boolean,
    /** Upper left corner menu: Open the sidebar. */
    onOpenDrawer: () -> Unit,
    /** "Go to Settings" in the stopped prompt. */
    openSettings: () -> Unit,
    /** "View Token usage" in the usage panel: Jump to the Token usage page in settings. */
    openUsage: () -> Unit = {},
    /** "Browser" in the "+" panel: Open the built-in browser. */
    onOpenBrowser: () -> Unit = {},
    openRun: (String) -> Unit = {},
    /** The task requires the use of a mobile phone but the mobile phone operation is not ready: put a line under the question and answer round to set it up (hang at the end if it is not suitable for the specific round). */
    phoneSetupNeed: com.hmx.assistant.cap.phone.setup.PhoneSetupPrompt.Need? = null,
    openPhoneSetup: () -> Unit = {},
    /** Press and hold the input field to speak and start a conversation from here; when null, you can only type. */
    voice: VoiceSource? = null,
    /** "Go to select" in "Voice input is not yet available". */
    openSpeechModel: () -> Unit = {},
    /** "Download offline voice pack" in "Voice input not yet available". */
    openVoicePacks: () -> Unit = {},
    /** The words that have not yet been sent in the input box will be pre-filled by "Teacher MAX" and will not be started by itself. */
    onOpenTeach: (String) -> Unit = {},
    /** Recommended tasks on the home page. When not transferring, use the copy saved locally; test the transfer to a separate storage to avoid changing the user's data. */
    recommendations: RecommendedTaskStore? = null,
    checklists: SavedChecklistStore? = null,
    workflows: com.hmx.assistant.workflow.WorkflowRuntime? = null,
    /** "Manage Personality" in the personality selector: Open the personality page in settings. */
    onOpenPersonas: () -> Unit = {},
    /** The handset button in the input field: enters voice call; does not display when it is null (normal resident, enters the access control page guidance when unavailable). */
    onVoiceCall: (() -> Unit)? = null,
    /** The "View detailed process" sent by the front desk: open the process of running it this time, and the dialog to open it when running cannot be found (the stage determines which run it is). */
    openDeskRun: (taskId: String, phase: com.hmx.assistant.core.frontdesk.DeskTaskPhase) -> Unit = { _, _ -> },
    /** "Call Settings" in the upper right corner ⋯. */
    openCallSettings: () -> Unit = {},
) {
    val checklistStore = checklists ?: (LocalContext.current.applicationContext as? MaxApp)?.savedChecklists
    val workflowRuntime = workflows ?: (LocalContext.current.applicationContext as? MaxApp)?.workflows
    val recommendationStore = recommendations
        ?: (LocalContext.current.applicationContext as? MaxApp)?.recommendedTasks
    val appContext = LocalContext.current.applicationContext
    val recommendedTasksFlow = remember(recommendationStore) {
        recommendationStore?.also {
            it.ensureLoaded(seed = { ChatCopy.recommendationSeeds() }, retired = { ChatCopy.retiredRecommendationSeeds(appContext) })
        }?.tasks
            ?: MutableStateFlow<List<RecommendedTask>>(emptyList())
    }
    val recommendedTasks by recommendedTasksFlow.collectAsState()
    val ui by vm.ui.collectAsState()
    val projects by vm.projects.collectAsState()
    val currentProject = remember(projects, ui.projectId) { ui.projectId?.let { pid -> projects.firstOrNull { it.id == pid } } }
    var deviceBrowserConversation by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(ui.conversationId, deviceBrowserConversation) {
        if (deviceBrowserConversation != null && deviceBrowserConversation != vm.ui.value.conversationId) deviceBrowserConversation = null
    }
    deviceBrowserConversation?.takeIf { it == ui.conversationId }?.let { id ->
        DeviceFileBrowser(vm, id) { deviceBrowserConversation = null }
    }
    val pendingJump by vm.jump.collectAsState()
    val callLog by remember(ui.conversationId) { vm.calls(ui.conversationId) }.collectAsState(emptyList())
    val calls = remember(ui.exchanges, callLog) { callMarks(ui.exchanges, callLog) }
    val others by vm.otherRunning.collectAsState()
    val keptAny by vm.keptPage.collectAsState()
    // Just leave the page left behind by this conversation
    val kept = keptAny?.takeIf { it.conversationId == ui.conversationId }
    val live by frames.collectAsState()
    val webLive by webOpen.collectAsState()
    val pipInputLive by pipInput.collectAsState()
    // The virtual screen is released as soon as the task is completed; when the task is completed, the small window will stay for a few seconds and the check box will continue to display the last frame.
    var lastFrame by remember { mutableStateOf<Bitmap?>(null) }
    var lastFrameWasWeb by remember { mutableStateOf(false) }
    LaunchedEffect(live, webLive, ui.pip.mode) {
        live?.let {
            lastFrame = it
            if (webLive) lastFrameWasWeb = true
            else if (ui.pip.mode != PipMode.Done) lastFrameWasWeb = false
        }
    }
    val frame = live ?: lastFrame.takeIf { ui.pip.visible && ui.pip.mode == PipMode.Done }
    val webContent = if (ui.pip.mode == PipMode.Done) lastFrameWasWeb else webLive
    // When the session received by the front desk has no tasks running, the small window will send out the tasks it sends out: among the several things that are being done or asked for you to handle and have pictures, the ones you want to handle will be given priority, and then the most recently moved ones will be taken;
    // Let the service display it and the screen will change accordingly. Enlarge and close are recorded on the page and separated by things; if there is more than one thing, write which thing it is on the small window when doing it.
    val screenTasks by screens.collectAsState()
    val deskPip = if (ui.pip.visible) null else ui.deskTasks
        .filter { (it.state == DeskTaskPhase.Running || it.state == DeskTaskPhase.NeedsYou) && it.taskId in screenTasks }
        .sortedWith(compareBy<DeskTaskView> { if (it.state == DeskTaskPhase.NeedsYou) 0 else 1 }.thenByDescending { it.updatedAt })
        .firstOrNull()
    LaunchedEffect(deskPip?.taskId) { deskPip?.let { vm.showDeskScreen(it.taskId) } }
    var deskPipExpanded by remember(ui.conversationId) { mutableStateOf<String?>(null) }
    var deskPipClosed by remember(ui.conversationId) { mutableStateOf(emptySet<String>()) }
    val pip = deskPip?.let {
        PipUi(
            visible = true, mode = if (it.state == DeskTaskPhase.NeedsYou) PipMode.NeedsYou else PipMode.Running,
            expanded = deskPipExpanded == it.taskId && it.taskId !in deskPipClosed, closed = it.taskId in deskPipClosed,
        )
    } ?: ui.pip
    val pipLabel = deskPip?.title?.takeIf { trayOrder(ui.deskTasks).size > 1 }
    // The Android state of the registered text is saved; the complete conversation draft is usually managed by the in-process ViewModel.
    rememberSaveable(vm, saver = androidx.compose.runtime.saveable.listSaver(
        save = { model: ChatViewModel -> model.saveDraftTexts() },
        restore = { saved -> vm.also { it.restoreDraftTexts(saved) } },
    )) { vm }
    val input = ui.input
    // Recommended tasks can be filled directly into the empty input box; if there is already content, confirm it first and do not replace the draft due to accidental touch.
    var pendingExample by rememberSaveable(ui.conversationId) { mutableStateOf<String?>(null) }
    var showUsage by rememberSaveable(ui.conversationId) { mutableStateOf(false) }
    var showRecords by rememberSaveable(ui.conversationId) { mutableStateOf(false) }
    var showTasks by rememberSaveable(ui.conversationId) { mutableStateOf(false) }
    var showChecklists by remember(ui.conversationId) { mutableStateOf(false) }
    var checklistIncoming by remember(ui.conversationId) { mutableStateOf<ChecklistSource?>(null) }
    var pendingChecklistDraft by remember(ui.conversationId) { mutableStateOf<String?>(null) }
    var showWorkflows by rememberSaveable { mutableStateOf(false) }
    // Selecting a photo when the panel is open will promote the draft on the homepage to a conversation (id changes from null to a new value), so it is not tied to the conversation id; when changing conversations, the user will close it first
    var showPlus by rememberSaveable { mutableStateOf(false) }
    var showMainModel by rememberSaveable(ui.conversationId) { mutableStateOf(false) }
    var showAgent by rememberSaveable(ui.conversationId) { mutableStateOf(false) }
    LaunchedEffect(showAgent) { if (showAgent) vm.refreshAgent() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var saveTaskPrompt by remember(ui.conversationId) { mutableStateOf<String?>(null) }
    var fillTaskPrompt by rememberSaveable(ui.conversationId) { mutableStateOf<String?>(null) }
    var fillTaskTitle by rememberSaveable(ui.conversationId) { mutableStateOf("") }
    val fillDraft: (String) -> Unit = { prompt ->
        if (vm.ui.value.input.isEmpty()) vm.input(prompt) else pendingExample = prompt
    }
    val pickTask: (RecommendedTask) -> Unit = { task ->
        if (task.fillIn && TaskTemplate.fields(task.prompt).isNotEmpty()) {
            fillTaskTitle = task.title
            fillTaskPrompt = task.prompt
        } else fillDraft(task.prompt)
    }
    // The promotion card will be sent directly after clicking on it; if there are already drafts, attachments or references in the input box, or if it cannot be sent out at the moment (the model has not been prepared yet, and I am learning...), return and fill in the input box.
    val sendTask: (RecommendedTask) -> Unit = { task ->
        val now = vm.ui.value
        val clean = now.input.isEmpty() && now.attachments.isEmpty() && now.quote == null
        if (!clean || !vm.send(task.prompt, check)) pickTask(task)
    }
    var retryFailures by remember { mutableStateOf<Pair<String, String>?>(null) }
    var voiceHolding by remember { mutableStateOf(false) }
    var editRequest by remember { mutableIntStateOf(0) }
    var composerHeight by rememberSaveable { mutableIntStateOf(0) }
    var topHeight by rememberSaveable { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    // When jumping from search or file library, the target line is briefly highlighted; a new jump will have a new serial and the time will be reset.
    var jumpHighlight by remember { mutableStateOf<ChatJump?>(null) }
    LaunchedEffect(jumpHighlight) {
        val active = jumpHighlight ?: return@LaunchedEffect
        delay(JUMP_HIGHLIGHT_MS)
        if (jumpHighlight == active) jumpHighlight = null
    }

    var cardFlash by remember { mutableStateOf<CardFlash?>(null) }
    LaunchedEffect(cardFlash) {
        val active = cardFlash ?: return@LaunchedEffect
        delay(JUMP_HIGHLIGHT_MS)
        if (cardFlash == active) cardFlash = null
    }

    // Only continue to follow the latest news. This state is saved across pages along with the list position.
    var followingTail by rememberSaveable { mutableStateOf(true) }
    var scrollingToBottom by remember(ui.conversationId) { mutableStateOf(false) }
    var scrollToBottomJob by remember(ui.conversationId) { mutableStateOf<Job?>(null) }
    var previousScrollMarker by rememberSaveable { mutableStateOf<String?>(null) }
    var previousConversation by rememberSaveable { mutableStateOf<String?>(null) }
    val tailThresholdPx = with(density) { 240.dp.roundToPx() }
    LaunchedEffect(listState, tailThresholdPx) {
        var wasScrolling = false
        snapshotFlow { listState.isScrollInProgress to listState.nearTail(tailThresholdPx) }.collect { (scrolling, nearTail) ->
            if (!scrollingToBottom && (scrolling || wasScrolling)) followingTail = nearTail
            wasScrolling = scrolling
        }
    }

    // The same piece of content is not re-scrolled when returning to the chat; new developments are only scrolled when following the end.
    // The target row is calculated directly from the current UI state: layoutInfo is still the measurement result of the previous frame, and reading it immediately after sending it will roll to the old end.
    val last = ui.exchanges.lastOrNull()
    val setupRow = phoneSetupRow(phoneSetupNeed, ui.conversationId, ui.exchanges)
    // A few things sent out by the front desk and waiting for you at this moment: a question card at the end of the conversation.
    val needs = ui.deskTasks.filter { it.need != null }.map { it.taskId }
    val rowCount = chatItemCount(ui.exchanges, kept, setupRow, hasBlocked = ui.blocked != null, calls, needs)
    val canScrollForward by remember { derivedStateOf { listState.canScrollForward } }
    val showScrollToBottom = ui.exchanges.isNotEmpty() && !followingTail && canScrollForward
    val scrollMarker = "${ui.conversationId}:${ui.exchanges.size}:${last?.steps?.size}:${last?.steers?.size}:${last?.status?.hashCode()}:${ui.blocked?.hashCode()}" +
        ":${callLog.size}:${callLog.lastOrNull()?.endMs}"
    val jump = pendingJump?.takeIf { it.conversationId == ui.conversationId }
    // Highlighting of the target line: only counts when the target is still the current conversation.
    val highlightKey = cardFlash?.takeIf { it.conversationId == ui.conversationId }?.key ?: jumpHighlight
        ?.takeIf { it.conversationId == ui.conversationId }
        ?.let { chatTargetKey(ui.exchanges, it.target) }
    val openDeskTask: (String) -> Unit = { id ->
        val view = ui.deskTasks.firstOrNull { it.taskId == id }
        openDeskRun(id, view?.state ?: DeskTaskPhase.Done)
    }
    // Scroll to the question card of a task sent to the foreground and briefly highlight it; if it is no longer waiting for you at the moment (no question card) return false
    val jumpToNeed: (String) -> Boolean = { taskId ->
        val key = needCardKey(taskId)
        val index = chatItemKeys(ui.exchanges, kept, setupRow, hasBlocked = ui.blocked != null, calls, needs).indexOf(key)
        if (index < 0) false
        else {
            scrollToBottomJob?.cancel()
            followingTail = false
            scope.launch { if (reduceMotion) listState.scrollToItem(index) else listState.animateScrollToItem(index) }
            cardFlash = CardFlash(ui.conversationId, key, System.nanoTime())
            true
        }
    }
    LaunchedEffect(scrollMarker, jump) {
        // From search or file library: scroll to the target message first, do not follow the end during the process; if the target is no longer there, return to the original logic.
        if (jump != null) {
            val keys = chatItemKeys(ui.exchanges, kept, setupRow, hasBlocked = ui.blocked != null, calls, needs)
            val index = chatTargetKey(ui.exchanges, jump.target)?.let(keys::indexOf) ?: -1
            if (index >= 0) {
                previousScrollMarker = scrollMarker
                previousConversation = ui.conversationId
                scrollToBottomJob?.cancel()
                followingTail = false
                listState.scrollToItem(index)
                jumpHighlight = jump
                vm.consumeJump(jump)
                return@LaunchedEffect
            }
            vm.consumeJump(jump)
        }
        if (previousScrollMarker == scrollMarker) return@LaunchedEffect
        val firstEntry = previousScrollMarker == null
        val changedConversation = previousConversation != ui.conversationId
        previousScrollMarker = scrollMarker
        previousConversation = ui.conversationId
        if (changedConversation) {
            scrollToBottomJob?.cancel()
            followingTail = true
        }
        if (!firstEntry && !changedConversation && !followingTail) return@LaunchedEffect
        if (rowCount > 0) {
            if (firstEntry || changedConversation || reduceMotion) listState.scrollToItem(rowCount - 1)
            else listState.animateScrollToItem(rowCount - 1)
        }
    }
    // When the flowing text grows, it follows the bottom; when the user actively scrolls up, it does not pull back.
    LaunchedEffect(last?.draft?.length) {
        if (last?.draft.isNullOrEmpty() || !followingTail || listState.isScrollInProgress) return@LaunchedEffect
        val layout = listState.layoutInfo
        val end = layout.totalItemsCount - 1
        val draft = layout.visibleItemsInfo.firstOrNull { it.index == end } ?: return@LaunchedEffect
        val tailGap = draft.offset + draft.size - layout.viewportEndOffset
        if (tailGap > with(density) { 240.dp.roundToPx() }) return@LaunchedEffect
        val viewport = layout.viewportEndOffset - layout.viewportStartOffset
        val offset = (draft.size - viewport + with(density) { 12.dp.roundToPx() }).coerceAtLeast(0)
        listState.scrollToItem(end, offset)
    }

    // The input field becomes taller (mostly due to the pop-up of the input method, or attachments, or multi-line input): Originally, when following the latest news, the conversation flow went up by the same distance.
    // The last item is still attached to the input field; it does not move when the user is scrolling up. The list will retract itself when it becomes shorter.
    var lastComposerHeight by remember { mutableIntStateOf(composerHeight) }
    LaunchedEffect(composerHeight) {
        val grown = composerHeight - lastComposerHeight
        lastComposerHeight = composerHeight
        if (grown > 0 && followingTail && !listState.isScrollInProgress) listState.scrollBy(grown.toFloat())
    }

    val context = LocalContext.current

    val c = MaxTheme.colors
    val backdrop = rememberGlassBackdrop()
    /** The message that was long pressed; the menu is open (the folding animation is cleared only after playing). */
    var menu by remember { mutableStateOf<MessageTarget?>(null) }
    var queueActions by remember(ui.conversationId) { mutableStateOf<com.hmx.assistant.task.QueuedFollowUp?>(null) }
    /** The one with "Select text" selected: it switches back to the system's long-press selection; it is cleared when changing conversations. */
    var selecting by remember(ui.conversationId) { mutableStateOf<String?>(null) }
    /** The progress of the menu appearing: 0 means no, 1 means it is completely out; when the animation is turned off, it is directly in place. */
    val lift = remember { Animatable(0f) }
    val adaptive = LocalAdaptiveLayout.current
    val screenDocked = LocalOperationScreenDocked.current
    LaunchedEffect(adaptive) {
        menu = null
        lift.snapTo(0f)
    }
    LaunchedEffect(menu) {
        if (menu != null) {
            if (reduceMotion) lift.snapTo(1f) else lift.animateTo(1f, tween(MENU_IN_MS, easing = MaxMotion.Decelerate))
        }
    }
    LaunchedEffect(ui.pendingSharedDraft, ui.sharedDraft) {
        if (ui.pendingSharedDraft != null || ui.sharedDraft != null) {
            pendingExample = null
            fillTaskPrompt = null
            pendingChecklistDraft = null
            showChecklists = false
            showWorkflows = false
            if (menu != null) {
                lift.snapTo(0f)
                menu = null
            }
        }
    }
    /** Collapse the menu: play the animation that appears backwards, and then clear it after playing; [then] Do it on the spot. */
    fun closeMenu(then: () -> Unit = {}) {
        then()
        scope.launch {
            if (reduceMotion) lift.snapTo(0f) else lift.animateTo(0f, tween(MENU_OUT_MS, easing = MaxMotion.Decelerate))
            menu = null
        }
    }
    val menuHost = remember(selecting) { MessageMenuHost(selecting) { menu = it } }
    val menuOpen = menu != null
    /** Empty dialogue: only greetings and recommendation cards, the left and right circles without the message list are left blank, and the cards themselves are aligned with the input field. */
    val emptyConversation = ui.exchanges.isEmpty() && ui.blocked == null && calls.isEmpty()
    PageBackground {
        CompositionLocalProvider(LocalMessageMenu provides menuHost) {
            LazyColumn(
                Modifier.fillMaxSize().testTag("chat-list").behindMenu(menuOpen) { lift.value }.voiceDim(voiceHolding, reduceMotion).glassSource(backdrop),
                state = listState,
                contentPadding = with(density) {
                    PaddingValues(
                        start = if (emptyConversation) 0.dp else 16.dp, end = if (emptyConversation) 0.dp else 16.dp,
                        top = topHeight.toDp() + 4.dp, bottom = composerHeight.toDp() + 12.dp,
                    )
                },
            ) {
                if (emptyConversation) {
                    item("empty") {
                        EmptyState(ui.conversationId, Modifier.fillParentMaxHeight(), reduceMotion = reduceMotion, onPick = pickTask, onSend = sendTask)
                    }
                }
                ui.exchanges.forEachIndexed { i, ex ->
                    callMarkRows(calls.before(i), highlightKey, reduceMotion)
                    timeMarkAt(ui.exchanges, i, calls)?.let { at -> item(timeMarkKey(i)) { TimeMarkLine(at, timeMarkKey(i)) } }
                    val backgroundNote = i == ui.exchanges.lastIndex && ui.operatingPhone && !screenDocked
                    exchange(
                        i, ex, ui.conversationId, ui.takeoverStage, vm, reduceMotion, backgroundNote, openRun, kept,
                        highlightKey = highlightKey,
                        joinedAbove = replyJoinsAbove(ui.exchanges, i, calls),
                        joinedBelow = replyJoinsAbove(ui.exchanges, i + 1, calls),
                        recover = { resume ->
                            val label = if (resume) R.string.chat_resume_request else R.string.chat_restart_request
                            vm.send(context.getString(label, ex.goal), check)
                        },
                    )
                    // "Go to settings" is hung after the round where the phone is not ready; when it is not suitable for the specific round (below), it is still hung at the end.
                    if (setupRow == i) item("ps$i") { PhoneSetupLine(openPhoneSetup) }
                }
                callMarkRows(calls.tail, highlightKey, reduceMotion)
                deskNeedRows(ui.deskTasks, highlightKey, reduceMotion, vm::answerDeskTask, vm::cancelDeskTask, vm)
                if (setupRow == -1) item("phone-setup") { PhoneSetupLine(openPhoneSetup) }
                ui.blocked?.let { problems ->
                    item("blocked") {
                        NeedCard(
                            stringResource(R.string.chat_cannot_start),
                            stringResource(R.string.chat_missing, problems.joinToString(stringResource(R.string.list_sep)) { StatusCopy.banner(it).title }),
                        ) {
                            CardButton(stringResource(R.string.ok_got_it), onClick = vm::dismissBlocked)
                            CardButton(stringResource(R.string.chat_go_settings), primary = true, onClick = { vm.dismissBlocked(); openSettings() })
                        }
                    }
                }
            }
        }

        // The status bar and top bar fade out from the background color of the page to transparent: the content that scrolls up is not stacked with the time and battery.
        val topFade = MaxTheme.colors.bg.let { bg -> remember(bg) { Brush.verticalGradient(0f to bg, 0.4f to bg, 1f to bg.copy(alpha = 0f)) } }
        Column(Modifier.behindMenu(menuOpen) { lift.value }.background(topFade).onSizeChanged { topHeight = it.height }) {
            // Three pieces of floating glass: left group (menu, new conversation) / title / right group (calls, more), not a whole strip
            Box(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars)) {
                // The title is centered on the entire line and does not follow the sides.
                Box(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    // There is a piece of glass on the left and right, and several icons in the group share this bottom: menu + new conversation on the left, call + more on the right
                    GlassSurface(backdrop = backdrop, modifier = Modifier.align(Alignment.CenterStart), shape = TopBarShape) {
                        Row(Modifier.padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            // There are tasks running in other conversations (in parallel): There is a small dot in the upper right corner of the menu, and you can switch to it in the "In Progress" sidebar.
                            if (!adaptive.hasNavigation || screenDocked) {
                                TopBarIcon(MaxIcons.Menu, stringResource(R.string.chat_menu), "chat-menu", badge = others.isNotEmpty(), onClick = onOpenDrawer)
                            }
                            TopBarIcon(MaxIcons.New, stringResource(R.string.chat_new), "chat-new") { vm.newConversation() }
                        }
                    }
                    GlassSurface(backdrop = backdrop, modifier = Modifier.align(Alignment.Center), shape = TopBarShape) {
                        Row(Modifier.clip(TopBarShape).clickable(role = Role.Button, onClickLabel = stringResource(R.string.chat_usage_title)) { showUsage = true }
                            .testTag("chat-usage-title").height(MaxSize.IconButton + 4.dp).padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(ChatCopy.APP_TITLE, style = MaxType.Title.copy(fontWeight = WordmarkWeight), color = c.ink, maxLines = 1)
                        }
                    }
                    GlassSurface(backdrop = backdrop, modifier = Modifier.align(Alignment.CenterEnd), shape = TopBarShape) {
                        Row(Modifier.padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            // The voice call is the entire conversation. The entrance should be placed on the top bar and not crowded in the input box.
                            if (onVoiceCall != null) {
                                TopBarIcon(MaxIcons.Handset, stringResource(R.string.voicecall_menu), "chat-call", onClick = onVoiceCall)
                            }
                            ChatMoreMenu(
                                backdrop,
                                onNew = { vm.newConversation() },
                                onRecords = { showRecords = true },
                                onTasks = { showTasks = true },
                                onCallSettings = openCallSettings,
                                bare = true,
                            )
                        }
                    }
                }
                if (currentProject != null) {
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 4.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        GlassSurface(backdrop = backdrop, modifier = Modifier.testTag("chat-project-pill")) {
                            Row(
                                Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(MaxIcons.Folder, stringResource(R.string.chat_project_shared), Modifier.size(12.dp), tint = c.ink2)
                                Text(currentProject.name, style = MaxType.Hint, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }

        Composer(
            Modifier.align(Alignment.BottomCenter).behindMenu(menuOpen) { lift.value }.onSizeChanged { composerHeight = it.height },
            backdrop = backdrop,
            text = input,
            draftKey = ui.conversationId,
            onText = vm::input,
            mode = ui.composer,
            hasHistory = ui.exchanges.isNotEmpty(),
            onSend = { vm.send(input, check) },
            onStop = vm::stopAll,
            working = ui.deskTasks.any { it.inProgress } || ui.exchanges.any { it.deskReply != null && it.status == ExchangeStatus.Working },
            queued = ui.queued,
            onQueueActions = { queueActions = it },
            onCancelQueued = { id ->
                if (!vm.cancelQueued(id)) Toast.makeText(context, context.getString(R.string.follow_up_already_started), Toast.LENGTH_SHORT).show()
            },
            onEditQueued = { id -> vm.editQueued(id)?.let { editRequest++ } },
            onStartQueued = vm::startQueued,
            onPlus = if (ui.attachEnabled) ({
                focusManager.clearFocus()
                keyboardController?.hide()
                showPlus = true
            }) else null,
            // When you are connected to the front desk, you can add attachments at any time; when you are not connected to the front desk, the attachments will follow a task that is running directly. This session cannot be added while running the task (see [ChatSession.canAttach])
            attachBlocked = ui.attachEnabled && !ui.importing && vm.deskFor(ui.conversationId) == null && ui.composer != ComposerMode.Idle,
            attachments = ui.attachments,
            importing = ui.importing,
            rejected = ui.rejectedAttachments,
            overLimit = ui.overLimit,
            reduceMotion = reduceMotion,
            onRemove = vm::removeAttachment,
            onDismissRejected = vm::dismissRejected,
            quote = ui.quote,
            onRemoveQuote = vm::clearQuote,
            mainModel = ui.mainModel,
            onMainModel = { showMainModel = true },
            agent = ui.agent,
            onAgent = { showAgent = true },
            voice = voice,
            // The words you say are followed by the existing words; the task is queued as a supplementary message when running.
            onVoiceText = { vm.input(HoldToTalk.join(vm.ui.value.input, it)) },
            // Release it in the "Listening" card: connect the existing word and send it directly; if it cannot be sent (for example, attachments are still being imported), it will stay in the input box.
            onVoiceSend = {
                val text = HoldToTalk.join(vm.ui.value.input, it)
                vm.input(text)
                vm.send(text, check)
            },
            onPickSpeech = openSpeechModel,
            onOpenVoicePacks = openVoicePacks,
            steerTarget = null,
            onVoiceHolding = { voiceHolding = it },
            editRequest = editRequest,
            deskTasks = ui.deskTasks,
            onStopTask = vm::cancelDeskTask,
            onTaskDetail = openDeskTask,
            onTaskJump = vm::openConversation,
        )

        val pipOccupiesCorner = !screenDocked && pip.visible && pip.mode != PipMode.Done
        val composerBottomDp = with(density) { composerHeight.toDp() }
        ScrollToBottomButton(
            visible = showScrollToBottom,
            onClick = {
                if (rowCount <= 0) return@ScrollToBottomButton
                scrollToBottomJob?.cancel()
                followingTail = true
                scrollToBottomJob = scope.launch {
                    scrollingToBottom = true
                    try {
                        scrollListToBottom(listState, density, reduceMotion)
                        followingTail = listState.nearTail(tailThresholdPx)
                    } finally {
                        scrollingToBottom = false
                    }
                }
            },
            modifier = Modifier
                .align(if (pipOccupiesCorner) Alignment.BottomCenter else Alignment.BottomEnd)
                .behindMenu(menuOpen) { lift.value }
                .voiceDim(voiceHolding, reduceMotion)
                .padding(
                    end = if (pipOccupiesCorner) 0.dp else 16.dp,
                    bottom = composerBottomDp + 8.dp,
                ),
            backdrop = backdrop,
            reduceMotion = reduceMotion,
        )

        if (showMainModel) {
            MainModelSheet(
                ui = ui.mainModel,
                onPick = vm::chooseMainModel,
                onMore = openSettings,
                onDismiss = { showMainModel = false },
            )
        }
        if (showAgent) {
            AgentSheet(
                ui = ui.agent,
                onPick = vm::chooseAgent,
                onDismiss = { showAgent = false },
            )
        }
        if (showPlus) {
            ChatPlusSheet(
                selected = ui.attachments,
                onDismiss = { showPlus = false },
                onPicked = { uris ->
                    vm.attach(uris, ui.conversationId)
                    showPlus = false
                },
                onToggle = vm::toggleAttachment,
                onFull = { Toast.makeText(context, AttachCopy.FULL, Toast.LENGTH_SHORT).show() },
                onDeviceFiles = if (FeatureFlags.get(context).deviceFiles()) ({
                    showPlus = false
                    deviceBrowserConversation = vm.libraryTargetConversation()
                }) else null,
                onPaste = {
                    val pasted = readClipboardText(context)
                    if (pasted.isNullOrBlank()) {
                        Toast.makeText(context, context.getString(R.string.plus_clipboard_empty), Toast.LENGTH_SHORT).show()
                    } else {
                        showPlus = false
                        val now = vm.ui.value.input
                        vm.input(if (now.isEmpty()) pasted else now.trimEnd() + "\n" + pasted)
                        editRequest++
                    }
                },
                onTeach = if (ui.composer == ComposerMode.Idle) ({
                    showPlus = false
                    onOpenTeach(vm.ui.value.input.trim())
                }) else null,
                onChecklists = { showPlus = false; showChecklists = true },
                onWorkflows = { showPlus = false; showWorkflows = true },
                tasks = recommendedTasks,
                onPickTask = { showPlus = false; pickTask(it) },
                onPickSkill = { skill ->
                    showPlus = false
                    val prefix = context.getString(R.string.plus_skill_directive, skill.display)
                    vm.input(prefix + vm.ui.value.input)
                    editRequest++
                },
            )
        }

        // The "Current Model" in the panel follows the selection saved in the main model entrance of this dialogue, and is the same as the one used for the next task of this dialogue.
        if (showUsage) ConversationUsageSheet(ui.conversationId, onDismiss = { showUsage = false }, onOpenUsage = openUsage,
            mainOverride = ui.mainModel.override)
    if (showRecords) {
        CallRecordsSheet(
            callLog, current = callLog.lastOrNull { it.endMs == null }?.id.orEmpty(),
            onPick = { call -> showRecords = false; ui.conversationId?.let { vm.openConversationAt(it, ChatTarget.Call(call)) } },
            onDismiss = { showRecords = false },
        )
    }
    if (showTasks) {
        val items = remember(ui.exchanges, ui.deskTasks) { deskTaskItems(ui.exchanges, ui.deskTasks) }
        val titles by produceState(emptyMap<String, String>(), items) { value = vm.deskTaskTitles(items.map { it.taskId }) }
        DeskTasksSheet(items, titles, onPick = { showTasks = false; openDeskTask(it.taskId) }, onDismiss = { showTasks = false })
    }

        if (!screenDocked) AgentPip(
            pip = pip,
            frame = frame,
            webContent = webContent,
            pipInput = pipInputLive,
            soundOn = pipSoundOn.collectAsState().value,
            operateEnabled = pipOperateEnabled,
            reduceMotion = reduceMotion,
            topInset = topHeight.toFloat(),
            bottomInset = composerHeight.toFloat(),
            onExpand = { if (deskPip != null) deskPipExpanded = deskPip.taskId else vm.expandPip() },
            onCollapse = { if (deskPip != null) deskPipExpanded = null else vm.collapsePip() },
            // Turn off the small screen: before the end of this task, only the small button in the lower right corner is left; a reminder of where else to look
            onClose = {
                if (deskPip != null) {
                    deskPipClosed = deskPipClosed + deskPip.taskId
                    deskPipExpanded = null
                } else vm.closePip()
                Toast.makeText(context, context.getString(R.string.pip_closed_hint), Toast.LENGTH_SHORT).show()
            },
            onReopen = { if (deskPip != null) deskPipClosed = deskPipClosed - deskPip.taskId else vm.reopenPip() },
            onToggleSound = { if (deskPip != null) vm.togglePipSoundIn(deskPip.taskId) else vm.togglePipSound() },
            // When you are asked to deal with it, click on the small window: fold it, and scroll to the card you are asked to deal with. MAX The thing you are doing is scrolled to its problem card (if not, open its process record);
            // The card for your own task is in the last question and answer. There can only be a file card and the line to set it after it.
            onAttention = {
                if (deskPip != null) {
                    deskPipExpanded = null
                    if (!jumpToNeed(deskPip.taskId)) openDeskTask(deskPip.taskId)
                } else {
                    vm.attendPip()
                    val count = listState.layoutInfo.totalItemsCount
                    val after = (if (last?.files?.isNotEmpty() == true) 1 else 0) + (if (setupRow == ui.exchanges.lastIndex || setupRow == -1) 1 else 0)
                    val card = count - 1 - after
                    if (card >= 0) scope.launch { if (reduceMotion) listState.scrollToItem(card) else listState.animateScrollToItem(card) }
                }
            },
            label = pipLabel,
        )

        queueActions?.let { item ->
            ActionSheet(
                ChatCopy.plainTitle(item.text),
                buildList {
                    if (editableSteer(item.text)) add(SheetAction(stringResource(R.string.follow_up_edit)) {
                        vm.editQueued(item.id)?.let { editRequest++ }
                    })
                    add(SheetAction(stringResource(R.string.follow_up_cancel), destructive = true) {
                        if (!vm.cancelQueued(item.id)) Toast.makeText(context, context.getString(R.string.follow_up_already_started), Toast.LENGTH_SHORT).show()
                    })
                },
                onDismiss = { queueActions = null },
            )
        }

        // The menu of long-pressing the message is covered at the top: copy the plain text; place the quote above the input box; select the text to change it to the system's long-pressing selection;
        // A completed round can still branch from here
        menu?.let { m ->
            val pending = withdrawableSteer(ui.exchanges, m.key)
            val canEdit = input.isBlank() && ui.quote == null && ui.attachments.isEmpty() && !ui.importing
            val branchTurn = vm.branchTurn(m.key)
            val retryTurn = vm.retryTurn(m.key)
            MessageMenu(
                m, progress = { lift.value },
                onSaveTask = if (recommendationStore != null && m.from == QuoteMessage.From.You && m.text.isNotBlank()) ({
                    closeMenu { saveTaskPrompt = m.text }
                }) else null,
                onSaveChecklist = if (checklistStore != null && m.from == QuoteMessage.From.MAX && m.text.isNotBlank() && ui.conversationId != null) ({
                    closeMenu {
                        checklistIncoming = ChecklistSource(ui.conversationId!!, m.key, m.text)
                        showChecklists = true
                    }
                }) else null,
                onCopy = { closeMenu { copyMessage(context, m.text) } },
                onQuote = { closeMenu { vm.quote(m.from, m.text) } },
                onSelect = {
                    closeMenu {
                        selecting = m.key
                        Toast.makeText(context, context.getString(R.string.chat_select_hint), Toast.LENGTH_SHORT).show()
                    }
                },
                onDismiss = { closeMenu() },
                onBranch = branchTurn?.let { turn -> {
                    closeMenu {
                        scope.launch {
                            val id = vm.branchFrom(turn)
                            val copy = vm.branchCopy.value
                            val message = when {
                                id == null -> R.string.chat_branch_failed
                                copy?.truncated == true -> R.string.chat_branch_attachments_skipped
                                else -> R.string.chat_branch_done
                            }
                            Toast.makeText(context, context.getString(message), Toast.LENGTH_SHORT).show()
                            vm.clearBranchCopy()
                        }
                    }
                } },
                onBranchRetry = retryTurn?.let { turn -> {
                    closeMenu {
                        scope.launch {
                            val result = vm.branchBefore(turn)
                            val message = when {
                                result == null -> R.string.chat_branch_failed
                                result.needsReattach -> R.string.chat_branch_attachments_readd
                                vm.branchCopy.value?.truncated == true -> R.string.chat_branch_attachments_skipped
                                else -> R.string.chat_branch_done
                            }
                            if (result != null && result.failures.isNotEmpty() && vm.ui.value.conversationId == result.conversationId) {
                                val details = result.failures.joinToString("\n") { failure ->
                                    val reason = when (failure.status) {
                                        com.hmx.assistant.chat.RetryAttachmentStatus.MISSING -> R.string.chat_retry_missing
                                        com.hmx.assistant.chat.RetryAttachmentStatus.OVER_LIMIT -> R.string.chat_retry_limit
                                        else -> R.string.chat_retry_failed
                                    }
                                    context.getString(reason, failure.path.substringAfterLast('/'))
                                }
                                val screenHint = if (result.screenNeedsReattach) "\n" + context.getString(R.string.chat_branch_attachments_readd) else ""
                                retryFailures = result.conversationId to (details + screenHint)
                            } else if (result == null || vm.ui.value.conversationId == result.conversationId) {
                                Toast.makeText(context, context.getString(message), Toast.LENGTH_SHORT).show()
                            }
                            vm.clearBranchCopy()
                        }
                    }
                } },
                onEdit = if (pending != null && canEdit && editableSteer(pending.text)) ({ closeMenu {
                    vm.editSteer(pending.id)?.let { editRequest++ }
                } }) else null,
                onWithdraw = pending?.let { n -> ({ closeMenu { vm.withdrawSteer(n.id) } }) },
            )
        }
    }

    retryFailures?.takeIf { it.first == ui.conversationId }?.let { (_, details) ->
        MaxDialog(
            onDismissRequest = { retryFailures = null },
            title = { Text(stringResource(R.string.chat_branch_attachments_skipped)) },
            text = { Text(details) },
            confirmButton = { TextButton({ retryFailures = null }) { Text(stringResource(R.string.ok_got_it)) } },
        )
    }

    if (showChecklists && checklistStore != null) androidx.compose.ui.window.Dialog(
        onDismissRequest = { showChecklists = false; checklistIncoming = null },
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        androidx.compose.material3.Surface(Modifier.fillMaxSize()) {
            SavedChecklistsScreen(checklistStore, incoming = checklistIncoming,
                onBack = { showChecklists = false; checklistIncoming = null },
                onUseDraft = { text ->
                    showChecklists = false; checklistIncoming = null
                    if (vm.ui.value.input.isEmpty()) vm.input(text) else pendingChecklistDraft = text
                })
        }
    }
    pendingChecklistDraft?.let { text ->
        MaxDialog(
            onDismissRequest = { pendingChecklistDraft = null },
            title = { Text(stringResource(R.string.chat_example_replace_title)) },
            text = { Text(stringResource(R.string.share_draft_replace_body)) },
            confirmButton = { TextButton({ vm.input(text); pendingChecklistDraft = null }, Modifier.testTag("checklist-replace-draft")) {
                Text(stringResource(R.string.chat_example_replace_action))
            } },
            dismissButton = { TextButton({ pendingChecklistDraft = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (showWorkflows && workflowRuntime != null) androidx.compose.ui.window.Dialog(
        onDismissRequest = { showWorkflows = false },
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        androidx.compose.material3.Surface(Modifier.fillMaxSize()) {
            WorkflowsScreen(workflowRuntime, onBack = { showWorkflows = false },
                onOpenConversation = { id -> showWorkflows = false; vm.openWorkflowConversation(id) },
                onUseResult = { text ->
                    showWorkflows = false
                    if (vm.ui.value.input.isEmpty()) vm.input(text) else pendingExample = text
                })
        }
    }
    saveTaskPrompt?.let { prompt ->
        recommendationStore?.let { store ->
            RecommendedTaskDialog(store, initial = null, onDismiss = { saveTaskPrompt = null }, seedPrompt = prompt)
        }
    }

    fillTaskPrompt?.let { prompt ->
        TaskFillDialog(fillTaskTitle, prompt, onDismiss = { fillTaskPrompt = null }, onFill = { filled ->
            fillTaskPrompt = null
            fillDraft(filled)
        })
    }

    pendingExample?.let { example ->
        MaxDialog(
            onDismissRequest = { pendingExample = null },
            title = { Text(stringResource(R.string.chat_example_replace_title)) },
            text = { Text(stringResource(R.string.chat_example_replace_body)) },
            confirmButton = {
                TextButton(
                    onClick = { vm.input(example); pendingExample = null },
                    Modifier.testTag("confirm-replace-draft"),
                ) { Text(stringResource(R.string.chat_example_replace_action)) }
            },
            dismissButton = { TextButton({ pendingExample = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    if (ui.pendingSharedDraft != null) {
        MaxDialog(
            onDismissRequest = vm::cancelPendingSharedDraft,
            title = { Text(stringResource(R.string.chat_example_replace_title)) },
            text = { Text(stringResource(R.string.share_draft_replace_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (!vm.confirmPendingSharedDraft()) {
                            Toast.makeText(context, R.string.share_draft_failed, Toast.LENGTH_SHORT).show()
                        }
                    },
                    Modifier.testTag("confirm-replace-shared-draft"),
                ) { Text(stringResource(R.string.chat_example_replace_action)) }
            },
            dismissButton = {
                TextButton(
                    onClick = vm::cancelPendingSharedDraft,
                    Modifier.testTag("cancel-replace-shared-draft"),
                ) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

/** The last item may be a long reply, and just seeing the beginning of it doesn't mean the user is looking at the end. */
private fun LazyListState.nearTail(thresholdPx: Int): Boolean {
    val layout = layoutInfo
    val end = layout.totalItemsCount - 1
    val tail = layout.visibleItemsInfo.firstOrNull { it.index == end } ?: return false
    return tail.offset + tail.size - layout.viewportEndOffset <= thresholdPx
}

// ---------- Empty dialogue ----------

/** The brief highlight after jumping to a task card: which dialogue, which line; [at] will restart the timer even if you click on the same card. */
private data class CardFlash(val conversationId: String?, val key: String, val at: Long)
