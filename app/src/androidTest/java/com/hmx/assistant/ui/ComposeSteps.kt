package com.hmx.assistant.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.platform.app.InstrumentationRegistry
import com.hmx.assistant.R
import com.hmx.assistant.i18n.AppLanguage

/**
 * Several steps of interface testing do not rely on the state left by the previous test: the activity of each test is newly opened, but the window (activity, pop-up window) of the previous test is
 * Exiting takes time. Before clicking, wait until only one of the test points actually appears on the screen. The one you click will not be in the old window or has not been placed yet.
 */
internal fun ComposeContentTestRule.awaitOne(text: String, inDialog: Boolean = false, timeoutMs: Long = 5_000): SemanticsNodeInteraction {
    val matcher = if (inDialog) hasText(text) and hasAnyAncestor(isDialog()) else hasText(text)
    waitUntil(timeoutMs) { onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().size == 1 }
    return onNode(matcher, useUnmergedTree = true)
}

/** Buttons in pop-up windows: Wait for the pop-up window to appear before clicking it. */
internal fun ComposeContentTestRule.clickInDialog(text: String) {
    awaitOne(text, inDialog = true).performClick()
    waitForIdle()
}

/**
 * Write [text] in the dialog box and click Send. Send the click action of the button away without pressing the screen coordinate point: when writing, the input box gets the focus and the input method starts to pop up.
 * The input field moves up along with the keyboard; when you click on the coordinate point, you get the position during the animation, which often falls outside the input field - you don't click to send.
 * It was also regarded as "clicking outside the input area" and the keyboard was put away, the words were left in the box, and the task was not started. The button name is taken from the current interface language App.
 */
internal fun ComposeContentTestRule.typeAndSend(text: String) {
    onNode(hasSetTextAction()).performTextInput(text)
    onNodeWithContentDescription(appString(R.string.chat_send)).performSemanticsAction(SemanticsActions.OnClick)
    waitForIdle()
}

/** Press App to select the text in the current interface language. */
internal fun appString(id: Int): String =
    AppLanguage.resources(InstrumentationRegistry.getInstrumentation().targetContext).getString(id)
