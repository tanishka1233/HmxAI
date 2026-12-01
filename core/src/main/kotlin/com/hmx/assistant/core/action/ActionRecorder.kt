package com.hmx.assistant.core.action

import com.hmx.assistant.core.safety.gate.Irreversible
import com.hmx.assistant.core.run.record.Redactor
import com.hmx.assistant.core.run.record.RunEvent
import com.hmx.assistant.core.run.record.RunSink
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import com.hmx.assistant.core.tool.Verb

/**
 * Action running records: tool results, confirmation levels, and screens. The screenshot numbers are posted here (the screenshots you save while looping are also numbered here).
 * Failure to record does not affect the task. When [saveScreen] is null, the sub-step screen will not be saved (the number will not be sent).
 */
class ActionRecorder(
    private val sink: RunSink,
    private val clock: () -> Long = System::currentTimeMillis,
    private val saveScreen: ((Int, ByteArray) -> Unit)? = null,
) {
    private var shots = 0

    val savesScreens: Boolean get() = saveScreen != null

    fun now(): Long = clock()

    fun nextShot(): Int = ++shots

    fun event(e: RunEvent) {
        try {
            sink.event(e)
        } catch (x: CancellationException) {
            throw x
        } catch (x: Throwable) {
            // Recording failure does not affect the task
        }
    }

    fun confirmation(hit: Irreversible, decision: String) =
        event(RunEvent.Confirmation(clock(), hit.action.name, RunEvent.clip(Redactor.text(hit.matched)), null, null, decision))

    /**
     * The location of the evidence ledger before the latest action that changed the state (changing things on the interface, external, irreversible, or writing operations in the sandbox; failure reported without saying that the interface has changed will not be counted);
     * If you have not read it again since then, please check it before submitting your answer (see AnswerReview). There is no such action for null.
     */
    var lastChangeMark: Int? = null
        private set

    fun noteChange(ledgerMark: Int) { lastChangeMark = ledgerMark }

    /** This task allows several external or irreversible actions (sending, submitting, placing an order, deleting...); you can decide whether to check the model based on this before submitting the answer. */
    var outwardActs = 0
        private set

    fun approval(origin: Origin, tool: String, hit: Irreversible, risk: Risk, decision: String) {
        if (decision == "allowed" && risk.level.outward) outwardActs++
        event(RunEvent.Approval(clock(), origin.step, origin.policy.source, tool, hit.action.name, RunEvent.clip(Redactor.text(hit.matched)),
            risk.level.name, risk.payment, decision))
    }

    /** The result of a call; [content] is the one handed to the model (or the caller), [extra] is the field that only enters the running record. */
    fun result(
        step: Int, tool: String, verb: Verb?, content: JsonObject, extra: JsonObject, changed: Boolean?, shotId: Int?, durationMs: Long,
        source: String, callId: String, waitMs: Long = 0,
    ) {
        // The user's answer may be a verification code, which will not be entered into the running record.
        val shown = if (verb == Verb.AskUser && content.containsKey("answer")) JsonObject(content + ("answer" to JsonPrimitive(HIDDEN_ANSWER))) else content
        val recorded = Redactor.result(verb, shown).let { if (extra.isEmpty()) it else JsonObject(it + extra) }
        event(RunEvent.ToolResult(clock(), step, tool, RunEvent.clipResult(Redactor.text(recorded.toString())), changed, shotId, durationMs,
            waitMs = waitMs, source = source, callId = callId))
    }

    /** When a sub-step picture is saved on site, the screenshot number is returned; when no picture is saved, it is null. */
    fun saveFrame(png: ByteArray): Int? {
        val save = saveScreen ?: return null
        val id = nextShot()
        try {
            save(id, png)
        } catch (x: CancellationException) {
            throw x
        } catch (x: Throwable) {
            // Same as above
        }
        return id
    }

    private companion object {
        const val HIDDEN_ANSWER = "(user's answer, not recorded)"
    }
}
