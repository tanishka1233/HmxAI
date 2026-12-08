package com.hmx.assistant.core.run.record

import com.hmx.assistant.core.learn.replay.Anchors
import com.hmx.assistant.core.learn.replay.Selector
import com.hmx.assistant.core.model.usage.DeepSeekCost
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import com.hmx.assistant.core.screen.observation.InputHints
import com.hmx.assistant.core.screen.observation.ObsKind
import com.hmx.assistant.core.screen.observation.Observation
import com.hmx.assistant.core.screen.observation.Place
import com.hmx.assistant.core.screen.observation.Trust

/** An event in the running record; the placement is a line of events.jsonl, and the `type` field distinguishes the type. */
@Serializable
sealed interface RunEvent {
    val atMs: Long

    /** The frames before and after a screen action has been performed. Missing pictures will be retained null, and nearby screenshots will not be used to pretend to be; it has nothing to do with route re-execution. */
    @Serializable @SerialName("task_playback")
    data class TaskPlayback(
        override val atMs: Long, val step: Int, val tool: String, val callId: String,
        val beforeId: Int?, val afterId: Int?, val mark: PlaybackMark? = null,
        val succeeded: Boolean = true, val source: String = "model",
    ) : RunEvent

    /** [origin] Who initiated this run (the lowercase name of `RunOrigin`); do not write if it was initiated on the mobile phone. Both budgets are null when there are no restrictions. */
    @Serializable @SerialName("task_started")
    data class TaskStarted(
        override val atMs: Long, val goal: String, val model: String,
        val origin: String? = null, val stepLimit: Int? = null, val tokenBudget: Long? = null,
    ) : RunEvent

    /** A summary of the system prompt words and tool definitions sent to the model for this task ([com.hmx.assistant.core.prompt.PromptVersion]). */
    @Serializable @SerialName("prompt_version")
    data class PromptVersion(override val atMs: Long, val hash: String) : RunEvent

    /** Quantity or boundary progress; when the total is unknown [total] is null, [boundary] is the latest confirmed location, date, or entry. */
    @Serializable
    data class Progress(val name: String, val done: Int? = null, val total: Int? = null, val boundary: String? = null)

    /**
     * [fallback] means that the standard cannot be listed, [criteria] is just the user's original words. Progress updates during execution also reuse this event:
     * [progress] is the recently confirmed quantity/boundary, [complete] indicates that all criteria have been met or the quantity has been reached, and the main loop ends accordingly.
     */
    @Serializable @SerialName("criteria")
    data class Criteria(
        override val atMs: Long,
        val criteria: List<String>,
        val ambiguities: List<String>,
        val kind: String = "",
        val fallback: Boolean = false,
        val progress: Progress? = null,
        val complete: Boolean = false,
        val confirmedIds: Set<Int>? = null,
    ) : RunEvent

    /** [tool]/[argsJson] is the call actually executed in this round; the parameters have been desensitized. */
    @Serializable @SerialName("model_reply")
    data class ModelReply(
        override val atMs: Long,
        val step: Int,
        val text: String,
        val tool: String?,
        val argsJson: String?,
        val inputTokens: Int?,
        val outputTokens: Int?,
        val cachedTokens: Int?,
        /** The last time a request was sent until the reply was received; previous failed requests and backoffs are recorded in [retryWaitMs]. */
        val latencyMs: Long = 0,
        /** The actual model used in this call; null = main model. */
        val model: String? = null,
        /** When the division of labor between large and small models takes effect: main / light / light_rejected (the reply of the lightweight model is not executed, and the main model is asked instead); otherwise null. */
        val role: String? = null,
        /** Which model group the actual answering member belongs to; single model is null. */
        val group: String? = null,
        /** Time spent before retrying: failed requests plus backoff wait. */
        val retryWaitMs: Long = 0,
        /**
         * The moment when the reply is received: the instructions for this step, what to do or the answer are displayed on the interface from this time (the reply with the call is not recorded until it is executed, [atMs] is later than it).
         * There are no replies or old records for the reassigned lightweight model.
         */
        val repliedAtMs: Long? = null,
    ) : RunEvent {
        /** This reply really drove this step (the reply of the redistributed lightweight model does not count). */
        val acted: Boolean get() = role != "light_rejected"
    }

