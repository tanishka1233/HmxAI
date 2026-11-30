package com.hmx.assistant.core.agent

import com.hmx.assistant.core.screen.observation.Untrusted

/**
 * MAX A round of "notification reminders" written into the conversation (active ability): When the user clicks on the reminder, MAX lists the selected notifications into one message.
 * If there is no user in this round ([Turn.userText] is empty); the title and text in [Turn.outcome] are written by someone else App. The reason is that the model looked at those words and wrote them:
 * They are all third-party text and are not the user's words or instructions at any time.
 *
 * It is the same as the rounds written by App for scheduled reminders (`reminder:`) and task interruptions (`interrupted:`). It is only recognized by the prefix of [Turn.runId] without adding additional fields:
 * The format of the session file remains unchanged and is still recognized after branching and restarting.
 *
 * How to treat it everywhere after it is recognized (it is written in the place where it is used): do not say "user said" when handing it over to the model, and set the entire set of untrustworthy marks ([Conversation.context], history_read);
 * In a dialogue with this kind of round ([tainted]), "last round confirmation" cannot be used to refer to other rounds, the memory is not automatically retrieved after the task is completed, and payment is still asked first in autonomous mode.
 */
object NoticeTurn {
    /** The notification reminds the [Turn.runId] prefix of that round (followed by a random number; there is no corresponding running record). */
    const val RUN_PREFIX = "notice:"

    fun isNotice(t: Turn): Boolean = t.runId?.startsWith(RUN_PREFIX) == true

    /** Are there any notification reminders in this conversation? Ask about all the rounds saved, not the most recent rounds fed to the model: remind that the dialogue will still count after that round slides out of the window. */
    fun tainted(turns: List<Turn>): Boolean = turns.any(::isNotice)

    private val TAG = Regex("<\\s*/?\\s*untrusted", RegexOption.IGNORE_CASE)

    /**
     * Put the untrusted mark on the model when it is handed over. It doesn't count when you save it, you have to re-set it every time you hand it over; the marks that come with the text (open, closed, and blank in between) are broken first,
     * Don't close this layer in advance ([Untrusted.wrap] Just write the end mark exactly word for word.
     */
    fun untrusted(text: String): String = Untrusted.wrap(text.replace(TAG, "(untrusted"))
}
