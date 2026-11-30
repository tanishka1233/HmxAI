package com.hmx.assistant.core.frontdesk

import com.hmx.assistant.core.prompt.PersonaPrompt
import com.hmx.assistant.core.prompt.Prompts

/**
 * The personality used in the front desk is the same as the background task: [assistant] is the assistant’s name (default MAX), [layer] is the assembled personality layer
 * ([PersonaPrompt.layer], null when no personality is selected or the default is null).
 */
data class DeskPersona(val assistant: String = PersonaPrompt.DEFAULT_NICKNAME, val layer: String? = null)

/**
 * The system prompt words at the front desk: one to speak to the user himself, and one to speak for the owner on the phone.
 * Spoken language scenarios (voice calls, phone calls) add [LlmBrain.SPOKEN_STYLE] at the front;
 * In the phone version, fill in the mission briefing and call rules as they are. Even if there are {{…}} in them, they will be retained as the original text.
 */
object DeskPrompt {
    /**
     * The front-end prompt word for talking to the user himself; [spoken] is true. When it is true, it requires writing a reply in a read-out manner. The layering is the same as the backend:
     * Character description (the title goes into the first sentence) → Description when the title is changed (`persona/renamed.md`) → Personality level.
     * The same set of personalities is the same byte by byte; the default personality does not have the last two layers.
     */
    fun user(spoken: Boolean, persona: DeskPersona = DeskPersona()): String {
        // The title falls outside the personality fence. Please clean it yourself here. Don’t expect the caller to clean it.
        val name = PersonaPrompt.nickname(persona.assistant)
        val body = listOfNotNull(
            Prompts.fill(Prompts.role("front_desk"), mapOf("assistant" to name)),
            if (name == PersonaPrompt.DEFAULT_NICKNAME) null else Prompts.fill(Prompts.read("persona/renamed.md"), mapOf("assistant" to name)),
            persona.layer,
        ).joinToString("\n\n")
        return if (spoken) LlmBrain.SPOKEN_STYLE + "\n\n" + body else body
    }

    /** The front desk prompt words on the phone: [brief] are the mission briefing for this call, [policy] are the call rules, fill them in word for word. */
    fun phone(brief: String, policy: String): String =
        LlmBrain.SPOKEN_STYLE + "\n\n" +
            Prompts.fill(Prompts.role("front_desk_phone"), mapOf("brief" to brief, "policy" to policy))
}