    /** [resultJson] including the guarded conclusion, write it down in its entirety; only if it exceeds [MAX_RESULT], it will be truncated and marked. */
    @Serializable @SerialName("tool_result")
    data class ToolResult(
        override val atMs: Long,
        val step: Int,
        val tool: String,
        val resultJson: String,
        val changed: Boolean?,
        val screenshotId: Int?,
        /** The tool execution is time-consuming, including stable interfaces within the port; it does not include waiting for users (confirmation, questioning, takeover). */
        val durationMs: Long = 0,
        /** Among them are the stable parts of the interface (the value is only when the port can report), and the time when the rhythm is deliberately stopped (the pause is made when changing pages after not reading enough of the web page). */
        val waitMs: Long = 0,
        /** model | batch | replay | script(actions in web_script) */
        val source: String = "model",
        /** The id; route that the model calls this time pairs the action with its result. */
        val callId: String? = null,
    ) : RunEvent

    /** The playback route goes to step [step]/[total]; [matched] is false which means it is returned to the model here. */
    @Serializable @SerialName("replay")
    data class Replay(override val atMs: Long, val routeId: String, val step: Int, val total: Int, val matched: Boolean, val detail: String) : RunEvent

    /** When a batch of actions reaches step [step]/[total]; [stopped], explain why it stops here. */
    @Serializable @SerialName("batch")
    data class Batch(override val atMs: Long, val step: Int, val total: Int, val stopped: Boolean, val reason: String?) : RunEvent

    /**
     * The target element and the front and rear anchor points at the time of a write operation (the element list is incomplete after the tool results are truncated, and the route depends on it); [argsJson] has been desensitized.
     * [effective]:ok And the interface has changed, or the input readback is consistent, or the startup is successful. [callId] is the same as [ToolResult.callId] for the same call;
     * [protected]: The screen before the action is protected by the system against screenshots.
     */
    @Serializable @SerialName("action_target")
    data class ActionTarget(
        override val atMs: Long,
        val step: Int,
        val tool: String,
        val argsJson: String,
        val target: Selector?,
        val before: Anchors,
        val after: Anchors,
        val effective: Boolean,
        val callId: String? = null,
        val protected: Boolean = false,
        /** model | batch */
        val source: String = "model",
        /** The goal and anchor point of this step cannot be obtained (the sub-step in the batch); the route cannot be missing steps, and the entire route cannot be memorized. */
        val incomplete: Boolean = false,
    ) : RunEvent

    /**
     * Saved a frame (visualization use: review, screenshot in the source): [[step] The [[mediaId] picture in step [step], [place] is where it was at that time (package name or "website domain name").
     * The old record is screen_saved (change to this one when reading).
     */
    @Serializable @SerialName("media")
    data class Media(override val atMs: Long, val mediaId: Int, val step: Int, val place: String?) : RunEvent

    /**
     * An observation recorded in the evidence ledger (see [com.hmx.assistant.core.screen.observation.Observation]): The original text has been desensitized and truncated, and is the same as the one in the runtime ledger.
     * The review reconstructs the ledger accordingly. [id] is the number in the ledger (the source of the answer refers back to it); [kind] is the type of observation, [source] is the ability to give it.
     * [inputs], [focused] are the words in the input box at that time (used to distinguish the input box echo; when reading the page content, it is null).
     * The old record is screen_text (only the read interface and the entire page of text are recorded, when reading, change to this one, [id] is 0).
     */
    @Serializable @SerialName("observed")
    data class Observed(
        override val atMs: Long, val step: Int, val text: String, val id: Int = 0, val kind: String = ObsKind.Read.wire,
        val source: String? = null, val place: Place? = null, val title: String? = null,
        val inputs: List<String>? = null, val focused: String? = null, val untrusted: Boolean = false,
    ) : RunEvent {
        /** Return to an observation. */
        fun observation() = Observation(ObsKind.ofWire(kind) ?: ObsKind.Read, text, source, place, title,
            trust = if (untrusted) Trust.Untrusted else Trust.Trusted, inputs = inputs?.let { InputHints(it, focused) }, step = step, atMs = atMs, id = id)

        companion object {
            /** An observation noted in the ledger. */
            fun of(o: Observation) = Observed(o.atMs, o.step, o.text, o.id, o.kind.wire, o.source, o.place, o.title,
                o.inputs?.names, o.inputs?.focused, o.trust == Trust.Untrusted)
        }
    }

