package com.hmx.assistant.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackTicketsTest {

    @Test
    fun `新请求使旧请求失效`() {
        val tickets = PlaybackTickets()
        val first = tickets.begin()
        assertTrue(tickets.owns(first))
        val second = tickets.begin()
        assertFalse(tickets.owns(first))
        assertTrue(tickets.owns(second))
    }

    @Test
    fun `写文件完成时旧请求的回调被丢弃`() {
        val tickets = PlaybackTickets()
        // The first request starts writing the file (pending), and the second request comes in immediately.
        val staleWrite = tickets.begin()
        val freshWrite = tickets.begin()
        // The old file is completed first: its generation has been invalidated and is not allowed to be implemented as a player.
        assertFalse(tickets.owns(staleWrite))
        // Newly written file completed: Only it can continue to build MediaPlayer
        assertTrue(tickets.owns(freshWrite))
    }

    @Test
    fun `主动停下后旧播放器的回调被丢弃`() {
        val tickets = PlaybackTickets()
        val playing = tickets.begin()
        // The user clicks Stop; prepare is still on the way MediaPlayer before calling back onPrepared
        tickets.invalidate()
        assertFalse(tickets.owns(playing))
        // The next time you play after that, you will get a new generation and will not be affected by this invalidation.
        val next = tickets.begin()
        assertTrue(tickets.owns(next))
    }

    @Test
    fun `同一代次内多次回调都算数`() {
        val tickets = PlaybackTickets()
        val ticket = tickets.begin()
        assertTrue(tickets.owns(ticket))
        assertTrue(tickets.owns(ticket))
    }
}
