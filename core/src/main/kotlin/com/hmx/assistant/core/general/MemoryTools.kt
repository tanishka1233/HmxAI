package com.hmx.assistant.core.general

import com.hmx.assistant.core.screen.observation.ObsKind
import com.hmx.assistant.core.screen.observation.Observation
import com.hmx.assistant.core.learn.memory.Change
import com.hmx.assistant.core.learn.memory.MemoryContext
import com.hmx.assistant.core.learn.memory.MemoryEmbeddingSupport
import com.hmx.assistant.core.learn.memory.MemoryIndex
import com.hmx.assistant.core.learn.memory.MemoryKind
import com.hmx.assistant.core.learn.memory.MemoryRejected
import com.hmx.assistant.core.learn.memory.MemorySource
import com.hmx.assistant.core.learn.memory.MemoryStatus
import com.hmx.assistant.core.learn.memory.MemoryStore
import com.hmx.assistant.core.prompt.Feedback
import com.hmx.assistant.core.prompt.Prompts
import com.hmx.assistant.core.tool.AgentTool
import com.hmx.assistant.core.tool.ArgError
import com.hmx.assistant.core.tool.Args
import com.hmx.assistant.core.tool.Concurrency
import com.hmx.assistant.core.tool.EvidenceLog
import com.hmx.assistant.core.tool.Risk
import com.hmx.assistant.core.tool.ToolContext
import com.hmx.assistant.core.tool.ToolDef
import com.hmx.assistant.core.tool.ToolExecution
import com.hmx.assistant.core.tool.Verb
import com.hmx.assistant.core.tool.argStr
import com.hmx.assistant.core.tool.fail
import com.hmx.assistant.core.tool.ok
import com.hmx.assistant.core.tool.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

private const val MEMORY_SEARCH_LIMIT = 8

/**
 * Not accepted according to the rules (not said by the user, sensitive, not clearly changed or deleted): This is a reply to this article, not an operation failure. Does not count towards consecutive failures——
 * When users are asked to memorize several items at a time, it is normal for some of them not to be accepted. For this reason, if the entire task is stopped by pressing "Operation Continuous Failure", the few items that have been saved will also be counted as failures.
 * Still marked as unrecoverable: don’t try again with the same message. Real problems such as the storage being full and being unable to be read should not be dealt with here.
 *
 * There is an upper limit: the same item (same parameters, same reason) is submitted again unchanged, or more than [com.hmx.assistant.core.tool.MAX_QUIET_MEMORY_REFUSALS] items are not accepted in a task,
 * It will no longer mark "Do not count as failure", and if there are three consecutive ones, the guard will stop them (see [ToolContext.noteMemoryRefusal]).
 */
private fun refused(ctx: ToolContext, a: Args, error: String, message: String): ToolExecution {
    val result = fail(error, message, recoverable = false)
    return if (ctx.noteMemoryRefusal("${a.tool.name}|$error|${a.o}")) ToolExecution(JsonObject(result.content + ("counts_as_failure" to JsonPrimitive(false))))
    else result
}

/** It is provided only after the memory and what the user has said this time are given. */
private fun memoryOn(ctx: ToolContext) = ctx.config.memory != null && ctx.config.utterances != null

internal object MemorySearch : AgentTool {
    override val verb = Verb.MemorySearch
    override val label = "查找记忆"
    override val risk = Risk.Read
    override val concurrency = Concurrency.ParallelSafe
    override val def = ToolDef("memory_search",
        Prompts.tool("memory_search"),
        mapOf("query" to str("Words to look for, 1-100 characters.")), listOf("query"))