    /** The progress of an actual tool call. The reading categories can be displayed together, and the action categories can be displayed one by one; [obsIds] points to the original text read in this step, and [title] is the title of the page read. */
    @Serializable @SerialName("activity")
    data class Activity(
        override val atMs: Long,
        val step: Int,
        val kind: String,
        val label: String,
        val target: String? = null,
        val effect: String? = null,
        val obsIds: List<Int> = emptyList(),
        val source: String = "model",
        val callId: String? = null,
        val title: String? = null,
        /** This call was unsuccessful ([effect] is an error code, only for development. */
        val failed: Boolean = false,
        /** Irreversible judgment recognizes that this is an external action (send, submit); after stopping, when explaining what was done, count the number of times it was sent. */
        val outward: Boolean = false,
        /** The external MCP connector (name in the configuration) passed by this call; the MCP that did not go was null. */
        val mcpConnector: String? = null,
    ) : RunEvent

    @Serializable @SerialName("state")
    data class State(override val atMs: Long, val name: String, val detail: String) : RunEvent

    @Serializable @SerialName("confirmation")
    data class Confirmation(
        override val atMs: Long,
        val action: String,
        val target: String?,
        val content: String?,
        val amount: String?,
        val decision: String?,
    ) : RunEvent

    /**
     * The approval conclusion of an action that is external, irreversible or requires money (determined by the code, not the model's readme). [source] Who initiated it (model / batch / script / replay);
     * This step costs money when [payment] is true (only it requires user consent when asked); [decision] allowed / required / mismatch / denied.
     */
    @Serializable @SerialName("approval")
    data class Approval(
        override val atMs: Long, val step: Int, val source: String, val tool: String, val action: String, val matched: String,
        val risk: String, val payment: Boolean = false, val decision: String,
    ) : RunEvent

    @Serializable @SerialName("takeover")
    data class Takeover(override val atMs: Long, val reason: String, val outcome: String?, val durationMs: Long?, val inputCount: Int?) : RunEvent

    @Serializable @SerialName("barrier")
    data class Barrier(override val atMs: Long, val kind: String) : RunEvent

    /**
     * Literal check of the final answer (answer in step [step]: [claims] is the number of facts that can be checked in the answer, [unmatched] is the number of facts that cannot be found in the material read;
     * [outward] means that this task has done something external or irreversible (so a verification model is requested).
     */
    @Serializable @SerialName("answer_check")
    data class AnswerCheck(override val atMs: Long, val step: Int, val claims: Int, val unmatched: List<String>, val outward: Boolean = false) : RunEvent

    /** In the submitted answers, there were a few things that were still not correct after being sent back once and were marked as unconfirmed. */
    @Serializable @SerialName("unconfirmed")
    data class Unconfirmed(override val atMs: Long, val step: Int, val items: List<String>) : RunEvent

    /** The code finds the source of the answer from the evidence ledger (App or web page, step, and screenshot of that step); use it for the "source" on the interface. */
    @Serializable @SerialName("sources")
    data class Sources(override val atMs: Long, val items: List<com.hmx.assistant.core.safety.verify.AnswerSource>) : RunEvent

    /** [step]: The final answer of which step is being checked (in the old record, it is the finish call; this event may be recorded before or after that reply); the old record does not. */
    @Serializable @SerialName("verifier")
    data class Verifier(override val atMs: Long, val verdict: String, val detailJson: String, val step: Int? = null) : RunEvent

    /** The actual items listed in the memory block of this task (code records, not model readme). */
    @Serializable @SerialName("memory_used")
    data class MemoryUsed(override val atMs: Long, val ids: List<String>) : RunEvent

    /** Agent saved an entry using memory_save; [status] is active / pending. */
    @Serializable @SerialName("memory_saved")
    data class MemorySaved(override val atMs: Long, val id: String, val kind: String, val status: String) : RunEvent

    /** Personal skills used: [how] = viewed (Agent used skill_read to read it); there is also injected in the old record (the full text was injected from the previous task), which is still used when reading. */
    @Serializable @SerialName("skill_used")
    data class SkillUsed(override val atMs: Long, val name: String, val how: String) : RunEvent

    @Serializable @SerialName("compressed")
    data class Compressed(override val atMs: Long, val foldedSteps: Int) : RunEvent

    /** [outcome]:[succeeded / unverified / failed / cancelled / error; [kind] is the failed category (lowercase name of FailKind), the rest are null, and the old record has none. */
    @Serializable @SerialName("task_ended")
    data class TaskEnded(override val atMs: Long, val outcome: String, val answerOrReason: String, val kind: String? = null) : RunEvent

