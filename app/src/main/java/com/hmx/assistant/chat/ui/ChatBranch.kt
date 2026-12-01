package com.hmx.assistant.chat.ui

import com.hmx.assistant.core.agent.QuoteMessage
import com.hmx.assistant.core.agent.AttachedPage
import com.hmx.assistant.core.screen.user.UserScreenMessage

/**
 * Can the [turn] round (starting from 0) be used as a branch point at this moment: the round is within the range, this round has ended, the dialogue is not blocked ([blocked]: there are tasks running or queued,
 * Deleting, the input box is busy, etc. are calculated by the caller). Whether the menu shows "branch from here" and whether to do something after clicking it, just look at it.
 */
internal fun canBranchAt(exchanges: List<Exchange>, turn: Int, blocked: Boolean): Boolean =
    !blocked && turn in exchanges.indices && exchanges[turn].status.branchable

/** In the [turn] round, can you "ask again from here" at this moment: can it branch ([canBranchAt]), and what the user said in this round is not empty. Just look at it for menus and actions. */
internal fun canRetryAt(exchanges: List<Exchange>, turn: Int, blocked: Boolean): Boolean =
    canBranchAt(exchanges, turn, blocked) && exchanges[turn].goal.isNotBlank()

/** The round in the message key `<prefix><turn>`; if it is not a message of this type, it is null. */
private fun turnOf(key: String, prefix: String): Int? =
    if (key.startsWith(prefix)) key.removePrefix(prefix).toIntOrNull() else null

/**
 * Can this message of long press be used as a branch point: only the answer of MAX (`r<turn>`) and [canBranchAt] is true, return to the round, otherwise null.
 * User words, interruptions, status cards, and process lines do not count.
 */
internal fun branchableTurn(exchanges: List<Exchange>, key: String, blocked: Boolean): Int? =
    turnOf(key, "r")?.takeIf { canBranchAt(exchanges, it, blocked) }

/** This round has ended (success, failure, and being stopped are all counted); those that are running, waiting for you to process, and queued are not counted. */
internal val ExchangeStatus.branchable: Boolean
    get() = when (this) {
        is ExchangeStatus.Done, is ExchangeStatus.Failed, is ExchangeStatus.Cancelled -> true
        else -> false
    }

/** The results of "ask again from here": new conversation number, pre-filled text, whether the original message has attachments/screens to be re-added. */
data class BranchRetry(
    val conversationId: String,
    val prefill: String,
    val needsReattach: Boolean,
    val failures: List<com.hmx.assistant.chat.RetryAttachmentResult> = emptyList(),
    val screenNeedsReattach: Boolean = false,
)

/**
 * Which of the user's own words can be "asked again from here" by long-pressing: `u<turn>` and [canRetryAt] returns to the round if [canRetryAt] is established, otherwise null.
 * Interruptions (`m…`), replies, and status cards do not count.
 */
internal fun retryableTurn(exchanges: List<Exchange>, key: String, blocked: Boolean): Int? =
    turnOf(key, "u")?.takeIf { canRetryAt(exchanges, it, blocked) }

/** The text that can be asked again in the original sentence: remove the web page description, quotation, attachment line and screen line; it will be empty when only attachments/screens are sent. */
internal fun retryText(raw: String): String =
    UserScreenMessage.parse(AttachmentMessage.parse(QuoteMessage.words(AttachedPage.words(raw))).words).words.trim()

/** The original message contains attachments or screens: they will not be automatically attached when you ask again, and the interface will prompt you to re-add them accordingly. */
internal fun needsReattach(raw: String): Boolean {
    val attached = AttachmentMessage.parse(QuoteMessage.words(AttachedPage.words(raw)))
    return attached.hasAttachments || UserScreenMessage.parse(attached.words).hasScreen
}
