package com.hmx.assistant.capsule

import com.hmx.assistant.R
import com.hmx.assistant.cap.web.KeptPage
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.i18n.trPlural
import com.hmx.assistant.task.ConfirmationCopy
import com.hmx.assistant.task.ConfirmationNotifier
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.chat.ui.Exchange
import com.hmx.assistant.chat.ui.ExchangeStatus
import com.hmx.assistant.settings.ui.StatusCopy

/**
 * One thing in the card: [kind]/[line] is consistent with the thing on the capsule; [startedAt] exists when running, etc. (displays the time);
 * [ahead]/[[behind] are the ones in front of it and behind it in the takeover queue (the main screen only delivers one App at a time).
 */
data class CardRun(
    val run: CapsuleRun,
    val kind: CapsuleKind,
    val line: String,
    val startedAt: Long? = null,
    val ahead: Int = 0,
    val behind: Int = 0,
)

/**
 * What does the card show now: The card only says one thing, not a list (how to pick [CapsuleCards.of]). The thing that is being operated on App or the web page at the moment is the task card ([Detail]),
 * Otherwise, it is the dialogue card of that dialogue ([Chat]); when there is no task (the switch is "always displayed"), it is also the dialogue card without tasks.
 */
sealed interface CardView {
    /** Task card: small screen, steps, things you need to do and buttons. */
    data class Detail(val run: CardRun, val content: CardContent) : CardView

    /**
     * Conversation Card: [conversationId] The back and forth of that conversation (see [ChatThread]). With [run] it's the conversation where that thing is, [content] it's what it looks like at the moment
     * (The button is fixed below the conversation when you are asked to answer or agree). When there is no task, it is an idle card: it will continue with the conversation the user is currently in ([current]), and if there is no record, it will continue with the most recent one.
     * That ([title] is its title); [fresh] is a new dialogue; when there is no dialogue, [conversationId] is null, and only a new dialogue can be opened.
     */
    data class Chat(
        val conversationId: String?,
        val run: CardRun? = null,
        val content: CardContent? = null,
        val title: String? = null,
        val fresh: Boolean = false,
        /**
         * The user is currently in this conversation in App (see [CapsuleIdle]): other conversations that have ended and are still pending do not grab the card.
         * The card at the bottom that says "Continue recent conversations" is false.
         */
        val current: Boolean = false,
    ) : CardView {
        /** Which conversation is listed in the card, and which conversation will go into when sending a message: the new conversation of an idle card is null (a new one is opened by the caller). */
        val target: String? get() = if (fresh) null else conversationId
    }

    /** The page left running in the background: real-time screen, how long it takes to close automatically, which conversation it comes from, "open conversation" and "close web page". There is no input box. */
    data class Kept(val page: KeptPage) : CardView
}

/** Who should give the words in the input box at the bottom of the card: interrupt the running task, answer MAX's question, continue the same conversation, and start talking when you are free. */
enum class CardInputKind { Steer, Answer, Continue, Start }

data class CardInput(val hint: String, val kind: CardInputKind)

/** The contents placed according to the status in the details; buttons are converted into existing actions of the task service. */
sealed interface CardContent {
    /** Working: the steps that have been done (at most [CapsuleCards.STEPS] steps), the last step is being done at the moment; it stops on the right side of the input box. */
    data class Working(val steps: List<String>) : CardContent

    /**
     * Want you to take over: [need] is the sentence "Need you:...", [body] is why (if written in the model, add the product, amount, and address when paying);
     * When ranking behind other takeovers, [canTakeOver] is false, [queueLine] to indicate the order.
     */
    data class Takeover(val need: String, val body: String, val queueLine: String?, val canTakeOver: Boolean) : CardContent

    /** You are required to agree to a money-spending operation (you can only agree to this once): the same set of words and number [key] as the confirmation card on the conversation page. */
    data class Confirm(val title: String, val body: String, val key: Int) : CardContent

    /** MAX asks you: If [options] is given, it will be listed as a button; if there is no option, type the answer in MAX (the input in the card will be done next). */
    data class Question(val prompt: String, val options: List<String>) : CardContent

    /** Waiting for conditions: why stop; [resumable], give "continue". */
    data class Held(val why: String, val resumable: Boolean) : CardContent

