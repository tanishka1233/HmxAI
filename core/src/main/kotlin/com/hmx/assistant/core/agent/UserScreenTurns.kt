package com.hmx.assistant.core.agent

import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.screen.user.UserScreen
import com.hmx.assistant.core.screen.user.UserScreenMessage
import com.hmx.assistant.core.screen.user.UserScreenPrompt
import com.hmx.assistant.core.screen.user.UserScreenSource
import kotlinx.coroutines.CancellationException
import java.time.ZoneId

/**
 * Screens sent by users in a task: Read out the instructions and screenshots, and replace the sentence with the screen as it is for the model (see [UserScreenPrompt]).
 * The screen in this sentence (the original words of the opening, the interruption) is full: that sentence, the screenshot (when [seesImages]), and the details; from the previous rounds, only one line is left.
 * Without [source](this entry point has no user screen), the line is left as is.
 */
internal class UserScreenTurns(
    private val source: UserScreenSource?,
    private val zone: ZoneId,
    private val seesImages: Boolean,
    /** If you can ask about the graph model (there is view_user_screen and graph graph model, the main model cannot see the graph), please tell me the details. */
    private val canAskVision: Boolean,
    private val image: (ByteArray) -> Part.Image,
    /** This sentence gives Quan a full screen (recorded in the evidence ledger). */
    private val seen: (UserScreen) -> Unit = {},
) {
    /**
     * Change the sentence: [said] is the user’s sentence (the original words to the model), [images] is connected in it, [details] is the following details (source → text);
     * [words] is the word typed by the user (only look at it for memory quotations, intention judgment, language prompts and language checks of answers).
     */
    class Rendered(val said: String, val images: List<Part>, val details: List<Pair<String, String>>, val words: String)

    private val cache = HashMap<String, UserScreen?>()

    /** When this sentence is attached to the screen, it is changed to the model; when it is not attached, it is null. */
    suspend fun render(raw: String): Rendered? {
        val p = UserScreenMessage.parse(raw)
        if (!p.hasScreen) return null
        val screens = p.screens.map { it to load(it) }
        screens.forEach { (_, s) -> s?.let(seen) }
        val said = screens.mapIndexed { i, (id, s) -> UserScreenPrompt.said(id, s, if (i == screens.lastIndex) p.words else "", zone) }
            .joinToString("\n")
        val images = if (!seesImages) emptyList() else screens.mapNotNull { (id, s) ->
            if (s == null || s.blocked) null else read { source?.image(id) }?.let(image)
        }
        val details = screens.mapNotNull { (_, s) ->
            s?.let { "user's screen · ${it.app}" to UserScreenPrompt.detail(it, p.words.isEmpty(), canAskVision && !it.blocked, zone) }
        }
        return Rendered(said, images, details, p.words)
    }

    /** What the user said in previous rounds (original words and interjections): Each line on the screen receives a line of explanation. */
    suspend fun collapse(turns: List<Turn>): List<Turn> {
        if (turns.none { t -> UserScreenMessage.has(t.userText) || t.steers.any(UserScreenMessage::has) }) return turns
        turns.flatMap { listOf(it.userText) + it.steers }.flatMap { UserScreenMessage.parse(it).screens }.distinct().forEach { load(it) }
        fun one(text: String) = UserScreenPrompt.collapse(text, { cache[it] }, zone)
        return turns.map { t -> t.copy(userText = one(t.userText), steers = t.steers.map(::one)) }
    }

    /** When answering with the screen (MAX double-clicked the capsule when asking you): Change it to a paragraph of text, and use the review tool to view the screenshot. */
    suspend fun asText(raw: String): String {
        val r = render(raw) ?: return raw
        return (listOf(r.said) + r.details.map { it.second }).joinToString("\n\n")
    }

    private suspend fun load(id: String): UserScreen? = cache.getOrPut(id) { read { source?.screen(id) } }

    private inline fun <T> read(block: () -> T?): T? =
        try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
}
