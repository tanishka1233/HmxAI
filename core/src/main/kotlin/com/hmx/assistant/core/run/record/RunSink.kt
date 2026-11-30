package com.hmx.assistant.core.run.record

/** Receiver of running records. The implementation swallows the disk write error by itself: recording failure cannot affect the task. */
interface RunSink {
    fun event(e: RunEvent)

    /** [png] is the saved picture of [mediaId]. */
    fun media(mediaId: Int, png: ByteArray) {}

    companion object {
        val NONE: RunSink = object : RunSink {
            override fun event(e: RunEvent) {}
        }
    }
}
