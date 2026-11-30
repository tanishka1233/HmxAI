package com.hmx.assistant.core.agent

import com.hmx.assistant.core.run.record.RunEvent
import com.hmx.assistant.core.run.record.RunSink

/**
 * The running records are written in order of cause and effect: the observations ([observed]) read in a call and recorded in the evidence ledger are stored first, and are written out after the tool results of this call;
 * Reading without tool results (one screen read when returning, one glance after the batch is completed) is written before the next other event. There is nothing between the model response and the tool results.
 */
internal class RecordOrder(private val sink: RunSink) : RunSink {
    private val pending = mutableListOf<RunEvent.Observed>()

    fun observed(e: RunEvent.Observed) {
        synchronized(pending) { pending += e }
    }

    override fun event(e: RunEvent) {
        if (e !is RunEvent.ModelReply && e !is RunEvent.ToolResult) flush()
        sink.event(e)
        if (e is RunEvent.ToolResult) flush()
    }

    override fun media(mediaId: Int, png: ByteArray) = sink.media(mediaId, png)

    private fun flush() {
        val out = synchronized(pending) { pending.toList().also { pending.clear() } }
        out.forEach(sink::event)
    }
}
