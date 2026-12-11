package com.hmx.assistant.capsule

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.hmx.assistant.R
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.chat.ConversationStore
import java.util.UUID
import kotlinx.coroutines.withContext
import com.hmx.assistant.MaxApp
import com.hmx.assistant.cap.phone.a11y.MainScreenCapture
import com.hmx.assistant.cap.phone.a11y.OverlayWindow
import com.hmx.assistant.cap.phone.a11y.ScreenAccessibility
import com.hmx.assistant.task.ConfirmationNotifier
import com.hmx.assistant.core.screen.user.CapturedScreen
import com.hmx.assistant.core.screen.user.UserScreenMessage
import com.hmx.assistant.task.TaskService
import com.hmx.assistant.chat.ui.FollowUpMode
import com.hmx.assistant.chat.ui.ScreenCopy
import com.hmx.assistant.chat.ui.screenThumbnail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.hmx.assistant.capsule.CapsuleController.Companion.TAG
import com.hmx.assistant.capsule.CapsuleController.Companion.IME_GONE_MS
import com.hmx.assistant.capsule.CapsuleController.Companion.IME_POLL_MS

// Capsule: input box, sending and screenshot attachment
/** Click on the input box: Only then can the floating layer receive the keyboard, and the input method pops up against it. */
internal fun CapsuleController.openInput() {
    if (inputUi.open) return
    cardWindow?.setFocusable(true)
    inputUi = inputUi.copy(open = true)
}

/** Close the input box and immediately return the focus to App below. */
internal fun CapsuleController.closeInput() {
    if (!inputUi.open) return
    inputUi = inputUi.copy(open = false)
    cardWindow?.setFocusable(false)
}

/** Return key: first close the input box, then close the enlarged screen, and finally close the card. */
internal fun CapsuleController.back() {
    when {
        inputUi.open -> closeInput()
        zoomed -> zoom(false)
        expanded -> collapse()
    }
}

/** Enlarge or close the screen; cards cannot be dragged when zoomed in (there is no title bar). */
internal fun CapsuleController.zoom(on: Boolean) {
    zoomed = on
    applyDrag()
}

/**
 * The words sent in the input box follow the same path as those sent in the dialogue page (both are recorded in that dialogue): insert words into it when running or waiting for conditions,
 * MAX as an answer when asking you, continue it in the same conversation after finishing it, continue it with the most recent conversation or open a new conversation when you are free; after the latter two, the card will follow the task of that conversation to see the answer.
 */
internal fun CapsuleController.send() {
    val app = context.applicationContext as? com.hmx.assistant.MaxApp
    // Paused MAX: The words in the input box will remain as they are without being deleted or sent. You can continue to send them after resuming.
    if (com.hmx.assistant.settings.MaxPause.get(context).paused()) {
        android.widget.Toast.makeText(context, com.hmx.assistant.i18n.tr(com.hmx.assistant.R.string.pause_blocked_task), android.widget.Toast.LENGTH_LONG).show()
        return
    }
    if (app != null && app.teachReady && app.teach.blocksTasks()) {
        android.widget.Toast.makeText(context, com.hmx.assistant.i18n.tr(com.hmx.assistant.R.string.teach_blocked_task), android.widget.Toast.LENGTH_LONG).show()
        return
    }
    val text = inputUi.draft.trim()
    val shot = inputUi.screen?.shot
    val c = card ?: return
    val kind = CapsuleCards.input(c)?.kind ?: return
    if (text.isEmpty() && shot == null) return
    // Diagnostics: the provider this capsule sentence will route to (the same resolution the task uses),
    // so a capsule/chat difference can be compared without logging any content.
    val target = CapsuleCards.conversationOf(c)
    runCatching {
        val store = com.hmx.assistant.settings.ProviderStore.get(context)
        val choice = target?.let { ConversationStore.shared(context).runMainChoice(it) }
        com.hmx.assistant.settings.ModelRouteTrace.selection(
            store, com.hmx.assistant.settings.RouteEntry.Capsule, com.hmx.assistant.core.model.ModelRole.Main, choice,
        )
    }
    val mode = inputUi.followUpMode
    inputUi = CardInputUi()
    cardWindow?.setFocusable(false)
    if (shot != null) deliver(c, kind, shot, text, mode) else submit(c, kind, text, target, mode)
    refresh()
}