    override fun available(ctx: ToolContext) = memoryOn(ctx)

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val q = a.str("query", max = 100)!!
        val store = ctx.config.memory!!
        store.maintain()
        val items = store.items.value
        val (queryEmb, itemEmbs) = MemoryEmbeddingSupport.embeddingsForSearch(q, items, ctx.config.memoryEmbedder, ctx.config.memoryEmbeddings)
        val found = MemoryIndex(items).search(q, MEMORY_SEARCH_LIMIT, queryEmbedding = queryEmb, itemEmbeddings = itemEmbs)
        // Wording-independent fallback: if the query shares no words with the stored language, an empty result would
        // make the model say it remembers nothing even though memory exists. Show the most recent items and say so.
        val fallback = found.isEmpty()
        val matches = if (!fallback) found else items.filter { it.status == MemoryStatus.active }
            .sortedByDescending { it.updatedAt }.sortedByDescending { it.pinned }
            .take(MEMORY_SEARCH_LIMIT).map { it to 0.0 }
        // Only real keyword matches become edit candidates: a recent-items fallback is for reading, never for editing.
        ctx.noteMemorySearch(found.map { (m, _) -> m.id })
        return ok {
            if (fallback && matches.isNotEmpty()) put("fallback", true)
            put("memories", JsonArray(matches.map { (m, _) ->
                buildJsonObject {
                    put("id", m.id); put("kind", m.kind.name); put("content", m.content)
                    // MAX Summarized by myself: It is not what the user said, mark it out
                    if (m.source.type == MemoryContext.INFERRED) put("inferred", true)
                }
            }))
        }
    }

    /** What is in the memory is what the user said before: the facts given by the user are submitted for verification. MAX The few things I summarized are not what the users said, but another fact found by the tool. */
    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> {
        if (r.content["ok"] != JsonPrimitive(true)) return emptyList()
        val (own, said) = (r.content["memories"] as? JsonArray).orEmpty().partition { (it as? JsonObject)?.get("inferred") == JsonPrimitive(true) }
        fun lines(list: List<JsonElement>, head: String) =
            list.joinToString("\n", head) { m -> ((m as? JsonObject)?.get("content") as? JsonPrimitive)?.contentOrNull.orEmpty() }
        return listOfNotNull(
            said.takeIf { it.isNotEmpty() }?.let { Observation(ObsKind.UserSaid, lines(it, "Memory search \"${o.argStr("query")}\" (things the user said):\n"), source = "memory") },
            // The summarized items are things found by the tool, not the facts given by the user: enter them in the ledger and indicate the source.
            own.takeIf { it.isNotEmpty() }?.let {
                Observation(ObsKind.Fact, lines(it, "Memory search \"${o.argStr("query")}\" - MAX's own earlier inferences, not the user's words:\n"), source = "memory")
            },
        )
    }
}

/** Only changes MAX's own memory, leaving the screen and the outside world untouched. */
internal object MemorySave : AgentTool {
    override val verb = Verb.MemorySave
    override val label = "写入记忆"
    override val risk = Risk.Read
    override val def = ToolDef("memory_save",
        Prompts.tool("memory_save"),
        mapOf(
            "kind" to str("fact = about the user, preference = what the user likes, procedure = how the user wants a kind of task done.", listOf("fact", "preference", "procedure")),
            "content" to str("One sentence in the third person, at most 200 characters, e.g. \"The user does not want coriander in takeout orders.\""),
            "quote" to str("The user's exact words this is based on."),
            "keywords" to buildJsonObject {
                put("type", "array"); put("description", "Optional, up to 8 search words incl. synonyms.")
                put("items", buildJsonObject { put("type", "string") })
            },
        ), listOf("kind", "content", "quote"))

