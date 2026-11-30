package com.hmx.assistant.core.run

/** The question is sent from AgentLoop and is delivered by the current channel; the answer is still only returned from RunInbox. */
interface Interaction {
    suspend fun publish(ask: Delivery.Ask): DeliveryState
    fun resolved(askId: String)
}

/** Today's interface and notifications are displayed by App status subscription, which is considered visible when published. */
object LocalInteraction : Interaction {
    override suspend fun publish(ask: Delivery.Ask) = DeliveryState.Delivered
    override fun resolved(askId: String) = Unit
}

class ChannelInteraction(
    private val outbox: Outbox,
    private val channel: Channel,
    private val peer: ChannelPeer,
) : Interaction {
    override suspend fun publish(ask: Delivery.Ask): DeliveryState = outbox.deliver(channel, peer, ask).state
    override fun resolved(askId: String) = Unit
}
