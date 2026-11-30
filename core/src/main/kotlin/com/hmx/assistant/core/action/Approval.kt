package com.hmx.assistant.core.action

import com.hmx.assistant.core.safety.gate.ConfirmationRequest
import com.hmx.assistant.core.run.Attendance
import com.hmx.assistant.core.run.RunOrigin
import com.hmx.assistant.core.run.RunProvenance

/**
 * The risk level of an action (recorded in the approval record, and verified based on this to know that the task has done external things). [Read] Only look or move between interfaces; [Change] Change things on the interface (click, type);
 * [External] Give something to someone else (send, submit); [Irreversible] Don't take it back (pay, place an order, delete); [Unknown] Can't see clearly what I clicked on.
 */
enum class ActionRisk { Read, Change, External, Irreversible, Unknown;

    /** Will affect the world outside the screen (or not sure if it will). */
    val outward: Boolean get() = this == External || this == Irreversible || this == Unknown
}

/**
 * When [payment] is true, this step costs money (payment, ordering, or external actions when there is an amount due on the screen): Ask the user first when asking.
 * When [ask] is not empty, it means that it is not on the screen, and the change cannot be undone (the tool is declared according to the parameters this time, such as the root command that will change things). When asking, also ask the user first,
 * That's it for the user to see; agree to only release the verbatim step.
 */
data class Risk(val level: ActionRisk, val payment: Boolean = false, val ask: ConfirmationRequest? = null)

/** The user's choice on the confirmation card: Agree this time, or disagree. */
enum class ConfirmChoice { Once, Deny;

    val approved: Boolean get() = this != Deny
}

/** Ask/Autonomous: Is it in autonomous mode at this moment (when it is switched to autonomous mode in the middle, the running task will follow it from the next step). Provided by the settings, it is changed to a fixed value in the test. */
fun interface ApprovalSettings {
    /** Autonomous mode: Don’t even ask for payment first. */
    fun autonomous(): Boolean

    companion object {
        /** Ask (default): Ask about the steps required for payment and instrument declaration (see [Risk.ask]) first. */
        val ASK = ApprovalSettings { false }
    }
}

sealed interface Approval {
    /** No need to ask. */
    data object Allow : Approval
    /** The user's consent is required this time (if there is a one-time consent, check it and use it). */
    data object Ask : Approval
    /** This operation cannot ask for user consent, and the action must be stopped. */
    data object Deny : Approval
}

/**
 * Review and Determination: Pure function. Payment and tool statements need to be asked (see [Risk.ask]) to ask; no one can be asked (unattended, subtask) or not on the phone
 * (channel, timing, MCP initiated) does none of these.
 */
object ApprovalPolicy {
    fun decide(risk: Risk, run: RunProvenance = RunProvenance()): Approval = when {
        // Unattended/not on the phone: Do not do anything that requires payment or tool declaration, or is irreversible; do everything that is read-only, interface changed, external but revocable
        (run.attendance == Attendance.Unattended || run.origin != RunOrigin.Ui) &&
            (risk.payment || risk.ask != null || risk.level == ActionRisk.Irreversible) -> Approval.Deny
        !risk.payment && risk.ask == null -> Approval.Allow
        else -> Approval.Ask
    }
}