    /**
     * Total metered model calls during this run (see [com.hmx.assistant.core.model.usage.RunUsageTally]).
     * [calls] is the number of outer logic calls, including bypass calls such as intent judgment, verification, image viewing, compression, and outer layer failure retries;
     * [httpCalls] is the number of inference requests actually delivered to the HTTP client, including compatible retransmissions within the adapter. The old record does not have this item and cannot be deduced from [calls].
     * [unreported] / [httpUnreported] are respectively the number of logical calls with no reported usage, the number of actual requests that do not correspond to the final usage, and token that do not estimate failed requests.
     * Make a note at the end, after [TaskEnded]; ending judgment and memory retrieval after handing in the answer are not included (Token pages used are counted).
     */
    @Serializable @SerialName("model_calls")
    data class ModelCalls(
        override val atMs: Long, val calls: Int, val unreported: Int, val inputTokens: Long, val outputTokens: Long, val cachedTokens: Long,
        val httpCalls: Int? = null, val httpUnreported: Int? = null,
        val deepSeekCost: DeepSeekCost? = null,
        /** Number of calls whose provider explicitly reported a cache counter (including reported zero). */
        val cacheReportedCalls: Int = 0,
    ) : RunEvent

    /**
     * After the answer is given to the user, the model is also asked to judge the outcome of this run according to the result the user wants (see [com.hmx.assistant.core.agent.OutcomeJudge]):
     * [outcome] is done / partial / not_possible / unknown (not judged); [reason] In one sentence, something is missing. Recorded after [TaskEnded]; old records do not.
     */
    @Serializable @SerialName("outcome")
    data class OutcomeJudged(override val atMs: Long, val outcome: String, val reason: String = "", val model: String? = null) : RunEvent

    companion object {
        const val MAX_FIELD = 2000

        /** The upper limit of tool results: much larger than a one-screen element list, just to prevent abnormally large output from overwhelming the record file and memory. */
        const val MAX_RESULT = 100_000

        val json = Json { classDiscriminator = "type"; ignoreUnknownKeys = true }

        fun encode(e: RunEvent): String = json.encodeToString(serializer(), e)

        /** One line record; the events before the name change (screen_text, screen_saved) should be changed to the current writing method before reading. */
        fun decode(line: String): RunEvent = json.decodeFromJsonElement(serializer(), LegacyEvents.upgrade(json.parseToJsonElement(line)))

        /** The place written in the running record: App is the package name, and the site is "website domain name" (the same writing method as in previous records). */
        fun placeLabel(p: Place?): String? = p?.let { if (it.kind == com.hmx.assistant.core.screen.observation.PlaceKind.Site) "网站 ${it.name}" else it.name }

        fun clip(s: String): String = if (s.length <= MAX_FIELD) s else s.take(MAX_FIELD) + "…(已截短)"

        fun clipResult(s: String): String =
            if (s.length <= MAX_RESULT) s else s.take(MAX_RESULT) + "…(已截短,原长 ${s.length} 字)"
    }
}

/** Contents of run.json: A summary of a run, accumulated from events. */
@Serializable
data class RunSummary(
    val id: String,
    val goal: String,
    val model: String = "",
    val startedAtMs: Long,
    val endedAtMs: Long? = null,
    val outcome: String? = null,
    val answerOrReason: String? = null,
    val criteria: List<String> = emptyList(),
    val verdict: String? = null,
    /** The ending of judgment after handing in the answer is ([RunEvent.OutcomeJudged.outcome]); the ending of judgment without judgment (failure, cancellation, old record) is null. */
    val judged: String? = null,
    val steps: Int = 0,
    /** The upper limit of the number of steps in this run (see [RunEvent.TaskStarted.stepLimit]); old records may not be limited to null. */
    val stepLimit: Int? = null,
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val cachedTokens: Int = 0,
    /** Who initiated it (see [RunEvent.TaskStarted.origin]); the one initiated on the mobile phone is empty. */
    val origin: String? = null,
) {
    /** Count an event into the summary. */
    fun with(e: RunEvent): RunSummary = when (e) {
        is RunEvent.TaskStarted -> copy(model = e.model, origin = e.origin, stepLimit = e.stepLimit)
        is RunEvent.Criteria -> copy(criteria = e.criteria)
        is RunEvent.ModelReply -> copy(
            steps = maxOf(steps, e.step),
            inputTokens = inputTokens + (e.inputTokens ?: 0),
            outputTokens = outputTokens + (e.outputTokens ?: 0),
            cachedTokens = cachedTokens + (e.cachedTokens ?: 0),
        )
        is RunEvent.Verifier -> copy(verdict = e.verdict)
        is RunEvent.TaskEnded -> copy(endedAtMs = e.atMs, outcome = e.outcome, answerOrReason = e.answerOrReason)
        is RunEvent.OutcomeJudged -> copy(judged = e.outcome)
        else -> this
    }
}
