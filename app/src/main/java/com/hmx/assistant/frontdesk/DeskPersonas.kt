package com.hmx.assistant.frontdesk

import com.hmx.assistant.MaxApp
import com.hmx.assistant.core.frontdesk.DeskPersona
import com.hmx.assistant.core.prompt.PersonaPrompt
import com.hmx.assistant.settings.FeatureFlags

/**
 * The personality used in the front desk at the moment is the same as the background task selection method (see RunPrepStages): the one selected in the settings is the same for all dialogues;
 * When the personality function is turned off or not selected, it is the default title and there is no personality layer. Take it once for each round of chat and each time the call is connected.
 */
fun deskPersona(app: MaxApp): DeskPersona {
    val persona = if (FeatureFlags.get(app).persona()) app.personas.active() else null
    val assistant = PersonaPrompt.nickname(persona?.nickname)
    return DeskPersona(assistant, persona?.let { PersonaPrompt.layer(it.name, it.prompt, it.style, assistant) })
}
