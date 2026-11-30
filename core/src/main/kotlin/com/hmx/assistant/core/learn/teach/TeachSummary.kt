package com.hmx.assistant.core.learn.teach

import com.hmx.assistant.core.learn.skills.PersonalSkill
import kotlinx.coroutines.CancellationException

/**
 * One-time arrangement: sort out the skills and write them in for confirmation.
 *
 * If the user abandons this demonstration during the summary period, or has started a new demonstration, he will not write anything - the draft that the model has returned cannot be placed in the pending confirmation.
 * Otherwise, there will be an unclaimed draft in the skill list. The write disk itself is checked again by the caller in the same lock session,
 * The two [current] checks here are just to detect "no need to go further" earlier (model calling is also a cost).
 */
object TeachSummary {
    sealed interface Outcome {
        /** A draft has been written for confirmation; [byModel] indicates whether the text was written by the model. */
        data class Drafted(val draftId: String, val skill: PersonalSkill, val byModel: Boolean) : Outcome

        /** This demonstration is still there, but no usable draft has been compiled. */
        data object Failed : Outcome

        /** The session has been discarded or replaced with a new one, and nothing has been written. */
        data object Abandoned : Outcome
    }

    /**
     * @param current Isn’t this the demonstration now?
     * @param build Leave it to the model or local machine for sorting
     * @param store is written to be confirmed and recorded in the session; when the session is no longer this time, it must return false
     * @param newId Number of the new draft
     */
    suspend fun run(
        current: () -> Boolean,
        build: suspend () -> TeachDraft.Result?,
        store: (String, TeachDraft.Result) -> Boolean,
        newId: () -> String,
    ): Outcome {
        if (!current()) return Outcome.Abandoned
        val result = try {
            build()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (result == null) return if (current()) Outcome.Failed else Outcome.Abandoned
        if (!current()) return Outcome.Abandoned
        val id = newId()
        val stored = try {
            store(id, result)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
        return when {
            stored -> Outcome.Drafted(id, result.skill, result.byModel)
            current() -> Outcome.Failed
            else -> Outcome.Abandoned
        }
    }
}
