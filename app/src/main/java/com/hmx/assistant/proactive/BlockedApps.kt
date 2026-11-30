package com.hmx.assistant.proactive

import com.hmx.assistant.core.device.access.AppAccessState
import com.hmx.assistant.core.proactive.NoticeDecision
import com.hmx.assistant.core.proactive.NoticeFilter
import com.hmx.assistant.core.proactive.NoticeInbox
import com.hmx.assistant.core.proactive.NoticeRecord

/**
 * The "Application Access" setting looks like this now: [known] is readable but cannot be read, and when it is readable, [blocked] is the disabled package name.
 * Not being able to read them does not mean that none of them are disabled: at that time, I didn’t know which ones App were not allowed to touch, and the active abilities were all stopped (not read, not sent, not brought into tasks), and the ones saved did not move.
 */
data class AppGate(val known: Boolean, val blocked: Set<String>) {
    companion object {
        /** From the copy saved in "Application Access": bring it with you even if you can't read it (the copy with only the disabled ones will treat the ones that can't be read as none of them are disabled). */
        fun of(state: AppAccessState) = AppGate(state.available, state.blocked)
    }
}

/** The App disabled in "Application Access" looks like in the active ability: not summarized; after being disabled, all the ones that have been collected will be removed. All are raised in the ProactiveRuntime serial coroutine. */
internal object BlockedApps {
    /** Can this notification of App be read now (the package name level, before reading the content): If "Application Access" cannot be read, none will be read. */
    fun readable(pkg: String, allowed: Set<String>, gate: AppGate): Boolean =
        gate.known && NoticeFilter.decidePackage(pkg, allowed, gate.blocked) == NoticeDecision.Keep

    /** Whether to accept this notification now (read it again after cleaning and disassembling it); when "Application Access" cannot be read out, do not accept any notification. */
    fun admits(r: NoticeRecord, allowed: Set<String>, gate: AppGate): Boolean =
        gate.known && NoticeFilter.decide(r, allowed, gate.blocked) == NoticeDecision.Keep

    /**
     * Can this App be summarized now: it is checked, it is not "Do not summarize from it", it is not disabled in "Application Access", it is not MAX itself.
     * If "Application Access" cannot be read, it is not handled here ([blocked] is empty at that time): Use this to clear the events to be summarized. When it cannot be read, it should only stop and should not be cleared.
     */
    fun learnEligible(pkg: String, allowed: Set<String>, optOut: Set<String>, blocked: Set<String>): Boolean =
        pkg in allowed && pkg !in optOut && pkg !in blocked && !NoticeFilter.isSelf(pkg)

    /**
     * The disabled App has changed ([blocked] is now the entire copy): their records are removed from the inbox (judgment results and reminders follow the inbox),
     * If the judgment request that is being sent belongs to them, it will be cancelled. The events to be summarized will be removed. The summary request that is being sent will be canceled (press [learnEligible] to confirm on the summary side.
     * The original text of the notice and the summarized sentences they stored were also removed.
     */
    fun purge(blocked: Set<String>, inbox: NoticeInbox, triage: TriageRunner, learn: LearnRunner) {
        inbox.removePackages { it !in blocked }
        triage.dropApps { it !in blocked }
        learn.forgetApps(blocked)
    }

    /**
     * "Application access" has changed ([gate] is now): if you can read it, press the disabled one to clear it ([purge]); if you can't read it, don't delete anything (I don't know which ones are disabled).
     * In both cases, let the judgment and summary read again: when they can't read it, they stop sending the request and wait. When they can read it, they continue to do it - clear it first and then read it. Disabled ones will not be sent again.
     */
    fun accessChanged(gate: AppGate, inbox: NoticeInbox, triage: TriageRunner, learn: LearnRunner) {
        if (gate.known) purge(gate.blocked, inbox, triage, learn) else learn.poke()
        triage.poke()
    }
}
