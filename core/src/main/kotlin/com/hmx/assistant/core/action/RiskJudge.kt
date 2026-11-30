package com.hmx.assistant.core.action

import com.hmx.assistant.core.safety.gate.IrrevAction
import com.hmx.assistant.core.safety.gate.Irreversible
import com.hmx.assistant.core.safety.gate.IrreversibleDetector
import com.hmx.assistant.core.screen.uistate.ScreenSnapshot
import com.hmx.assistant.core.screen.uistate.UiElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import com.hmx.assistant.core.tool.Verb

/**
 * The risk of an action. [hit] is the result of the irreversible judgment (no judgment or no hit is null); [screen] is the screen on which the judgment is based, which should be read only when used.
 * The tool itself can declare the risk and replace the implementation, and the judgment and approval do not need to be changed.
 */
fun interface RiskJudge {
    fun assess(verb: Verb?, hit: Irreversible?, screen: () -> ScreenSnapshot?): Risk
}

/** According to the existing irreversible judgment and screen reading signal classification; whether to spend money is judged according to the action category and the amount on the screen, not according to App. */
object ClassifiedRisk : RiskJudge {
    /** Change the actions of things on the interface; other writing operations (return, slide, open App, open URL) are just moving between interfaces. */
    private val CHANGE_VERBS = setOf(Verb.Tap, Verb.TypeText, Verb.ClearText, Verb.PressKey, Verb.Upload, Verb.Interact)

    /** This action will change things on the interface (not just moving between interfaces); irreversible and external actions are also made by these actions. */
    fun changesState(verb: Verb?): Boolean = verb in CHANGE_VERBS

    override fun assess(verb: Verb?, hit: Irreversible?, screen: () -> ScreenSnapshot?): Risk {
        val level = when (hit?.action) {
            null -> if (verb in CHANGE_VERBS) ActionRisk.Change else ActionRisk.Read
            IrrevAction.send, IrrevAction.submit -> ActionRisk.External
            IrrevAction.pay, IrrevAction.order, IrrevAction.delete -> ActionRisk.Irreversible
            IrrevAction.other -> ActionRisk.Unknown
        }
        if (hit == null) return Risk(level)
        // The amount is the content of the page and does not mean that this step costs money. It is clear that payment/order placement is always blocked; other actions must have a payable context such as totaling or payment panel.
        val payment = when (hit.action) {
            IrrevAction.pay, IrrevAction.order -> true
            IrrevAction.send, IrrevAction.submit -> false
            else -> screen()?.let(IrreversibleDetector::hasPayableAmount) == true
        }
        return Risk(level, payment)
    }

    /** Which element the action falls on: Find the numbered element by number, type in the focused input box, and click on the coordinates to get the smallest element containing the point. */
    fun target(verb: Verb?, args: JsonObject, s: ScreenSnapshot): UiElement? {
        fun str(k: String) = (args[k] as? JsonPrimitive)?.contentOrNull
        str("ref")?.let { ref -> return s.elements.firstOrNull { it.ref == ref } }
        if (verb == Verb.TypeText || verb == Verb.ClearText) return s.elements.firstOrNull { it.focused && it.editable }
        val x = str("x")?.toDoubleOrNull() ?: return null
        val y = str("y")?.toDoubleOrNull() ?: return null
        return s.elements.filter { e -> e.bounds.size == 4 && x >= e.bounds[0] && x <= e.bounds[2] && y >= e.bounds[1] && y <= e.bounds[3] }
            .minByOrNull { (it.bounds[2] - it.bounds[0]).toLong() * (it.bounds[3] - it.bounds[1]) }
    }
}
