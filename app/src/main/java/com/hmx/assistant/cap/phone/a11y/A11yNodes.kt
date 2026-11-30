package com.hmx.assistant.cap.phone.a11y

import android.view.accessibility.AccessibilityNodeInfo

// Traversal of the barrier-free node tree: the upper limit of each location is passed in separately. The sequence is lazy, it stops when it is found, and will not fetch more parent nodes or child nodes.

/** The ancestors going up (excluding yourself), from near to far, up to [max]; stop at the root. */
internal fun AccessibilityNodeInfo.ancestors(max: Int): Sequence<AccessibilityNodeInfo> =
    generateSequence(parent) { it.parent }.take(max)

/** itself, and then up to [maxUp] levels of ancestors. */
internal fun AccessibilityNodeInfo.selfAndAncestors(maxUp: Int): Sequence<AccessibilityNodeInfo> =
    generateSequence(this) { it.parent }.take(maxUp + 1)

/** You and the nodes below, by level (breadth first), can go up to [max] at most. */
internal fun AccessibilityNodeInfo.breadthFirst(max: Int): Sequence<AccessibilityNodeInfo> = sequence {
    val queue = ArrayDeque<AccessibilityNodeInfo>().apply { add(this@breadthFirst) }
    var visited = 0
    while (queue.isNotEmpty() && visited++ < max) {
        val n = queue.removeFirst()
        yield(n)
        for (i in 0 until n.childCount) n.getChild(i)?.let(queue::add)
    }
}
