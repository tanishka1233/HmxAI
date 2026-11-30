package com.hmx.assistant.core.agent

import com.hmx.assistant.core.screen.user.UserScreenMessage
import com.hmx.assistant.core.tool.ToolDispatcher

/**
 * The user's own words in one sentence (the same caliber for opening, interjecting, answering follow-up questions, and checking orders at the front desk). The language check of language prompts and answers only looks at the words he typed this time ([typed]);
 * Quotations of memory, skills, and the original words checked when the front desk dispatches orders will also recognize the words he quoted himself ([said]), and the answers quoted by MAX will not be counted.
 */
object UserWords {
    /**
     * [text] is the sentence after removing the screen description (see [UserScreenTurns]); then remove the page description of the browser page ([ToolDispatcher.userWords]),
     * The first quoted paragraph ([QuoteMessage]) and the last attachment line ([AttachmentLines]). If there are none, it means the original words; if only a paragraph is quoted, only words are selected, and only attachments are included, it is empty.
     */
    fun typed(text: String, tools: ToolDispatcher): String = typed(tools.userWords(text))

    /** In addition to [typed], when quoting what the user said himself, the quoted paragraph is included (the dialogue page quotes are the words he typed at the time) and placed in front; when quoting the answer of MAX, only [typed] is quoted. */
    fun said(text: String, tools: ToolDispatcher): String = said(tools.userWords(text))

    /**
     * The caliber used by the front desk: The front desk does not have a tool distributor. The screen description ([UserScreenMessage]) and the page description of the browser page ([AttachedPage]) are removed first, and then the same as [said].
     * The answers and attachment lines cited by MAX are not counted as words spoken by the user and cannot be verified by the front desk when dispatching orders.
     */
    fun saidToDesk(text: String): String = said(AttachedPage.words(UserScreenMessage.parse(text).words))

    /** [text] Descriptions of each ability have been removed. */
    private fun typed(text: String): String = AttachmentLines.words(QuoteMessage.words(text))

    private fun said(text: String): String {
        val own = QuoteMessage.parse(text).quote?.takeIf { it.from == QuoteMessage.From.You }?.text
        return listOfNotNull(own, typed(text)).filter { it.isNotBlank() }.joinToString("\n")
    }
}
