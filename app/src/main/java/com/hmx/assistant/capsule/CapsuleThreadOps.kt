package com.hmx.assistant.capsule

import android.view.Choreographer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.hmx.assistant.chat.ConversationStore
import kotlinx.coroutines.withContext
import com.hmx.assistant.cap.phone.a11y.ScreenAccessibility
import com.hmx.assistant.task.ConfirmationNotifier
import com.hmx.assistant.core.run.record.RunEvent
import com.hmx.assistant.task.TaskService.Companion.isActive
import com.hmx.assistant.chat.ui.ScreenCopy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import com.hmx.assistant.capsule.CapsuleController.Companion.IME_SHRINK_JUMP_DP

// Capsule: loading, browsing history and timed fade-out of idle conversations
/** Click on the idle icon: first read which conversation the user is in at the moment ([loadIdle]), and then expand (back to [updateThread] to read). */
internal fun CapsuleController.openIdle() {
    scope.launch {
        idle = loadIdle()
        open()
        refresh()
    }
}

/**
 * The conversation that the idle card continues: the one where the user is in App, if there is no record, then the most recent one (see [CapsuleIdle]); if there is no record, open a new conversation.
 * Guessing not based on the time of the conversation file: the newly opened conversation does not have a file yet, the guess is the previous one.
 */
internal suspend fun CapsuleController.loadIdle(): CardView.Chat = withContext(Dispatchers.IO) {
    runCatching {
        val store = ConversationStore.shared(context)
        val recent = store.list().firstOrNull()?.let { CardView.Chat(it.id, title = it.title?.let(ScreenCopy::plain)) }
        CapsuleIdle.chat(store.currentChat(), recent) { id ->
            // Same as sidebar: name or first sentence given by the user
            (store.title(id) ?: store.turns(id).firstOrNull()?.userText)?.let(ScreenCopy::plain)
        }
    }.getOrElse { CardView.Chat(null) }
}

/**
 * The back-and-forth required for dialogue cards: read from the beginning after changing dialogues (read the most recent [CapsuleThreads.PAGE] rounds first); reread the recorded turns when a task in this dialogue appears, ends, or is removed.
 * (The dialogue will only be recorded in the round after the task is completed); at other times, it will only be rearranged according to the current task (the words in the answer will be longer). Clear it when it is not a dialogue card.
 */
internal fun CapsuleController.updateThread(chat: CardView.Chat?, runs: List<CapsuleRun>) {
    val id = chat?.target
    if (id == null) {
        threadJob?.cancel()
        threadOf = null
        past = null
        threadMark = null
        shownTurns = CapsuleThreads.PAGE
        // New dialogue for idle cards: back and forth is empty
        thread = if (chat != null) ChatThread(emptyList()) else null
        return
    }
    val mark = runs.filter { it.conversationId == id }.map { it.key to it.state.isActive() }
    if (id != threadOf) {
        threadOf = id
        past = null
        shownTurns = CapsuleThreads.PAGE
        thread = null
    }
    if (mark != threadMark) {
        threadMark = mark
        loadPast(id)
    }
    rebuildThread()
}

/** Arrange back and forth according to the noted turns and the tasks in the card at the moment; leave the notes blank until they are read. */
internal fun CapsuleController.rebuildThread() {
    val id = threadOf ?: return
    val p = past ?: return
    val live = CapsuleThreads.liveTail(model.cardRuns(), id, p.mapNotNull { it.turn.runId }.toSet())
    val built = CapsuleThreads.build(p, shownTurns, live, tasks.summarizing.value) { CapsuleThreads.places(it.run.exchange?.activities.orEmpty(), ::appLabel) }
    thread = pastTitle?.let { built.copy(title = it) } ?: built
}

/** The rounds recorded in the background reading conversation [id], together with the rounds of operations App and websites to be queued (read from the running record, and remember what has been read), will be rearranged after reading. */
internal fun CapsuleController.loadPast(id: String) {
    threadJob?.cancel()
    val known = HashMap(placesOf)
    val n = shownTurns
    threadJob = scope.launch {
        val (turns, found) = withContext(Dispatchers.IO) {
            val turns = runCatching { ConversationStore.shared(context).turns(id) }.getOrDefault(emptyList())
            turns to turns.takeLast(n).mapNotNull { it.runId }.filter { it !in known }.associateWith(::placesIn)
        }
        val title = withContext(Dispatchers.IO) { ConversationStore.shared(context).title(id) }
        placesOf += found
        if (threadOf != id) return@launch
        pastTitle = title
        past = turns.map { PastTurn(it, it.runId?.let(placesOf::get).orEmpty()) }
        rebuildThread()
    }
}

/** App and websites that have been operated during that run; when the records have been cleared or cannot be read, they will be empty (treated as pure chat). Adjusted in background thread. */
internal fun CapsuleController.placesIn(runId: String): List<String> = runCatching {
    CapsuleThreads.places(runStore.events(runId).filterIsInstance<RunEvent.Activity>()) { ConfirmationNotifier.appLabel(context, it) }
}.getOrDefault(emptyList())

/** Rolled to the top: Row forward [CapsuleThreads.PAGE] rounds (read App that they have operated on first). */
internal fun CapsuleController.loadEarlier() {
    val id = threadOf ?: return
    val p = past ?: return
    if (p.size <= shownTurns) return
    shownTurns += CapsuleThreads.PAGE
    loadPast(id)
}

