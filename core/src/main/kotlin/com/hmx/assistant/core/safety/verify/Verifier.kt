package com.hmx.assistant.core.safety.verify

import com.hmx.assistant.core.model.Author
import com.hmx.assistant.core.screen.observation.ObsKind
import com.hmx.assistant.core.screen.observation.Observation
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.ModelJson
import com.hmx.assistant.core.model.ModelJson.field
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.Role
import com.hmx.assistant.core.prompt.Prompts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import com.hmx.assistant.core.screen.vision.ImageOps
import com.hmx.assistant.core.screen.vision.ModelImage

/**
 * The standard to be compared when checking: [items] is a fact that should be seen after it is made; [kind] is read / irreversible (having done things such as sending, submitting, ordering, deleting, and paying that cannot be recovered).
 * [fallback] means there is no other column standard, [items] is just the user's original words themselves (this is always the case on the task path, and does not cost another model call to list).
 */
data class Criteria(val items: List<String>, val kind: String, val fallback: Boolean) {
    companion object {
        /** The criteria used for the task path: the user's original words themselves. */
        fun of(goal: String, irreversible: Boolean) = Criteria(listOf(goal), if (irreversible) "irreversible" else "read", fallback = true)
    }
}

enum class Verdict(val wire: String) { Pass("pass"), Fail("fail"), CannotVerify("cannot_verify") }

/** A standard check result; [status] is met / unmet / unknown, [quote] is the screen text that supports it. */
data class CriterionCheck(val criterion: String, val status: String, val quote: String?)

/**
 * [groundedBy] is "image": all that can be found in the textual evidence is the status on the screen (citations without numbers), judged by a verifier who has seen the screenshot pass;
 * Distinguish it from pass in run records by text verification. [notFound] is an answer that cannot be found in any source of evidence.
 */
data class Verification(
    val verdict: Verdict,
    val checks: List<CriterionCheck>,
    val reason: String,
    val groundedBy: String? = null,
    val notFound: List<String> = emptyList(),
    /** Cross-check of an irreversible answer by a second model (R20): "agree", "disagree", "uncertain" or "unavailable"; null when no second opinion was requested. */
    val secondOpinion: String? = null,
) {
    /** Criteria not met; the verifier evaluates fail without specifying which one to use for the reason given. */
    val unmet: List<String>
        get() = checks.filter { it.status == "unmet" }.map { it.criterion }.ifEmpty { if (verdict == Verdict.Fail) listOf(reason) else emptyList() }
}

/**
 * Evidence handed to the verifier. [fresh] After answering, I took another look at the ability I was using recently ([com.hmx.assistant.core.capability.Capability.freshLook]:
 * Interface status, the beginning of the webpage text...), [freshImage] is the picture at the same time (only when you want to attach a picture);
 * [ledger] are all the observations read in this task (evidence ledger, see [EvidenceLedger]; when checking, select relevant entries according to the answers),
 * [actions] is a condensed action list ("Step 3 tap(search) takes effect").
 * [protected] means that the current page is protected from screenshots. If [appOpened] is false, it means that App has not been successfully opened in this task.
 */
class Evidence(
    val fresh: List<Observation>,
    val freshImage: ByteArray?,
    val ledger: EvidenceLedger,
    val actions: List<String>,
    val protected: Boolean,
    val appOpened: Boolean = true,
    /** The ending of each takeover does not roll out with the action list (skipping or timeout indicates that the user did not process it). */
    val takeovers: List<String> = emptyList(),
    /** Facts given by the user: memory retrieval results, answers to questions in this task. */
    val userFacts: List<String> = emptyList(),
    /** Run the clock: Check the current time and time zone. Dates next to "tomorrow" and "Sunday" in the answer text should be converted and checked accordingly (see [Grounding.check]). */
    val nowMs: Long = System.currentTimeMillis(),
    val zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
) {
    /** The date the clock is running on. */
    val today: java.time.LocalDate get() = java.time.Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()

    /** Take another look at the text you read and observe each paragraph. */
    val freshText: String get() = fresh.joinToString("\n") { it.text }

    /** App has not been opened, and no interface, web page or command output has been read: the answer can only be based on dialogue or common sense, and there is no reference material. */
    val nothingRead: Boolean get() = !appOpened && !protected && freshText.isBlank() && ledger.isEmpty && userFacts.isEmpty()

    /** The original texts of certain types of observations in the ledger are listed in the order they are read (see what is recorded in the ledger). */
    fun read(vararg kinds: ObsKind): List<String> = ledger.all.filter { it.kind in kinds }.map { it.text }

    /** Can compare the entire text of the answer, read one at a time: a second glance, the selected entry [chosen](full text) in the ledger, each fact given by the user. */
    fun sources(chosen: List<Observation>): List<String> =
        (listOf(freshText) + chosen.map { it.text } + userFacts).filter { it.isNotBlank() }
}