/** Press the input box to whomever you want to give it to at the moment ([kind]) to pronounce [text]; start saying Shijin [conversationId](starts a new one when null). */
internal fun CapsuleController.submit(c: CardView, kind: CardInputKind, text: String, conversationId: String?, mode: FollowUpMode = FollowUpMode.Steer) {
    val run = when (c) {
        is CardView.Detail -> c.run.run
        is CardView.Chat -> c.run?.run
        is CardView.Kept -> null
    }
    when (kind) {
        CardInputKind.Steer -> run?.let {
            if (mode == FollowUpMode.Queue) {
                TaskService.enqueueFollowUp(context, it.conversationId, UUID.randomUUID().toString(), text)
            } else {
                TaskService.start(context, text, it.conversationId, messageId = UUID.randomUUID().toString())
            }
        }
        CardInputKind.Answer -> run?.let { TaskService.answer(context, text, it.key) }
        CardInputKind.Continue -> run?.let { startIn(it.conversationId, text) }
        CardInputKind.Start -> startIn(conversationId ?: ConversationStore.shared(context).newConversation(), text)
    }
}

/**
 * The screenshot is sent with the postscript [words]: first save the conversation to which this sentence is going (the new conversation will be numbered at this time),
 * Then write it into a sentence with a screen ([UserScreenMessage]) and send it as usual; if it cannot be saved, it will not be sent.
 */
internal fun CapsuleController.deliver(c: CardView, kind: CardInputKind, shot: CapturedScreen, words: String, mode: FollowUpMode = FollowUpMode.Steer) {
    val access = (context.applicationContext as MaxApp).appAccess.current()
    if (shot.sourcePackages.isEmpty() || shot.sourcePackages.any { !access.canShare(it) }) {
        inputUi = inputUi.copy(screen = null)
        android.widget.Toast.makeText(context, tr(R.string.appaccess_share_expired), android.widget.Toast.LENGTH_SHORT).show()
        return
    }
    val conversationId = CapsuleCards.conversationOf(c) ?: ConversationStore.shared(context).newConversation()
    scope.launch {
        val saved = runCatching { (context.applicationContext as MaxApp).userScreens.save(conversationId, shot) }
            .onFailure { Log.w(TAG, "could not save the screen", it) }.getOrNull() ?: return@launch
        val latest = (context.applicationContext as MaxApp).appAccess.current()
        if (shot.sourcePackages.any { !latest.canShare(it) }) {
            inputUi = inputUi.copy(screen = null)
            android.widget.Toast.makeText(context, tr(R.string.appaccess_share_expired), android.widget.Toast.LENGTH_SHORT).show()
            return@launch
        }
        submit(c, kind, UserScreenMessage.compose(saved.id, words), conversationId, mode)
        refresh()
    }
}

/**
 * Double-click or screen-reading screenshot operation: Expand the card that will be opened by clicking, and hang the current screen on the preview of the existing input box.
 * Here we only take a screenshot and fill in [PendingScreen], but do not save it into the conversation or submit it. After the user checks the preview and presses the existing send key, [send] calls [deliver].
 * When the card does not have an input box (requiring you to accept and agree), there is no place to preview it, and it will only expand like clicking.
 */
