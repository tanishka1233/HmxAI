package com.hmx.assistant.chat

import com.hmx.assistant.core.agent.AttachmentLines
import com.hmx.assistant.core.agent.QuoteMessage
import com.hmx.assistant.core.agent.Turn
import com.hmx.assistant.core.agent.AttachedPage
import com.hmx.assistant.core.cap.web.WebUrlPolicy
import com.hmx.assistant.core.screen.user.UserScreenMessage
import com.hmx.assistant.chat.ui.AttachmentMessage
import com.hmx.assistant.chat.ui.ChatTarget
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

/**
 * One hit. [inTitle] means there are words in the title; the fragment is taken from the text. If there is no suitable text fragment, it is null.
 * [target] is the chat message where the body hit is; only the title hit is null.
 */
data class ConversationHit(
    val id: String,
    val inTitle: Boolean,
    val snippet: String?,
    val score: Int,
    val target: ChatTarget? = null,
)

/** The result of a text search; [truncated] is true to indicate that there are more hits that have not been returned. */
data class SearchResult(val hits: List<ConversationHit>, val truncated: Boolean = false)

/**
 * Sidebar search: Check the conversation title and visible text in the conversation (the user's words and comments are taken as displayed on the bubble, see [shown]; assistant's answer).
 *
 * The text is cached according to the modification time of the conversation file: the file will not be parsed if it does not change. To read the file go [turnsOf](that is, [ConversationStore]'s parsing),
 * Without taking the store lock, the background task will not be blocked by the search when it is finished and added to the dialogue.
 */
