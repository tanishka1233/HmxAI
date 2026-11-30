package com.hmx.assistant.mcp.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hmx.assistant.ChineseUi
import com.hmx.assistant.core.cap.mcp.McpCatalog
import com.hmx.assistant.settings.KeyCipher
import com.hmx.assistant.settings.McpServerStore
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/** MCP Return to the server page: Go back to the previous level step by step in the page, and do not leave this page until you reach the service list (in the past, the system return key directly exited the entire page). */
@RunWith(AndroidJUnit4::class)
class McpServersBackTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun systemBackReturnsOneLevelInsideTheMcpPageThenLeaves() {
        val store = McpServerStore(tmp.root, TrivialCipher(), OkHttpClient(), catalog = McpCatalog.Empty)
        var left = 0
        compose.setContent { McpServersScreen(store, onBack = { left++ }) }

        compose.onNodeWithText("MCP 服务器").assertIsDisplayed()
        compose.onNodeWithText("浏览服务目录").performClick()
        compose.onNodeWithText("MCP 服务").assertIsDisplayed()

        Espresso.pressBack()
        compose.onNodeWithText("MCP 服务器").assertIsDisplayed()
        assertEquals(0, left)

        Espresso.pressBack()
        assertEquals(1, left)
    }

    private class TrivialCipher : KeyCipher {
        override fun encrypt(plain: ByteArray) = plain
        override fun decrypt(data: ByteArray) = data
    }
}