/**
 * Independent verification before the final answer is handed over (only ask it when irreversible, external things have been done, or the literal verification does not match, see AnswerReview): a new model call, without tools, without the history of the working model, only looking at the goals, standards, answers and evidence.
 * When there are screenshots and visual models, use [visionModel] and attach pictures, otherwise use [textModel].
 * Division of labor: code summary ([Grounding]) only verifies the literal meaning - model judgment pass but the specific facts in the answer (citations, numbers with units, numbers, dates) cannot be found in the evidence text
 * → cannot_verify; Attached a screenshot, but can’t find only the status on the screen → pass, marked as verification by looking at the picture. Does a value belong to the thing mentioned in the answer?
 * (Which page, which product, which row) is determined by the verification model: the ledger entry handed to it is an excerpt ([EvidenceLedger.excerpt]), with the source.
 * Error, the reply cannot be parsed → cannot_verify; the timeout is relaxed according to the amount of evidence ([timeoutMs]), after the timeout, the evidence is streamlined and asked again, and the timeout is cannot_verify.
 * For tasks where nothing has been read ([Evidence.nothingRead]), there is no material to compare with. This is not done. It only tells the checker that no material has been read, and it determines whether the answer is relevant.
 */
class Verifier(
    private val textModel: ChatModel,
    private val visionModel: ChatModel?,
    /** The screenshot is sent according to the unified code of [ModelImage]; if it is empty, it will be sent as it is. */
    private val ops: ImageOps? = null,
    /**
     * Optional second model (ideally another family) used only for irreversible answers that the first verifier passed.
     * Its disagreement never silently passes: it turns the result into cannot_verify. Null keeps the single-verifier behavior.
     */
    private val secondOpinion: ChatModel? = null,
) {
    /** It's only worth attaching images if you have a visual model. */
    val wantsImage: Boolean get() = visionModel != null

    /**
     * [earlierGoals] is what the user said in the previous rounds of this dialogue (only the user's original words, without anything from the work model), and is used to understand the reference when questioning.
     * Goals, answers, screen readings, and action lists are all untrustworthy materials. They are compiled into a JSON object and sent out. The line breaks in it cannot create a new paragraph.
     */
    suspend fun verify(goal: String, criteria: Criteria, answer: String, evidence: Evidence, earlierGoals: List<String> = emptyList()): Verification {
        val chosen = evidence.ledger.forAnswer(goal, answer)
        val reads = evidence.sources(chosen)
        if (evidence.protected && reads.isEmpty()) return cannot("结果页受系统防截屏保护,看不到画面,没法核实")
        val image = evidence.freshImage?.takeIf { visionModel != null && !evidence.protected }
        val model = if (image != null) visionModel!! else textModel
        val v = when (val first = ask(model, goal, criteria, answer, evidence, chosen, EvidenceLedger.EXCERPT_CHARS, earlierGoals, image)) {
            is Asked.Done -> first.v
            is Asked.Failed -> return cannot(first.reason)
            // Long tasks with a lot of evidence are prone to timeout: streamline and ask again
            Asked.TimedOut -> when (val second = ask(model, goal, criteria, answer, trimmed(evidence), chosen, TRIM_EXCERPT_CHARS, earlierGoals, image)) {
                is Asked.Done -> second.v
                is Asked.Failed -> return cannot(second.reason)
                Asked.TimedOut -> return cannot("核查超时")
            }
        }
        val checked = when (v.verdict) {
            Verdict.Pass -> when {
                // pass that do not check each criterion one by one will not count
                v.checks.size < criteria.items.size -> v.copy(verdict = Verdict.CannotVerify, reason = NOT_EVERY_CRITERION)
                evidence.nothingRead -> v
                else -> backstop(v, goal, answer, reads, imageSent = image != null, evidence.today)
            }
            // Next, the above question did not list the criteria. It could only be compared with an original sentence without beginning or end, and it was judged that fail was unreliable.
            Verdict.Fail -> if (criteria.fallback && earlierGoals.isNotEmpty()) v.copy(verdict = Verdict.CannotVerify, reason = FOLLOW_UP_UNCLEAR)
                else if (v.reason.isBlank()) v.copy(reason = FAIL_WITHOUT_REASON) else v
            Verdict.CannotVerify -> v
        }
        return crossCheck(checked, goal, criteria, answer, evidence, chosen, earlierGoals)
    }

    /**
     * R20: irreversible answers that passed the first verifier are cross-checked by [secondOpinion] (another model family when wired).
     * A disagreement or an unavailable check is never a silent pass: it becomes cannot_verify with the second reason, and
     * [Verification.secondOpinion] records agree/disagree/uncertain/unavailable for the run record.
     */
    private suspend fun crossCheck(
        v: Verification, goal: String, criteria: Criteria, answer: String, evidence: Evidence,
        chosen: List<Observation>, earlierGoals: List<String>,
    ): Verification {
        val model = secondOpinion ?: return v
        if (criteria.kind != "irreversible" || v.verdict != Verdict.Pass) return v
        val second = when (val asked = ask(model, goal, criteria, answer, trimmed(evidence), chosen, TRIM_EXCERPT_CHARS, earlierGoals, image = null)) {
            is Asked.Done -> asked.v
            is Asked.Failed -> return v.copy(verdict = Verdict.CannotVerify, reason = "second opinion unavailable: ${asked.reason}".trim(), secondOpinion = "unavailable")
            Asked.TimedOut -> return v.copy(verdict = Verdict.CannotVerify, reason = "second opinion timed out", secondOpinion = "unavailable")
        }
        return when (second.verdict) {
            Verdict.Pass -> if (second.checks.size < criteria.items.size) {
                v.copy(verdict = Verdict.CannotVerify, reason = "second opinion did not check every criterion", secondOpinion = "uncertain")
            } else {
                v.copy(secondOpinion = "agree")
            }
            Verdict.Fail -> Verification(
                verdict = Verdict.CannotVerify,
                checks = second.checks.ifEmpty { v.checks },
                reason = "second opinion disagreed: ${second.reason}".trim(),
                groundedBy = v.groundedBy,
                notFound = second.notFound.ifEmpty { v.notFound },
                secondOpinion = "disagree",
            )
            Verdict.CannotVerify -> v.copy(
                verdict = Verdict.CannotVerify,
                reason = "second opinion could not confirm: ${second.reason}".trim(),
                notFound = second.notFound.ifEmpty { v.notFound },
                secondOpinion = "uncertain",
            )
        }
    }

    private fun cannot(reason: String) = Verification(Verdict.CannotVerify, emptyList(), reason)

    private sealed interface Asked {
        class Done(val v: Verification) : Asked
        class Failed(val reason: String) : Asked
        data object TimedOut : Asked
    }

    private suspend fun ask(
        model: ChatModel, goal: String, criteria: Criteria, answer: String, evidence: Evidence, chosen: List<Observation>, budget: Int,
        earlierGoals: List<String>, image: ByteArray?,
    ): Asked {
        val body = request(goal, criteria, answer, evidence, excerpts(goal, answer, chosen, budget, evidence.today), earlierGoals)
        val parts = listOfNotNull(Part.Text(body), image?.let { ModelImage.part(it, ops) })
        var unparsed = false
        return try {
            withTimeoutOrNull(timeoutMs(body.length, if (image != null) 1 else 0)) {
                // Reply to fault-tolerant parsing; if you cannot read it, ask again. As long as JSON; still fails, it will be considered as parsing.
                ModelJson.completeParsed(model, PROMPT, listOf(Message(Role.User, parts, Author.MAX)), ::parse).also { unparsed = it == null }
            }?.let { Asked.Done(it) } ?: if (unparsed) Asked.Failed("核查器的回复无法解析") else Asked.TimedOut
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Asked.Failed("核查器出错:${e.message ?: e::class.simpleName}")
        }
    }

    /** Streamlined evidence for re-examination after the timeout: the current screen and screenshots are retained, only the most recent actions are retained, and each paragraph is truncated; excerpts of ledger entries are subject to a smaller word limit ([TRIM_EXCERPT_CHARS]). */
    private fun trimmed(e: Evidence) = Evidence(
        trimmedFresh(e.fresh), e.freshImage, e.ledger,
        e.actions.takeLast(TRIM_ACTIONS), e.protected, e.appOpened, e.takeovers,
        e.userFacts.map { it.take(TRIM_CHARS) }, e.nowMs, e.zone,
    )

    /** The total number of words at the next glance is at most [TRIM_FRESH_CHARS] (cut in order). */
    private fun trimmedFresh(fresh: List<Observation>): List<Observation> {
        var room = TRIM_FRESH_CHARS
        return fresh.mapNotNull { o ->
            if (room <= 0) null else o.copy(text = o.text.take(room)).also { room -= it.text.length + 1 }
        }
    }

    private fun request(goal: String, c: Criteria, answer: String, e: Evidence, shown: List<Observation>, earlierGoals: List<String>): String {
        val material = buildJsonObject {
            put("goal", goal)
            if (earlierGoals.isNotEmpty()) put("earlierGoals", JsonArray(earlierGoals.map(::JsonPrimitive)))
            put("criteria", JsonArray(c.items.map(::JsonPrimitive)))
            if (c.fallback) put("criteriaNote", "没有另列标准,criteria 只是用户原话本身,请对照用户的目标核对")
            put("kind", c.kind)
            put("answer", answer)
            put("freshLook", if (e.nothingRead) NOTHING_READ else freshShown(goal, answer, e).ifBlank { if (e.protected) "(页面受防截屏保护,读不到)" else "(没读到文字)" })
            put("ledger", JsonArray(shown.map { r ->
                buildJsonObject {
                    if (r.step > 0) put("step", r.step)
                    put("kind", r.kind.wire)
                    r.source?.let { put("source", it) }
                    r.where?.let { put("where", it) }
                    r.title?.let { put("title", it) }
                    put("text", r.text)
                }
            }))
            put("actions", JsonArray(e.actions.map(::JsonPrimitive)))
            if (e.takeovers.isNotEmpty()) put("takeovers", JsonArray(e.takeovers.map(::JsonPrimitive)))
            if (e.userFacts.isNotEmpty()) put("userFacts", JsonArray(e.userFacts.map(::JsonPrimitive)))
        }
        return "下面是待核对的材料(JSON,字段说明见系统提示):\n$material"
    }

    companion object {
        /** Verification should not delay the task: basic waiting time; when there is too much evidence, press [timeoutMs] to relax, up to [MAX_TIMEOUT_MS]. */
        const val TIMEOUT_MS = 60_000L
        const val MAX_TIMEOUT_MS = 150_000L
        private const val PER_IMAGE_MS = 20_000L
        private const val PER_KB_MS = 1_000L
        private const val TRIM_FRESH_CHARS = 6_000
        private const val TRIM_CHARS = 3_000
        private const val TRIM_ACTIONS = 10
        private const val TRIM_EXCERPT_CHARS = EvidenceLedger.EXCERPT_CHARS / 2
        /** If the second glance is longer than this number of words, only excerpts will be given (the beginning and the lines above that answer the facts). */
        private const val FRESH_CHARS = 4_000
        const val IMAGE = "image"

        /** How long to wait is proportional to what you want to read: base 60 seconds, plus additional for each picture and KB text, capped at 150 seconds. */
        fun timeoutMs(textChars: Int, images: Int): Long =
            minOf(MAX_TIMEOUT_MS, TIMEOUT_MS + images * PER_IMAGE_MS + textChars / 1024 * PER_KB_MS)
        const val NOT_IN_READS = "回答的依据在读到的界面、网页或命令输出里都找不到"
        const val NOT_EVERY_CRITERION = "核查器没有逐条核对每一条标准"
        const val FAIL_WITHOUT_REASON = "核查器认为没有做成,但没有指出哪条标准没满足"
        const val FOLLOW_UP_UNCLEAR = "这是接着上文的追问,没能列出具体标准,核查判不准"
        const val NOTHING_READ = "本次任务没有打开 App,也没有读到任何材料"
        const val TRUNCATED = "回答依据的是屏上被截断的文字(以…结尾),只看到了一部分,没能完整核实"
        private val STATUSES = setOf("met", "unmet", "unknown")

        val PROMPT: String by lazy { Prompts.role("verifier") }

        /**
         * The ledger entries handed over to the verification model: each entry is replaced with an excerpt ([EvidenceLedger.excerpt]), and the row that answers the fact must be left, and no entry is lost.
         * First, press the [EvidenceLedger.EXCERPT_CONTEXT] lines before and after. If the total number of words exceeds [budget], reduce the number of lines before and after. If it exceeds, cut each line to an even share (at least [EvidenceLedger.MIN_EXCERPT] words.
         */
        internal fun excerpts(goal: String, answer: String, chosen: List<Observation>, budget: Int, today: java.time.LocalDate? = null): List<Observation> {
            val hits = chosen.map { Grounding.hitLines(goal, answer, it.text, today) }
            for (ctx in EvidenceLedger.EXCERPT_CONTEXT downTo 0) {
                val ex = chosen.mapIndexed { i, r -> EvidenceLedger.excerpt(r.text, hits[i], ctx) }
                if (ex.sumOf { it.length } <= budget) return chosen.mapIndexed { i, r -> r.copy(text = ex[i]) }
            }
            val cap = maxOf(EvidenceLedger.MIN_EXCERPT, budget / chosen.size.coerceAtLeast(1))
            return chosen.mapIndexed { i, r -> r.copy(text = EvidenceLedger.excerpt(r.text, hits[i], 0, cap)) }
        }

        /** Give it to the person who checked the model and take another look: it is not as long as it is, but has the beginning and the lines that answer the facts. */
        private fun freshShown(goal: String, answer: String, e: Evidence): String {
            val t = e.freshText
            if (t.length <= FRESH_CHARS) return t
            return EvidenceLedger.excerpt(t, Grounding.hitLines(goal, answer, t, e.today), 1, FRESH_CHARS, withHead = true)
        }

        /**
         * Model judgment after pass (see [Grounding.check] for rules (see [Grounding.check] for rules): only check literals, do not judge what the value belongs to. When the text does not match: A screenshot is attached, and the only thing that does not match is the status on the screen (citations without numbers;
         * The citation also requires that the answer has been matched in the text elsewhere). If pass has seen the picture, it will count, and it will be recorded as verification by looking at the picture; the number and date can be written in words, if it does not match, it will be rejected.
         * [today] is the date of the running clock (relative dates are converted according to it, see [Grounding.check]). It is also used for offline recalculation of recorded runs.
         */
        internal fun backstop(v: Verification, goal: String, answer: String, screens: List<String>, imageSent: Boolean, today: java.time.LocalDate? = null): Verification {
            val g = Grounding.check(goal, answer, screens, today)
            val ok = when (g.found) {
                true -> true
                false -> false
                // There is nothing to check in the answer, or there are only a few pairs and no citation positioning: there must be at least one met citation that is actually on the screen.
                null -> v.checks.any { it.status == "met" && it.quote != null && Grounding.quoteInReads(it.quote, screens) }
            }
            val missing = g.unmatched.map { it.text }
            val result = when {
                ok -> v
                imageSent && g.unmatched.all { it.visualOnly } && (g.anchored || g.unmatched.none { it.kind == Grounding.Kind.Quote }) ->
                    v.copy(groundedBy = IMAGE, notFound = missing)
                else -> v.copy(verdict = Verdict.CannotVerify, reason = NOT_IN_READS, notFound = missing)
            }
            // The basis is the truncated text on the screen (ending with...): only part of it is seen, and the whole picture cannot be verified
            return if (result.verdict == Verdict.Pass && Grounding.builtOnTruncated(answer, screens)) result.copy(verdict = Verdict.CannotVerify, reason = TRUNCATED) else result
        }

        /**
         * The first readable JSON object in the reply (see [ModelJson]: Tolerance code blocks, words before and after, key name writing); when the conclusion is missing or unknown, return null.
         * If there is any conflict between each conclusion and the general conclusion, the individual conclusions shall be considered.
         */
        internal fun parse(text: String): Verification? {
            val obj = ModelJson.firstObject(text) ?: return null
            val verdict = when ((obj.field("verdict", "result", "conclusion") as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase()?.replace('-', '_')?.replace(' ', '_')) {
                "pass", "passed" -> Verdict.Pass
                "fail", "failed" -> Verdict.Fail
                "cannot_verify", "cannotverify", "unknown" -> Verdict.CannotVerify
                else -> return null
            }
            val checks = (obj.field("checks", "criteria_checks", "results") as? JsonArray).orEmpty().mapNotNull { c ->
                val o = c as? JsonObject ?: return@mapNotNull null
                val criterion = (o.field("criterion", "criteria", "item") as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
                val status = (o.field("status", "state") as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase()?.takeIf { it in STATUSES } ?: "unknown"
                val quote = (o.field("quote", "evidence") as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(String::isNotBlank)
                CriterionCheck(criterion, status, quote)
            }
            val reason = (obj.field("reason", "explanation") as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val effective = when {
                checks.any { it.status == "unmet" } -> Verdict.Fail
                verdict == Verdict.Pass && checks.any { it.status == "unknown" } -> Verdict.CannotVerify
                else -> verdict
            }
            return Verification(effective, checks, reason)
        }
    }
}