class ConversationSearch(
    private val fileOf: (String) -> File,
    private val turnsOf: (File) -> List<Turn>?,
) {
    /** A cached text. [updatedAt] is [ConversationSummary.updatedAt], reread it if it changes. */
    private data class Entry(val updatedAt: Long, val body: Body)

    /** A visible text and its corresponding message in the chat page. */
    private data class Segment(val text: String, val target: ChatTarget)

    /** The visible text in a conversation is in the order of appearance; the fragments are taken from one of the paragraphs. */
    private data class Body(val segments: List<Segment>, val firstUser: String?)

    private val lock = Any()
    private val cache = HashMap<String, Entry>()

    /**
     * Only the title is checked (pure memory), and it is displayed immediately when input. The title only counts if all the words are in it;
     * There is a word that is only in the main text and will not be displayed until [search] finishes scanning the main text.
     */
    fun titleMatches(query: String, candidates: List<ConversationSummary>): List<ConversationHit> {
        val terms = termsOf(query)
        if (terms.isEmpty()) return emptyList()
        val hits = candidates.mapNotNull { c ->
            val inTitle = terms.map { c.title.contains(it, ignoreCase = true) }
            if (inTitle.any { !it }) return@mapNotNull null
            ConversationHit(
                c.id, inTitle = true, snippet = null,
                score = score(titleAll = true, bodyAll = false, titleCount = terms.size, titlePrefix = prefix(c.title, terms.first())),
            )
        }
        return ranked(hits, candidates).take(MAX_HITS)
    }

    /** Check the title and text. Called in the IO thread; check for cancellation once after reading each dialogue, and stop early if the input changes. */
    suspend fun search(query: String, candidates: List<ConversationSummary>): SearchResult {
        val terms = termsOf(query)
        if (terms.isEmpty()) return SearchResult(emptyList())
        val hits = ArrayList<ConversationHit>(candidates.size)
        val alive = HashSet<String>(candidates.size)
        for (c in candidates) {
            currentCoroutineContext().ensureActive()
            alive += c.id
            val body = if (c.updatedAt == 0L) Body(emptyList(), null) else body(c)
            val inTitle = terms.map { c.title.contains(it, ignoreCase = true) }
            val inBody = terms.map { t -> body.segments.any { it.text.contains(t, ignoreCase = true) } }
            // Each word appears in at least one place in the title or text
            if (inTitle.indices.any { !inTitle[it] && !inBody[it] }) continue
            val titleAll = inTitle.all { it }
            val best = bestSegment(body.segments, terms)
            // The title is the first sentence (or the file name when only one file is sent), and when the title has been hit, the same sentence is no longer repeated as a fragment.
            val snippet = best?.takeIf { !(titleAll && (it.text == body.firstUser || it.text == c.title)) }?.let(::window)
            hits += ConversationHit(
                c.id, inTitle = inTitle.any { it }, snippet = snippet,
                score = score(titleAll, inBody.all { it }, inTitle.count { it }, prefix(c.title, terms.first())),
                target = best?.target,
            )
        }
        synchronized(lock) { cache.keys.retainAll(alive) }
        val sorted = ranked(hits, candidates)
        return SearchResult(sorted.take(MAX_HITS), truncated = sorted.size > MAX_HITS)
    }

    /** Clear the text cache; called when the sidebar is closed, so as not to occupy the text of all conversations after one search. */
    fun clear() {
        synchronized(lock) { cache.clear() }
    }

    private fun body(c: ConversationSummary): Body {
        val cached = synchronized(lock) { cache[c.id] }
        if (cached != null && cached.updatedAt == c.updatedAt) return cached.body
        val turns = runCatching { turnsOf(fileOf(c.id)) }.getOrNull().orEmpty()
        val segments = ArrayList<Segment>()
        turns.forEachIndexed { index, turn -> segments += visibleText(turn, index) }
        // Only look at the first round: only the attachment is sent in the first sentence, and the words it typed in the screen are empty. If you do not take the words from the next round, they will be added.
        val firstUser = turns.firstOrNull()?.let { shown(it.userText).first() }?.takeIf(String::isNotBlank)
        val body = Body(segments, firstUser)
        synchronized(lock) { cache[c.id] = Entry(c.updatedAt, body) }
        return body
    }

    /**
     * The words visible to the user and the assistant in a round; only one copy of the words repeated in the same round is kept. Press [shown] to get the user's words and comments;
     * [Turn.result] is the determined ending code (done, partial...). The dialogue page is not displayed and is not used for searching.
     */
    private fun visibleText(t: Turn, turnIndex: Int): List<Segment> = buildList {
        fun put(s: String?, target: ChatTarget) {
            s?.takeIf(String::isNotBlank)?.let { add(Segment(it, target)) }
        }
        shown(t.userText).forEach { put(it, ChatTarget.Message(turnIndex, null)) }
        t.steers.forEachIndexed { index, steer ->
            shown(steer).forEach { put(it, ChatTarget.Message(turnIndex, index)) }
        }
        t.finishedReplies.forEachIndexed { index, reply ->
            put(reply, ChatTarget.Reply(turnIndex, index, interrupted = false))
        }
        t.interruptedReplies.forEachIndexed { index, reply ->
            put(reply, ChatTarget.Reply(turnIndex, index, interrupted = true))
        }
        put(t.outcome, ChatTarget.Status(turnIndex))
        put(t.note, ChatTarget.Status(turnIndex))
    }.distinctBy { it.text }

    /**
     * The words displayed on the bubble in the user's words (starting words, interruptions) are split in the same way as bubbles: the web page displays the website and the selected word, and the quote displays the quoted paragraph.
     * The file card displays the file name (photos only display images), and the screen displays screenshots. The page description lines, the reference header, the path in the attachment line, and the screen line are not displayed.
     * It is not used for searching (the side column title also removes these and then compared); it is on the file size card, and it is not used for searching, so as to avoid searching for "KB" and hitting every conversation with attachments.
     * The first item is the word typed by the user this time, which may be an empty string.
     */
    private fun shown(text: String): List<String> {
        val paged = AttachedPage.parse(text)
        val quoted = QuoteMessage.parse(paged.words)
        val attached = AttachmentLines.parse(quoted.words)
        val words = UserScreenMessage.parse(attached.words).words
        val page = paged.page
        val files = attached.files.map { (path, _) -> path.substringAfterLast('/') }.filterNot(AttachmentMessage::isPhoto)
        return listOf(words) + listOfNotNull(page?.let { WebUrlPolicy.host(it.url) ?: it.url }, page?.selection, quoted.quote?.text) + files
    }

    /** Select the paragraph with the most hit words; if there are the same number of words, the one with the highest hit position will be selected. */
    private data class Best(val text: String, val target: ChatTarget, val index: Int, val length: Int)

    private fun bestSegment(segments: List<Segment>, terms: List<String>): Best? {
        var best: Best? = null
        var bestCount = 0
        for (seg in segments) {
            var count = 0
            var first = -1
            var firstLength = 0
            for (term in terms) {
                val i = seg.text.indexOf(term, ignoreCase = true)
                if (i < 0) continue
                count++
                if (first < 0 || i < first) {
                    first = i
                    firstLength = term.length
                }
            }
            if (count == 0) continue
            if (count > bestCount || (count == bestCount && (best == null || first < best.index))) {
                best = Best(seg.text, seg.target, first, firstLength)
                bestCount = count
            }
        }
        return best
    }

    /** Leave a paragraph before and after the hit, wrap the line into a space, and add an ellipsis at the truncation point. */
    private fun window(best: Best): String {
        val text = best.text
        val start = (best.index - SNIPPET_BEFORE).coerceAtLeast(0)
        val end = (best.index + best.length + SNIPPET_AFTER).coerceAtMost(text.length)
        val head = if (start > 0) "…" else ""
        val tail = if (end < text.length) "…" else ""
        val piece = text.substring(safeStart(text, start), safeEnd(text, end)).replace(SPACE, " ").trim()
        return head + piece + tail
    }

    /** Don't cut the agent pair of emoji in half: when the starting point falls on the lower agent, move it forward one position. */
    private fun safeStart(text: String, index: Int): Int {
        var i = index.coerceIn(0, text.length)
        if (i in 1 until text.length && Character.isLowSurrogate(text[i]) && Character.isHighSurrogate(text[i - 1])) i--
        return i
    }

    /** When the end point falls on the low agent, move back one position to keep this pair intact. */
    private fun safeEnd(text: String, index: Int): Int {
        var i = index.coerceIn(0, text.length)
        if (i in 1 until text.length && Character.isLowSurrogate(text[i]) && Character.isHighSurrogate(text[i - 1])) i++
        return i
    }

    private fun score(titleAll: Boolean, bodyAll: Boolean, titleCount: Int, titlePrefix: Boolean): Int =
        (if (titleAll) 100 else if (titleCount > 0) 40 else 0) +
            (if (bodyAll) 30 else 0) +
            titleCount * 5 +
            (if (titlePrefix) 15 else 0)

    private fun prefix(title: String, term: String): Boolean = title.startsWith(term, ignoreCase = true)

    /** The one with the highest score goes first; the one with the same time score that is at the top is first, and then the one with the most recent change is ranked. */
    private fun ranked(hits: List<ConversationHit>, candidates: List<ConversationSummary>): List<ConversationHit> {
        val byId = candidates.associateBy { it.id }
        return hits.sortedWith(
            compareByDescending<ConversationHit> { it.score }
                .thenByDescending { byId[it.id]?.pinnedAt != null }
                .thenByDescending { byId[it.id]?.updatedAt ?: 0L }
                .thenBy { it.id },
        )
    }

    companion object {
        /** The maximum number of items returned at one time; any more items will only be displayed. */
        const val MAX_HITS = 100

        private const val MAX_TERMS = 8
        private const val SNIPPET_BEFORE = 24
        private const val SNIPPET_AFTER = 48
        // The \s of Java only recognizes ASCII spaces. The full-width spaces in the Chinese input method and the pasted NBSP are also counted as separators.
        private val SPACE = Regex("[\\s\\u3000\\u00A0]+")

        /** The query is divided into keywords: separated by white space, empty and repeated ones are not counted, up to 8. */
        fun termsOf(query: String): List<String> =
            query.trim().split(SPACE).filter(String::isNotEmpty).distinct().take(MAX_TERMS)
    }
}