internal fun CapsuleController.previewScreen() {
    val v = view ?: return
    if (capturing) return
    scope.launch {
        if (v.kind == CapsuleKind.Idle || v.kind == CapsuleKind.Notice) idle = loadIdle()
        val target = CapsuleCards.of(model.cardRuns(), follow, idle)
        val kind = target?.let(CapsuleCards::input)?.kind
        if (target == null || kind == null) {
            expand()
            return@launch
        }
        CapsuleCards.conversationOf(target)?.let { follow = it }
        open()
        refresh()
        val shot = captureScreen() ?: return@launch
        val thumb = withContext(Dispatchers.Default) { shot.jpeg?.let(::screenThumbnail) }
        if (expanded) inputUi = inputUi.copy(screen = PendingScreen(shot, thumb))
    }
}

/** Screenshot button in the card: take a screenshot and hang it on the input box, and you can add or not a sentence. */
internal fun CapsuleController.captureForCard() {
    if (capturing) return
    scope.launch {
        val shot = captureScreen() ?: return@launch
        val thumb = withContext(Dispatchers.Default) { shot.jpeg?.let(::screenThumbnail) }
        if (expanded) inputUi = inputUi.copy(screen = PendingScreen(shot, thumb))
    }
}

/**
 * Take a screenshot of the user's current screen: the input box is open and closed first (waiting for the input method to be removed), the floating layer is hidden, and it is really removed from the screen before taking a screenshot. It will come out immediately after the cut-off, and the icon will flash upward;
 * Then organize the words on the screen in the background. The front desk is MAX itself, and when the deadline is not reached, it is null.
 */
internal suspend fun CapsuleController.captureScreen(): CapturedScreen? {
    val service = windowOn ?: return null
    val w = window ?: return null
    val c = cardWindow ?: return null
    capturing = true
    try {
        if (inputUi.open) {
            closeInput()
            withTimeoutOrNull(IME_GONE_MS) { while (imeTop != null) delay(IME_POLL_MS) }
        }
        // Don’t draw anything in the empty window (the one with a star when expanded, the one with cards when collapsed), so you don’t have to wait for it.
        suspend fun <T> OverlayWindow.hidden(block: suspend () -> T): T = if (height > 0) hiddenWhile(block) else block()
        val store = (context.applicationContext as MaxApp).appAccess
        val sources = MainScreenCapture.sourcePackages(service) ?: return null
        if (context.packageName in sources || !store.current().available) return null
        for (pkg in sources) {
            if (!store.current().canShare(pkg) && !com.hmx.assistant.cap.phone.a11y.requestScreenShare(service, store, pkg, appLabel(pkg))) return null
        }
        val capture = w.hidden { c.hidden {
            if (MainScreenCapture.sourcePackages(service) != sources || sources.any { !store.current().canShare(it) }) null
            else MainScreenCapture.shoot(service)
        } } ?: return null
        val (shot, read) = capture
        if (MainScreenCapture.sourcePackages(service) != sources || sources.any { !store.current().canShare(it) }) {
            (shot as? ScreenAccessibility.MainShot.Ok)?.bitmap?.recycle()
            return null
        }
        flash++
        wake()
        val area = service.overlays().area()
        val r = MainScreenCapture.build(service, shot, read, area.insetTop, area.insetBottom) { ConfirmationNotifier.appLabel(context, it) }
        if (sources.any { !store.current().canShare(it) } || MainScreenCapture.sourcePackages(service) != sources) return null
        val captured = (r as? MainScreenCapture.Result.Captured)?.shot ?: return null
        return CapturedScreen(captured.jpeg, captured.screen, sources)
    } finally {
        capturing = false
    }
}

/**
 * Start saying [text] in the dialogue [conversationId]; other tasks will be queued up while running and will not be lost. The card then talks to this;
 * The idle card has also been changed to continue this conversation (the title of the new conversation is this sentence).
 */
internal fun CapsuleController.startIn(conversationId: String, text: String) {
    TaskService.start(context, text, conversationId)
    follow = conversationId
    idle = idle?.let { CardView.Chat(conversationId, title = if (it.target == conversationId) it.title else ScreenCopy.plain(text)) }
}
