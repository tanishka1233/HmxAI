package com.hmx.assistant.task

import com.hmx.assistant.core.run.Channel
import com.hmx.assistant.core.run.ChannelInput
import com.hmx.assistant.core.run.ChannelInputSink
import com.hmx.assistant.core.run.ChannelPeer
import com.hmx.assistant.core.run.Delivery
import com.hmx.assistant.core.run.SendOutcome

/** Task cards and notifications on mobile phones: The task service still draws the existing interface, and this adapter takes over the delivery ledger. */
class LocalChannel(private val deliverLocal: suspend (ChannelPeer, Delivery) -> SendOutcome) : Channel {
    override val id = ID
    override val confirms = true
    private var sink: ChannelInputSink? = null

    override fun start(sink: ChannelInputSink): AutoCloseable {
        this.sink = sink
        return AutoCloseable { if (this.sink === sink) this.sink = null }
    }

    override suspend fun send(peer: ChannelPeer, delivery: Delivery): SendOutcome =
        if (delivery is Delivery.Image) SendOutcome.Failed else deliverLocal(peer, delivery)
    suspend fun receive(input: ChannelInput) { sink?.receive(input) }

    companion object { const val ID = "local" }
}