    override fun available(ctx: ToolContext) = memoryOn(ctx)

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val kind = a.str("kind")!!.let { k -> MemoryKind.entries.find { it.name == k } ?: throw ArgError("kind", "must be fact, preference or procedure") }
        val content = a.str("content", max = MemoryStore.MAX_CONTENT)!!
        val quote = a.str("quote", max = 1000)!!
        val keywords = a.strList("keywords", 0, MemoryStore.MAX_KEYWORDS, itemMax = 30) ?: emptyList()
        val utterances = ctx.config.utterances!!
        // Quotes are from the original words of users in this round, or explicit confirmation from the previous round of strict registration; screens, web pages, and assistant suggestions themselves do not count.
        if (!utterances.containsMemoryQuote(quote)) return refused(ctx, a, "quote_not_from_user", Feedback["memory.quote_not_from_user"])
        val store = ctx.config.memory!!
        // The citations are correct, and the specific values (address, number, name) in the content must also be what the user said and cannot be filled in from the screen.
        // The user turned on "Let MAX summarize and record it by himself", and this time he asked it to record it himself. He did not refuse: keep it, but record the source as MAX. It was summarized and did not pretend to be what the user said.
        val inferred = (listOf(content) + keywords).any { utterances.unsupportedMemorySpecifics(it, quote).isNotEmpty() }
        if (inferred) {
            if (!store.inferenceAllowed()) return refused(ctx, a, "content_not_from_user", Feedback["memory.content_not_from_user"])
            // It doesn’t mean that you will receive whatever you see when it is open: the quotation must fall on the half of the sentence that the user said this round and was asked to remember.
            // Otherwise, just saying "Help me look at this web page" can be used as a quotation, and the words on the screen and web page will be stored;
            // "Don't remember my address, remember I like to drink tea" does not work if you quote the first half of the sentence - let me remember the second half.
            if (utterances.quotedClauses(quote).none { clauses -> clauses.any(MemoryRequests::asksToRemember) }) {
                return refused(ctx, a, "inference_not_requested", Feedback["memory.inference_not_requested"])
            }
        }
        val added = store.add(kind, content, keywords, MemorySource(if (inferred) MemoryContext.INFERRED else "user_said", quote.trim(),
            ctx.config.conversationId, store.clock(), ctx.config.runSpec?.provenance?.origin?.name))
        added.getOrNull()?.let(ctx::noteSaved)
        return added.fold(
            onSuccess = { c ->
                ok {
                    put("id", c.item.id); put("kind", c.item.kind.name); put("status", c.item.status.name)
                    if (inferred) { put("inferred", true); put("note", Feedback["memory.saved_as_inferred"]) }
                }
            },
            onFailure = { e ->
                when ((e as? MemoryRejected)?.code) {
                    "sensitive" -> refused(ctx, a, "sensitive", Feedback["memory.sensitive"])
                    "memory_full" -> fail("memory_full", Feedback["memory.full"], recoverable = false)
                    "unavailable" -> fail("memory_unavailable", Feedback["memory.unavailable"], recoverable = false)
                    "too_long" -> throw ArgError("content", "must be 1-${MemoryStore.MAX_CONTENT} characters")
                    else -> throw e
                }
            },
        )
    }
}

/** When the user explicitly requests this round, press memory_search to change or delete one of the stable numbers returned; the change is handed over to the existing result prompt and cancellation mechanism. */
internal object MemoryEdit : AgentTool {
    override val verb = Verb.MemoryEdit
    override val label = "修改记忆"
    override val risk = Risk.Read
    override val def = ToolDef("memory_edit",
        Prompts.tool("memory_edit"),
        mapOf(
            "op" to str("update = replace content and optionally keywords; delete = forget the entry.", listOf("update", "delete")),
            "id" to str("Exact stable id returned by memory_search. Never guess an id or choose between multiple plausible entries."),
            "content" to str("For update: the replacement sentence, at most 200 characters."),
            "quote" to str("The current user message explicitly requesting this update or deletion."),
            "keywords" to buildJsonObject {
                put("type", "array"); put("description", "For update: optional replacement search words, up to 8.")
                put("items", buildJsonObject { put("type", "string") })
            },
        ), listOf("op", "id", "quote"))

