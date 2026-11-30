package com.hmx.assistant.core.screen.vision

import java.util.UUID

/** 0–999 Normalized coordinates, the same coordinate system as tap. */
data class Point(val x: Int, val y: Int)

/**
 * find_visually Found points: press (ref, snapshotId) to register, leaving only the most recent [capacity] (first in, first out),
 * Write down the hash of the screenshot when you find it, and use it to determine whether the screen has changed or not when tap. Any write operation is followed by [clear] by the caller.
 */
class LocateRegistry(private val capacity: Int = 20) {
    private class Entry(val point: Point, val hash: Long)

    private var next = 1
    private val entries = LinkedHashMap<String, Entry>()

    /** Returns (ref, snapshotId), in the form ("@v3", "loc_…"). The number is not reused within a mission. */
    fun put(x: Int, y: Int, hash: Long): Pair<String, String> {
        val ref = "@v${next++}"
        val snapshotId = "loc_${UUID.randomUUID()}"
        entries[key(ref, snapshotId)] = Entry(Point(x, y), hash)
        while (entries.size > capacity) entries.remove(entries.keys.first())
        return ref to snapshotId
    }

    fun get(ref: String, snapshotId: String): Pair<Point, Long>? = entries[key(ref, snapshotId)]?.let { it.point to it.hash }

    fun clear() = entries.clear()

    /** [snapshotId] are the ones that have been registered here and are still there. */
    fun has(snapshotId: String): Boolean = entries.keys.any { it.startsWith("$snapshotId|") }

    private fun key(ref: String, snapshotId: String) = "$snapshotId|$ref"
}
