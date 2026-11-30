package com.hmx.assistant.frontdesk

import com.hmx.assistant.core.frontdesk.DeskWords

/** For testing purposes: Accept the exact words and hand them over as they are (for testing purposes, not for verification purposes). */
object AnyWords : DeskWords {
    override fun said(fragment: String): String = fragment
    override fun saidNow(fragment: String): String = fragment
}