    override fun available(ctx: ToolContext) = memoryOn(ctx)

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val op = a.str("op")!!
        val id = a.str("id", max = 200)!!
        val quote = a.str("quote", max = 1000)!!
        val content = a.str("content", max = MemoryStore.MAX_CONTENT)
        val keywords = a.strList("keywords", 0, MemoryStore.MAX_KEYWORDS, itemMax = 30)
        if (op == "update" && content == null) throw ArgError("content", "required for update")
        val utterances = ctx.config.utterances!!
        // Use the complete original words including the quotation to judge the negative, so as to avoid the model only picking out "delete" in "don't delete".
        val messages = utterances.matchingCurrentMessages(quote)
        if (messages.isEmpty()) return refused(ctx, a, "quote_not_from_user", Feedback["memory.edit_quote_not_from_user"])
        if (op != "update" && op != "delete") throw ArgError("op", "must be update or delete")
        // The words clearly stated that I wanted to change (delete), but I didn’t say that I didn’t want to, and it wasn’t just a question of “what would you do if I said...”; the sayings in each language are in MemoryRequests
        if (!MemoryRequests.requested(op, quote, messages)) return refused(ctx, a, "edit_not_requested", Feedback["memory.edit_not_requested"])
        val candidates = ctx.memorySearchCandidates()
        if (candidates == null || id !in candidates) {
            return fail("not_found", Feedback["memory.not_found"], recoverable = true)
        }
        if (candidates.size > 1 && !quotesExactId(quote, id)) {
            return fail("ambiguous_target", Feedback["memory.ambiguous_target"], recoverable = false)
        }
        val store = ctx.config.memory!!
        // The original appearance of this article: the specific values (address, number, name) that already existed in it are still included, which are not newly added.
        val before = store.items.value.firstOrNull { it.id == id }
        var carried = false
        if (op == "update") {
            val texts = listOf(content!!) + keywords.orEmpty()
            val known = before?.let { listOf(it.content) + it.keywords }.orEmpty()
            if (texts.any { utterances.unsupportedEditSpecifics(it, quote, known).isNotEmpty() }) {
                return refused(ctx, a, "content_not_from_user", Feedback["memory.edit_content_not_from_user"])
            }
            // The new content contains specific values that make the original one stand up (the user did not say this this round)
            carried = texts.any { utterances.unsupportedSpecifics(it, quote).isNotEmpty() }
        }
        // MAX After rewriting the article that I summarized, it is still summarized by it: the specific value in it is still not what the user said. In this round, the user said all the content himself, so it was changed to what the user said.
        val type = if (carried && before?.source?.type == MemoryContext.INFERRED) MemoryContext.INFERRED else "user_said"
        val changed: Result<Change> = when (op) {
            "update" -> store.update(id, content!!, keywords,
                MemorySource(type, quote.trim(), ctx.config.conversationId, store.clock(), ctx.config.runSpec?.provenance?.origin?.name))
            "delete" -> store.forget(id)
            else -> throw ArgError("op", "must be update or delete")
        }
        changed.getOrNull()?.let(ctx::noteSaved)
        return changed.fold(
            onSuccess = { c ->
                ok {
                    put("op", op); put("id", id)
                    when (c) {
                        is Change.Updated -> { put("kind", c.item.kind.name); put("status", c.item.status.name) }
                        is Change.Forgot -> put("deleted", true)
                        else -> Unit
                    }
                }
            },
            onFailure = { e ->
                when ((e as? MemoryRejected)?.code) {
                    "sensitive" -> refused(ctx, a, "sensitive", Feedback["memory.sensitive"])
                    "unavailable" -> fail("memory_unavailable", Feedback["memory.unavailable"], recoverable = false)
                    "not_found" -> fail("not_found", Feedback["memory.not_found"], recoverable = true)
                    "duplicate_id" -> fail("ambiguous_target", Feedback["memory.ambiguous_target"], recoverable = false)
                    "too_long" -> throw ArgError("content", "must be 1-${MemoryStore.MAX_CONTENT} characters")
                    else -> throw e
                }
            },
        )
    }

    private fun quotesExactId(quote: String, id: String): Boolean =
        Regex("(?<![A-Za-z0-9_-])" + Regex.escape(id) + "(?![A-Za-z0-9_-])").containsMatchIn(quote)
}
