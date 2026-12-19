package com.hmx.assistant.core.general

import com.hmx.assistant.core.agent.NoticeTurn
import com.hmx.assistant.core.agent.Turn
import com.hmx.assistant.core.screen.observation.ObsKind
import com.hmx.assistant.core.screen.observation.Observation
import com.hmx.assistant.core.screen.observation.Trust
import com.hmx.assistant.core.screen.observation.Untrusted
import com.hmx.assistant.core.prompt.Feedback
import com.hmx.assistant.core.prompt.Prompts
import com.hmx.assistant.core.run.record.RunEvent
import com.hmx.assistant.core.run.record.RunRecords
import com.hmx.assistant.core.run.record.RunTimeline
import com.hmx.assistant.core.tool.AgentTool
import com.hmx.assistant.core.tool.Args
import com.hmx.assistant.core.tool.Concurrency
import com.hmx.assistant.core.tool.Risk
import com.hmx.assistant.core.tool.ToolContext
import com.hmx.assistant.core.tool.ToolDef
import com.hmx.assistant.core.tool.ToolExecution
import com.hmx.assistant.core.tool.Verb
import com.hmx.assistant.core.tool.fail
import com.hmx.assistant.core.tool.int
import com.hmx.assistant.core.tool.okObj
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

const val HISTORY_READ = "history_read"

/**
 * Check the records of previous rounds of this conversation: without turn, list the previous rounds (new first: which round, what the user said, ending, time),
 * Take turn to read what was written down in that round (the complete ending, acceptance and confirmed progress, MAX's progress description, and the original text read), and page them by article.
 * Only recognize the rounds brought about by the start of this run ([com.hmx.assistant.core.run.RunSpec.priorTurns], the same conversation), read-only;
 * The original text is taken from the running record (desensitized and truncated when downloading), without screenshots. The original text read is submitted for verification as an observation and can be quoted in the answer.
 * Only provided if a run record is given and a previous run was recorded.
 */
internal object HistoryRead : AgentTool {
    /** The list can be made in at most several rounds (newest first). */
    const val LIST_MAX = 20
    /** Approximately how many words do the original texts on a page add up to (give at least one). */
    const val PAGE_CHARS = 8_000
    /** How many words can be left in an original text at most. */
    const val ITEM_CHARS = 2_000
    /** How many words can be left in the ending during one round of reading. */
    const val OUTCOME_CHARS = 3_000
    /** How many words should be left in the list for the user's original words and the ending. */
    private const val GIST_CHARS = 200
    /** How many recent timeline points a failed-run explanation includes. */
    private const val TIMELINE_STEPS = 8