/** Follow the input method on the user's screen: pop up, collapse, and reset when it becomes taller. The cards are only placed in the highest form in this round and do not change repeatedly with the candidate lines when typing (see [cardImeTop]). */
internal fun CapsuleController.watchIme(service: ScreenAccessibility) {
    imeJob?.cancel()
    imeJob = scope.launch {
        service.overlays().imeTop().collect {
            imeTop = it
            cardImeTop = CapsuleDocking.tallestImeTop(cardImeTop, it, dp(IME_SHRINK_JUMP_DP))
            place()
        }
    }
}

/** Calculate again when the model says it is done (in other words, shrink and disappear after completion). */
internal fun CapsuleController.schedule(at: Long?) {
    tick?.cancel()
    tick = at?.let { t ->
        scope.launch {
            delay((t - System.currentTimeMillis()).coerceAtLeast(0L))
            ticks.value++
        }
    }
}

/** Encountered: Restore immediately and restart the timer from now on. */
internal fun CapsuleController.wake() {
    lastActive = System.currentTimeMillis()
    fade()
}

internal fun CapsuleController.fade() {
    fadeJob?.cancel()
    val v = view ?: return
    val idleFor = if (lastActive == 0L) CapsuleFade.IDLE_MS else (System.currentTimeMillis() - lastActive).coerceAtLeast(0L)
    val wantHidden = CapsuleEdge.hidden(last?.hideAtEdge == true, v.kind, v.pill, v.needCount,
        expanded || capturing, dragging, talk.active, note != null, idleFor)
    // Collapse: First let one play once and close the animation ([OverlayMotion]'s open=false). After playing, move the window by [finishTuck] and change the semicircle in the next frame;
    // If you wake up again during the process of folding it (click it, drag it, or a new item comes), put the animation back.
    if (tucking && !wantHidden) tucking = false
    if (tuckPending && !wantHidden) {
        // I woke up at the frame just before changing the semicircle: the window moved back to the docking position without changing the semicircle.
        tuckJob?.cancel()
        tuckPending = false
        place()
    }
    val before = edgeHidden
    if (!wantHidden && edgeHidden) edgeHidden = false
    if (wantHidden && !edgeHidden && !tucking && !tuckPending) tucking = true
    alpha = if (expanded || dragging) 1f else CapsuleFade.alpha(v.kind, v.needCount, v.pill, idleFor, last?.opacity?.alpha ?: CapsuleIdleOpacity.DEFAULT.alpha)
    if (before != edgeHidden) {
        applyDrag()
        place()
    }
    if (!expanded && idleFor < CapsuleFade.IDLE_MS) fadeJob = scope.launch {
        delay(CapsuleFade.IDLE_MS - idleFor)
        fade()
    }
}

/**
 * After closing the animation effect, one of them has faded to the point of being invisible. First move the window outside the screen (there is nothing on this frame),
 * **The next frame** will be changed to a semicircle ([commitTuck]): the semicircle will be on the real edge as soon as it comes out, and will not flash at the docking position first.
 * The window size remains unchanged (the semicircle and the star share the same window, see [CapsuleEdge.tuckedOffset]).
 */
internal fun CapsuleController.finishTuck() {
    if (!tucking) return
    tucking = false
    tuckPending = true
    place()
    tuckJob?.cancel()
    // Even if the floating layer cannot receive the next frame, it must be changed: it cannot always stop at "the star has faded and the semicircle has not come out yet"
    tuckJob = scope.launch {
        delay(CapsuleController.TUCK_COMMIT_MS)
        commitTuck()
    }
    Choreographer.getInstance().postFrameCallback { commitTuck() }
}

/** The frame after [finishTuck]: The window is already outside the screen, replaced by a semicircle with an edge. */
internal fun CapsuleController.commitTuck() {
    if (!tuckPending) return
    tuckJob?.cancel()
    if (dragging || view == null) {
        tuckPending = false
        place()
        return
    }
    tuckPending = false
    edgeHidden = true
    applyDrag()
    place()
}

/** Only close the screen for the unfolded thing; stop when another thing is changed or folded. */
internal fun CapsuleController.watchPreview(key: String?) {
    if (key == previewKey) return
    previewKey = key
    previewJob?.cancel()
    previewJob = null
    preview = null
    zoomed = false
    val run = key?.let(::runFor) ?: return
    previewJob = scope.launch {
        launch { run.frames.collect { if (it == null) preview = null } }
        run.frames.filterNotNull().previewFrames(same = ::sameFrame).flowOn(Dispatchers.Default).collect {
            preview = it.takeIf { run.frames.value != null }
        }
    }
}

/** Cards on the page that are left running in the background: close the displayed screen (the same as the small screen of the task card). */
internal fun CapsuleController.watchKept(id: Long) {
    val key = "kept:$id"
    if (key == previewKey) return
    previewKey = key
    previewJob?.cancel()
    preview = null
    zoomed = false
    previewJob = scope.launch {
        keeper.frames().filterNotNull().previewFrames(same = ::sameFrame).flowOn(Dispatchers.Default).collect { preview = it }
    }
}
