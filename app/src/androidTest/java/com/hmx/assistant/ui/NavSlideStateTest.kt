package com.hmx.assistant.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hmx.assistant.ui.theme.MaxTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Interface status when changing pages: Return to the page that is still on the stack and restore it as it is. After popping out of the stack, it will be a new page when you re-enter. */
@RunWith(AndroidJUnit4::class)
class NavSlideStateTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun backRestoresAndReentryStartsFresh() {
        var stack by mutableStateOf(listOf("root", "list"))
        compose.setContent {
            MaxTheme {
                val states = rememberPageStates()
                NavSlide(stack, depth = { it.size }, states = states, pageKey = { it.last() }) { s ->
                    var taps by rememberSaveable { mutableIntStateOf(0) }
                    Column {
                        Text("${s.last()}:$taps")
                        Button(onClick = { taps++ }) { Text("tap-${s.last()}") }
                    }
                }
            }
        }
        repeat(2) { compose.onNodeWithText("tap-list").performClick() }
        compose.onNodeWithText("list:2").assertIsDisplayed()

        // Go to the next level and return: the previous level is the same
        compose.runOnIdle { stack = listOf("root", "list", "detail") }
        compose.onNodeWithText("tap-detail").performClick()
        compose.onNodeWithText("detail:1").assertIsDisplayed()
        compose.runOnIdle { stack = listOf("root", "list") }
        compose.onNodeWithText("list:2").assertIsDisplayed()

        // Return to the level where you exited the stack: start from the beginning
        compose.runOnIdle { stack = listOf("root", "list", "detail") }
        compose.onNodeWithText("detail:0").assertIsDisplayed()

        // Return to the root, then enter list: from the entrance and start from the beginning
        compose.runOnIdle { stack = listOf("root") }
        compose.onNodeWithText("root:0").assertIsDisplayed()
        compose.runOnIdle { stack = listOf("root", "list") }
        compose.onNodeWithText("list:0").assertIsDisplayed()
    }

    @Test
    fun sameTopWithDifferentStackKeepsThePage() {
        // The lower pages are removed, but the top page remains unchanged: no page changes are repeated, and two pages with the same name do not appear.
        var stack by mutableStateOf(listOf("root", "call", "settings"))
        compose.setContent {
            MaxTheme {
                val states = rememberPageStates()
                NavSlide(stack, depth = { it.size }, states = states, pageKey = { it.last() }) { s ->
                    var taps by rememberSaveable { mutableIntStateOf(0) }
                    Column {
                        Text("${s.last()}:$taps")
                        Button(onClick = { taps++ }) { Text("tap-${s.last()}") }
                    }
                }
            }
        }
        compose.onNodeWithText("tap-settings").performClick()
        compose.runOnIdle { stack = listOf("root", "settings") }
        compose.onNodeWithText("settings:1").assertIsDisplayed()
    }
}
