package com.hmx.assistant.chat

import com.hmx.assistant.core.agent.AttachedPage
import com.hmx.assistant.core.agent.SystemPrompt
import com.hmx.assistant.core.model.Author
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.Role
import com.hmx.assistant.core.prompt.Prompts
import com.hmx.assistant.core.screen.user.UserScreenMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.Character.UnicodeScript

/**
 * The title of the dialogue: Please ask the model to mention it once when the first sentence is sent out, and do not change it after that. The model only gets the text of the first sentence (without the screen, history and other content);
 * If it cannot be retrieved (no model, error, timeout, response does not look like the title), nothing will be remembered, and the interface will still use the first sentence.
 */
object ConversationTitler {
    const val TIMEOUT_MS = 8_000L
    private const val MAX_TITLE_CJK = 16
    private const val MAX_TITLE_ALPHABETIC = 40
    private const val MAX_INPUT = 400

    /**
     * When the dialogue [id] has no title and no rounds have been saved, press [first] to start a new one and write it down. [models] Try them in order (lightweight model first, main model at the bottom).
     * I can't afford it when I only send the screen and no text. Never throw (throw out as usual if cancelled).
     */
    suspend fun ensure(
        store: ConversationStore,
        id: String,
        first: String,
        models: () -> List<ChatModel>,
        language: String? = null,
    ) {
        if (store.title(id) != null || store.turns(id).isNotEmpty()) return
        val title = generate(models(), first, language = language) ?: return
        store.setTitle(id, title)
    }

    suspend fun generate(
        models: List<ChatModel>,
        first: String,
        timeoutMs: Long = TIMEOUT_MS,
        language: String? = null,
    ): String? {
        // The description of the webpage is not the first sentence; it only contains the selected word. When there is no words, press the selected word to start.
        val page = AttachedPage.parse(first)
        val said = page.words.ifBlank { page.page?.selection.orEmpty() }
        val words = UserScreenMessage.parse(said).words.take(MAX_INPUT)
        if (words.isBlank()) return null
        val input = "<message>\n" + words.replace(TAG, "") + "\n</message>"
        val messages = listOf(Message(Role.User, listOf(Part.Text(input)), Author.User))
        val systemPrompt = SystemPrompt.withLanguage(Prompts.role("conversation_title"), language)
        for (m in models.distinct()) {
            val title = try {
                withTimeoutOrNull(timeoutMs) {
                    val reply = m.complete(systemPrompt, messages, emptyList())
                    clean(reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text })
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (title != null) return title
        }
        return null
    }

    private val TAG = Regex("</?\\s*message\\s*>", RegexOption.IGNORE_CASE)
    private val WRAP = "\"'“”‘’「」『』《》`*#".toSet()
    private val TAIL = "。.!！?？,，;；:：、 ".toSet()

    /** If there are words in the first line of the reply, it should be used as the title: remove the quotation marks at both ends and the ending punctuation, and the "title:" prefix, and truncate it if it is too long; if it is empty, it will be null. */
    fun clean(raw: String): String? {
        var t = raw.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return null
        t = t.replace(Regex("^(标题|title)\\s*[:：]\\s*", RegexOption.IGNORE_CASE), "")
        t = t.trim { it in WRAP || it.isWhitespace() }.trimEnd { it in TAIL }.trim { it in WRAP || it.isWhitespace() }
        val maxTitle = if (hasCjk(t)) MAX_TITLE_CJK else MAX_TITLE_ALPHABETIC
        return t.take(maxTitle).takeIf(String::isNotBlank)
    }

    /** Identifies character systems by code points, including compatible Chinese characters and Chinese characters other than the basic multilingual plane. */
    private fun hasCjk(text: String): Boolean {
        var index = 0
        while (index < text.length) {
            val codePoint = Character.codePointAt(text, index)
            when (UnicodeScript.of(codePoint)) {
                UnicodeScript.HAN, UnicodeScript.HIRAGANA, UnicodeScript.KATAKANA, UnicodeScript.HANGUL -> return true
                else -> Unit
            }
            index += Character.charCount(codePoint)
        }
        return false
    }
}
