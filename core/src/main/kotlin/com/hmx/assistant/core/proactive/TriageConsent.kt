package com.hmx.assistant.core.proactive

import com.hmx.assistant.core.model.ChatModel

/** Determine the service provider and model that will actually be used (lightweight model, no main model); [providerName] only tell the interface which one it is. */
data class TriageTarget(val providerId: String, val providerName: String, val model: String)

/**
 * What kind of model request is there in the background? There is a huge difference in the length of the reply: judging and summarizing the topic will reply with a few short tags; summarizing by segment, day, week, and month will reply
 * More than a dozen sentences, each with hundreds of words ([long]). When building the model, set the upper limit of recovery accordingly. You cannot have one upper limit for everything.
 */
enum class ProactiveCall(val long: Boolean) {
    Triage(false), Learn(false), Notes(true), Day(true), Span(true),
}

/** The built model and the service provider and model it uses: both come from the same read configuration. Check and agree with this [target] before sending a request. */
class TargetedModel(val target: TriageTarget, val model: ChatModel)

/** The user agrees to send the notification text to which model of which company. Only the service provider id and model name are recorded, without any notification content. */
data class TriageConsent(val providerId: String, val model: String) {
    /** Is the actual [target] to be used the one that was agreed upon? It does not count when there is no model. */
    fun covers(target: TriageTarget?): Boolean = target != null && target.providerId == providerId && target.model == model

    companion object {
        fun of(target: TriageTarget) = TriageConsent(target.providerId, target.model)

        /**
         * When the main switch is turned, the consent changes accordingly. Clear it if it is turned off (or cannot be used in this version): you need to confirm again when you turn it on again, and the last one will not be used.
         * When opening, the user clicks on the agreement in the confirmation box ([confirmed] is the company and model written in the confirmation box) and writes it down;
         * When opening, there is nothing that can be confirmed (the model has not been configured yet) and remains [current] - after configuration is completed, confirm on the page.
         */
        fun afterSwitch(on: Boolean, confirmed: TriageTarget?, current: TriageConsent?): TriageConsent? = when {
            !on -> null
            confirmed != null -> of(confirmed)
            else -> current
        }
    }
}

/** Can background model requests (judgment and induction) be sent now? */
enum class TriageGate {
    Off,
    /** It's on, but it doesn't have a model. */
    NoModel,
    /** It is on, but the actual service provider or model to be used is different from the one agreed: Stop and wait for the user to reconfirm. */
    NeedsConsent,
    Ready;

    companion object {
        fun of(on: Boolean, consent: TriageConsent?, target: TriageTarget?): TriageGate = when {
            !on -> Off
            target == null -> NoModel
            consent?.covers(target) != true -> NeedsConsent
            else -> Ready
        }
    }
}
