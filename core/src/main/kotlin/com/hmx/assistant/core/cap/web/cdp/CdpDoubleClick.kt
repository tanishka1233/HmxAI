package com.hmx.assistant.core.cap.web.cdp

import com.hmx.assistant.core.screen.uistate.DOUBLE_TAP_GAP_MS
import kotlinx.coroutines.delay

/**
 * Double-click: Press and lift twice on the same point. The second clickCount is 2, and the page receives click, click, dblclick (same as a real double-click).
 * The interval between two times is [gapMs], within the time limit for the browser to recognize a double click.
 */
suspend fun InputTrack.mouseDoubleClick(x: Double, y: Double, gapMs: Long = DOUBLE_TAP_GAP_MS) {
    mouse("mouseMoved", x, y, "none", 0, 0)
    mouse("mousePressed", x, y, "left", 1, 1)
    mouse("mouseReleased", x, y, "left", 0, 1)
    delay(gapMs)
    mouse("mousePressed", x, y, "left", 1, 2)
    mouse("mouseReleased", x, y, "left", 0, 2)
}
