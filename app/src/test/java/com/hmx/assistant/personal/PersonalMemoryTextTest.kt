package com.hmx.assistant.personal

import com.hmx.assistant.core.learn.memory.MemoryContext
import com.hmx.assistant.core.learn.memory.MemoryItem
import com.hmx.assistant.core.learn.memory.MemoryKind
import com.hmx.assistant.core.learn.memory.MemorySource
import com.hmx.assistant.core.learn.memory.MemoryStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonalMemoryTextTest {
    private fun item(i: Int, content: String, type: String = "user_said", status: MemoryStatus = MemoryStatus.active, pinned: Boolean = false) = MemoryItem(
        id = "m$i", kind = MemoryKind.fact, content = content, keywords = emptyList(),
        source = MemorySource(type, atMs = 0L), status = status, pinned = pinned, createdAt = 0L, updatedAt = i.toLong(),
    )

    // Put the top one first, the new one first; don’t bring it if it’s not approved; MAX The one you summarized by yourself is marked at the top.
    @Test fun ordersItemsAndMarksInferredOnesUpFront() {
        val text = personalMemoryText(listOf(
            item(1, "用户喜欢喝茶"),
            item(2, "用户常在张江一带活动", type = MemoryContext.INFERRED),
            item(3, "置顶的事", pinned = true),
            item(4, "还没批准的做法", status = MemoryStatus.pending),
        ))
        assertEquals(listOf("置顶的事", PERSONAL_INFERRED_MARK + "用户常在张江一带活动", "用户喜欢喝茶"), text.lines())
    }

    // Installation up to the upper limit will be counted as a whole piece: each piece is either completely carried (summary and marked), or not carried, and there will not be only half a piece left or lost. "This is not what the user said."
    @Test fun neverCutsAnItemOrItsMarkAtTheLimit() {
        val body = "字".repeat(200)
        // After the 32 items were 200 words each, it was the turn of one summary: the old way of writing the whole paragraph was cut off to 6500 words, while this one only has the first 68 words left, and the mark is cut off at the end.
        val items = (1..32).map { item(100 - it, body) } + item(1, "归".repeat(200), type = MemoryContext.INFERRED) + (1..7).map { item(-it, body) }
        val text = personalMemoryText(items)
        assertTrue(text.length <= 6500)
        val lines = text.lines()
        assertTrue(lines.all { it == body || it == PERSONAL_INFERRED_MARK + "归".repeat(200) })
        assertFalse("归纳的那条装不下就整条不带", lines.any { it.startsWith("归") })
        // If the upper limit is relaxed, just cover the whole strip with the mark in front.
        assertTrue(personalMemoryText(items, max = 7000).lines().any { it == PERSONAL_INFERRED_MARK + "归".repeat(200) })
    }
}