    /** Done/Not Done/Stopped: The answer is in the back and forth of the dialogue card. */
    data class Result(val kind: CapsuleKind) : CardContent
}

/** The pure logic of the card content: which item to choose, task card or dialogue card, what to put in each state, and which steps to take. */
object CapsuleCards {
    /** Take a few steps at most during work (just to limit the memory): the section in the card is as high as the small screen. Scroll up to see the old steps that cannot be placed. */
    const val STEPS = 50

    val QUEUED_AHEAD: String get() = tr(R.string.card_queued_ahead)

    /**
     * Which item is displayed when expanded (only one item, no list, and no switching in the card; if there are other things at the same time, go to the dialogue page of MAX to see):
     * First, the task of the conversation ([follow]) that was just posted in the card (the one in progress is given priority), so that the user can see the answer in the card;
     * Otherwise, take the first item in the order of [runs] - [CapsuleModel.cardRuns] has been queued for you to handle (take over, agree, answer) first, and then the items in progress.
     * The last one has just ended and has not disappeared; when there is nothing left, the page left after the task is still running in the background ([kept]) is its card.
     * There is no more [idle](collapsed when null). See [taskCard] for whether the selected item is a task card or a dialogue card.
     *
     * When [idle] is the conversation that the user is currently in ([CardView.Chat.current]), other conversations that have ended and are still pending will not grab the card:
     * Otherwise, if you open a new conversation on the conversation page, you will still see the result card of the previous conversation when you click on the capsule.
     */
    fun of(runs: List<CardRun>, follow: String? = null, idle: CardView.Chat? = null, kept: KeptPage? = null): CardView? {
        val pick = follow?.let { f ->
            runs.firstOrNull { it.run.conversationId == f && it.kind.active } ?: runs.firstOrNull { it.run.conversationId == f }
        } ?: runs.firstOrNull()
        // Only push out the item that "has ended in other conversations and is still hanging"; if there is no item left, the page left will still be its card (see kept together)
        val elsewhere = idle?.current == true && pick != null && !pick.kind.active && pick.run.conversationId != idle.conversationId
        if (elsewhere) return idle
        pick ?: return kept?.let(CardView::Kept) ?: idle
        return if (taskCard(pick)) CardView.Detail(pick, content(pick))
            else CardView.Chat(pick.run.conversationId, pick, content(pick))
    }

    /**
     * Press the current status, do not press the past: it is not over yet, and the task card currently operating App or web page ([CapsuleRun.onScreen) is a task card;
     * Others (pure chats, those that have ended, including those that have operated App, and those that have responded after completing the transaction) are all conversation cards.
     */
    fun taskCard(r: CardRun): Boolean = r.kind.active && r.run.onScreen

    val HINT_STEER: String get() = tr(R.string.chat_placeholder_busy)
    val HINT_ANSWER: String get() = tr(R.string.card_hint_answer)
    val HINT_CONTINUE: String get() = tr(R.string.card_hint_continue)
    val HINT_START: String get() = tr(R.string.chat_empty_prompt)

    /** Is there an input box at the bottom of the card? Who should I hand it to? When I want you to take over or when I want your consent (deal with that matter first); the free card is the beginning. */
    fun input(card: CardView): CardInput? = when (card) {
        is CardView.Chat -> card.content?.let(::inputFor) ?: CardInput(HINT_START, CardInputKind.Start).takeIf { card.run == null }
        is CardView.Detail -> inputFor(card.content)
        is CardView.Kept -> null
    }

    private fun inputFor(content: CardContent): CardInput? = when (content) {
        is CardContent.Working, is CardContent.Held -> CardInput(HINT_STEER, CardInputKind.Steer)
        is CardContent.Question -> CardInput(HINT_ANSWER, CardInputKind.Answer)
        is CardContent.Result -> CardInput(HINT_CONTINUE, CardInputKind.Continue)
        is CardContent.Takeover, is CardContent.Confirm -> null
    }

    /**
     * The words in the card input box (together with the screenshot) enter which dialogue: task cards and dialogue cards with tasks are the dialogue in which that thing is located; idle cards are the dialogue that follows it.
     * null when a new conversation is selected or there is no conversation yet (a new one is opened by the caller).
     */
    fun conversationOf(card: CardView): String? = when (card) {
        is CardView.Detail -> card.run.run.conversationId
        is CardView.Chat -> card.run?.run?.conversationId ?: card.target
        is CardView.Kept -> card.page.conversationId
    }

