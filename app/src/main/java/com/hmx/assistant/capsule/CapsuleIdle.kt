package com.hmx.assistant.capsule

import com.hmx.assistant.chat.CurrentChat

/**
 * Which conversation the card will continue when the idle icon is clicked (pure logic): the one the user is in App ([current], see [CurrentChat]); continue when there is no record
 * The most recent one read by the caller ([recent], only available when the process has just started and the old version is not recorded); if there is neither, it is a new dialogue card.
 *
 * [title] gives the title of the conversation [CurrentChat.Open.id] (given by the user or the first sentence), or returns null if it is not yet available.
 */
object CapsuleIdle {
    fun chat(current: CurrentChat?, recent: CardView.Chat?, title: (String) -> String? = { null }): CardView.Chat = when (current) {
        null -> recent ?: CardView.Chat(null)
        CurrentChat.Fresh -> CardView.Chat(null, fresh = true)
        // Remember that it is "the one the user is in at the moment": do not grab the card for other conversations that have ended and are still pending (see [CapsuleCards.of])
        is CurrentChat.Open -> CardView.Chat(current.id, title = title(current.id), current = true)
    }
}