    private val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ENGLISH)

    override val verb = Verb.HistoryRead
    override val risk = Risk.Read
    override val concurrency = Concurrency.ParallelSafe
    override val def = ToolDef(HISTORY_READ,
        Prompts.tool(HISTORY_READ, "page" to PAGE_CHARS),
        mapOf(
            "turn" to int("Which earlier turn to read: 1 = the turn just before this one, 2 = the one before that, and so on. Leave out to list the earlier turns.", 1),
            "offset" to int("Item to start from, from nextOffset of the previous call (default 0).", 0),
        ), emptyList())

    override fun available(ctx: ToolContext): Boolean =
        ctx.config.runRecords != null && ctx.config.runSpec?.priorTurns.orEmpty().any { it.runId != null }

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val turns = ctx.config.runSpec!!.priorTurns.asReversed()
        val records = ctx.config.runRecords!!
        val n = a.int("turn", 1, Int.MAX_VALUE)
        val offset = a.int("offset", 0, Int.MAX_VALUE) ?: 0
        if (n == null) return list(turns, records)
        val turn = turns.getOrNull(n - 1)
            ?: return fail("turn_not_found", Feedback.format("history.turn_not_found", "count" to turns.size))
        return read(n, turn, records, offset)
    }

    private suspend fun list(turns: List<Turn>, records: RunRecords): ToolExecution {
        val shown = turns.take(LIST_MAX)
        val zone = ZoneId.systemDefault()
        val summaries = shown.map { t -> t.runId?.let { id -> safe(null) { records.summary(id) } } }
        return ToolExecution(okObj {
            put("turns", JsonArray(shown.mapIndexed { i, t ->
                val summary = summaries[i]
                buildJsonObject {
                    put("turn", i + 1)
                    put("said", clip(t.userText, GIST_CHARS))
                    put("status", t.status)
                    put("outcome", outcome(t, GIST_CHARS))
                    if (NoticeTurn.isNotice(t)) put(NOTICE, true)
                    summary?.let { put("time", time(it.startedAtMs, zone)) }
                    put("recorded", summary != null)
                }
            }))
            if (turns.size > shown.size) put("older", turns.size - shown.size)
        })
    }

    private suspend fun read(n: Int, t: Turn, records: RunRecords, offset: Int): ToolExecution {
        val id = t.runId
        val summary = id?.let { safe(null) { records.summary(it) } }
        val events = if (summary != null) safe(emptyList()) { records.events(id) } else emptyList()
        val items = items(events)
        val page = mutableListOf<Item>()
        var chars = 0
        for (item in items.drop(offset)) {
            if (page.isNotEmpty() && chars + item.text.length > PAGE_CHARS) break
            page += item
            chars += item.text.length
        }
        val next = offset + page.size
        val content = okObj {
            put("turn", n)
            put("said", t.userText)
            put("status", t.status)
            put("outcome", outcome(t, OUTCOME_CHARS))
            if (NoticeTurn.isNotice(t)) put(NOTICE, true)
            if (t.steers.isNotEmpty()) put("userAddedDuringTask", JsonArray(t.steers.map { JsonPrimitive(clip(it, GIST_CHARS)) }))
            summary?.let { put("time", time(it.startedAtMs, ZoneId.systemDefault())) }
            put("recorded", summary != null)
            if (summary == null) put("message", Feedback["history.not_recorded"])
            else {
                put("totalItems", items.size)
                put("items", JsonArray(page.mapIndexed { i, item ->
                    buildJsonObject {
                        put("n", offset + i)
                        put("kind", item.kind)
                        item.where?.let { put("where", it) }
                        put("text", if (item.untrusted) Untrusted.wrap(item.text) else item.text)
                    }
                }))
                if (next < items.size) put("nextOffset", next)
                // A failed run can be explained from its own timeline: category, reason and a next step.
                // Only failures are projected, so a successful read stays as small as before.
                val timeline = RunTimeline.of(id.orEmpty(), events)
                timeline.failure?.let { f ->
                    put("failure", buildJsonObject {
                        f.kind?.let { put("kind", it) }
                        put("reason", f.reason)
                        put("next", f.next)
                    })
                    timeline.spend?.let { s ->
                        put("spend", buildJsonObject {
                            put("steps", s.steps)
                            s.stepLimit?.let { put("stepLimit", it) }
                            s.tokens?.let { put("tokens", it) }
                            s.tokenBudget?.let { put("tokenBudget", it) }
                            s.durationMs?.let { put("durationMs", it) }
                        })
                    }
                    put("timeline", JsonArray(timeline.entries.takeLast(TIMELINE_STEPS).map { e ->
                        buildJsonObject {
                            put("step", e.step)
                            put("kind", e.kind.name.lowercase(Locale.ROOT))
                            put("label", e.label)
                            e.target?.let { put("target", it) }
                            e.outcome?.let { put("result", it) }
                            if (e.failed) put("failed", true)
                            e.durationMs?.let { put("durationMs", it) }
                        }
                    }))
                }
            }
        }
        // The original text read is submitted for verification: when the answer uses something read in previous rounds, it is well documented (the source is also recorded as history, and does not refer back to the scene at that time)
        val observations = page.mapNotNull { item ->
            item.obsKind?.let { Observation(it, item.text, source = SOURCE, title = item.where, trust = if (item.untrusted) Trust.Untrusted else Trust.Trusted) }
        }
        return ToolExecution(content, observations = observations)
    }

    /** A readable thing in the record: acceptance/progress, MAX progress description (note), or the original text read (type of observation). */
    private class Item(val kind: String, val text: String, val where: String?, val untrusted: Boolean, val obsKind: ObsKind?)

    private fun items(events: List<RunEvent>): List<Item> {
        val seen = mutableSetOf<String>()
        return events.mapNotNull { e ->
            when (e) {
                // The reply without calling is the answer for that round, which is already in outcome
                is RunEvent.ModelReply -> e.text.trim().takeIf { e.acted && e.tool != null && it.isNotEmpty() && seen.add(it) }
                    ?.let { Item(NOTE, clip(it, ITEM_CHARS), null, false, null) }
                is RunEvent.Observed -> e.text.trim().takeIf { it.isNotEmpty() && seen.add(it) }?.let {
                    val o = e.observation()
                    Item(o.kind.wire, clip(it, ITEM_CHARS), o.title ?: o.place?.name, e.untrusted, o.kind)
                }
                is RunEvent.Criteria -> progress(e).takeIf { it.isNotEmpty() && seen.add(it) }
                    ?.let { Item(PROGRESS, clip(it, ITEM_CHARS), null, false, null) }
                else -> null
            }
        }
    }

    private fun progress(e: RunEvent.Criteria): String = buildString {
        if (e.criteria.isNotEmpty()) append("Acceptance: ").append(e.criteria.joinToString("; "))
        e.confirmedIds?.let { ids -> append("\nConfirmed goals: ").append(ids.size).append('/').append(e.criteria.size) }
        e.progress?.takeIf { e.confirmedIds == null }?.let { p ->
            if (isNotEmpty()) append('\n')
            append("Confirmed progress: ").append(p.name)
            if (p.done != null) append(' ').append(p.done)
            if (p.total != null) append('/').append(p.total)
            p.boundary?.takeIf(String::isNotBlank)?.let { append("; boundary: ").append(it) }
        }
        if (e.complete) {
            if (isNotEmpty()) append('\n')
            append("All acceptance criteria were reported met.")
        }
    }

    private fun time(ms: Long, zone: ZoneId) = TIME.format(Instant.ofEpochMilli(ms).atZone(zone))

    private fun clip(s: String, max: Int) = if (s.length <= max) s else s.take(max - 1) + "…"

    /**
     * The result of one round. The notification reminder ([NoticeTurn]) lists other App, words written by others: put the untrustworthy mark on it and mark it with [NOTICE]——
     * Based on this, the model knows that this round is not what the user said; when recording the running record, it does not remember its content ([com.hmx.assistant.core.run.record.Redactor.result]).
     */
    private fun outcome(t: Turn, max: Int): String = clip(t.outcome, max).let { if (NoticeTurn.isNotice(t)) NoticeTurn.untrusted(it) else it }

    /** If there is an error when reading the record: If it cannot be found, it will not affect the task. */
    private suspend fun <T> safe(fallback: T, read: suspend () -> T): T =
        try { read() } catch (e: CancellationException) { throw e } catch (e: Exception) { fallback }

    /** In the results, there is a field marked "This round is a notification reminder". */
    const val NOTICE = "notice"
    private const val NOTE = "note"
    private const val PROGRESS = "progress"
    private const val SOURCE = "history"
}