    /** When the task is still in progress (working, MAX asking you, etc.), the stop key on the right side of the input box will stop which item; at other times, it is null. */
    fun stopKey(card: CardView): String? {
        val (run, content) = when (card) {
            is CardView.Detail -> card.run to card.content
            is CardView.Chat -> (card.run ?: return null) to (card.content ?: return null)
            is CardView.Kept -> return null
        }
        val live = content is CardContent.Working || content is CardContent.Question || content is CardContent.Held
        return run.run.key.takeIf { live }
    }

    fun content(r: CardRun): CardContent {
        val ex = r.run.exchange
        return when (val s = r.run.state) {
            is TaskState.WaitingTakeover -> CardContent.Takeover(
                need = r.line,
                body = listOfNotNull(s.message.trim().ifEmpty { null }, StatusCopy.paymentLines(s.item, s.amount, s.address)).joinToString("\n"),
                queueLine = when {
                    r.ahead > 0 -> QUEUED_AHEAD
                    r.behind > 0 -> trPlural(R.plurals.capsule_behind, r.behind)
                    else -> null
                },
                canTakeOver = r.ahead == 0 && r.kind == CapsuleKind.NeedTakeover,
            )
            is TaskState.WaitingConfirmation -> (ex?.status as? ExchangeStatus.NeedsConfirmation)
                ?.let { CardContent.Confirm(it.title, it.body, it.key) }
                // Before this Q&A was launched (just started following), the package name was used instead of App.
                ?: CardContent.Confirm(
                    ConfirmationCopy.title(s.request), ConfirmationCopy.detail(s.request, s.request.app),
                    ConfirmationNotifier.requestKey(s),
                )
            is TaskState.WaitingInput -> CardContent.Question(s.prompt.trim(), s.options.orEmpty().filter(String::isNotBlank))
            is TaskState.Held -> CardContent.Held(s.reason.why.trim().ifEmpty { tr(R.string.capsule_hold) }, s.reason.resumable)
            is TaskState.Succeeded -> CardContent.Result(CapsuleKind.Done)
            is TaskState.Failed -> CardContent.Result(CapsuleKind.Failed)
            TaskState.Cancelled -> CardContent.Result(CapsuleKind.Cancelled)
            else -> CardContent.Working(steps(ex, r.line))
        }
    }

    /** The most recent [STEPS] step (oldest first): what was actually done (the same statement as the steps on the dialogue page), the sentence you are doing at the moment is different from the last step and comes next. */
    fun steps(ex: Exchange?, line: String): List<String> {
        val done = ex?.steps.orEmpty().map { it.text }
        val all = if (line.isNotBlank() && done.lastOrNull() != line) done + line else done
        return all.takeLast(STEPS)
    }

    /** The small print on the top of the card says what status the thing is in. */
    fun status(kind: CapsuleKind): String = when (kind) {
        CapsuleKind.HandedOver -> tr(R.string.capsule_handed_over)
        CapsuleKind.NeedTakeover -> tr(R.string.takeover_title)
        CapsuleKind.NeedConfirm -> tr(R.string.chat_wait_approval)
        CapsuleKind.NeedAnswer -> tr(R.string.chat_wait_answer)
        CapsuleKind.NeedStep -> tr(R.string.takeover_title)
        CapsuleKind.Held -> tr(R.string.capsule_hold)
        CapsuleKind.Running -> tr(R.string.capsule_running)
        CapsuleKind.Done -> tr(R.string.capsule_done)
        CapsuleKind.Failed -> tr(R.string.capsule_failed)
        CapsuleKind.Cancelled -> tr(R.string.capsule_stopped)
        CapsuleKind.KeptPage -> tr(R.string.kept_capsule)
        CapsuleKind.Notice -> tr(R.string.notice_hint_title)
        CapsuleKind.Idle -> "MAX"
    }

    /** Whether to place a small virtual screen image next to this kind of content (it also needs to be a real picture): when working, asking you to take over, and waiting for conditions. */
    fun showsScreen(content: CardContent): Boolean =
        content is CardContent.Working || content is CardContent.Takeover || content is CardContent.Held
}
