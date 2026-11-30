package com.hmx.assistant.settings.ui.models

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hmx.assistant.ChineseUi
import com.hmx.assistant.ui.theme.MaxTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The key area in the service provider details: the title, each Key, added line and footnote are all based on the number of Key in the pool, and follow the interface language
 * (The assertion is written in simplified Chinese; this part was previously written in dead English).
 */
@RunWith(AndroidJUnit4::class)
class KeyPoolSectionDeviceTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createComposeRule()

    private val removed = mutableListOf<String>()
    private var added = 0

    private fun show(keys: List<String>) {
        compose.setContent {
            MaxTheme {
                KeyPoolSection(keys, showKeys = false, onToggleShow = {}, onRemove = { removed += it }, onAdd = { added++ })
            }
        }
    }

    @Test
    fun withoutKeysTheSectionSaysSoAndOffersToAddOne() {
        show(emptyList())
        compose.onNodeWithText("API Key").assertIsDisplayed()
        compose.onNodeWithText("还没有填 Key").assertIsDisplayed()
        compose.onNodeWithText("添加一个 Key 才能连接这家服务商").assertIsDisplayed()
        compose.onNodeWithText("必须填").assertIsDisplayed()
        compose.onNodeWithText("添加 API Key").assertIsDisplayed()
        compose.onNodeWithText("粘贴你的 Key 来连接").assertIsDisplayed()
        // When Key is not configured, there is no visible or hidden switching, and there is no footnote.
        compose.onNodeWithTag("toggle-show-keys").assertDoesNotExist()
        compose.onNodeWithText("再添加几个 Key，就能自动故障转移轮换。").assertDoesNotExist()
    }

    @Test
    fun oneKeyIsListedMaskedWithANudgeToAddMore() {
        show(listOf("key-one-0123456789"))
        compose.onNodeWithText("API Key 池 · 1 个 Key").assertIsDisplayed()
        compose.onNodeWithText("Key 1").assertIsDisplayed()
        // The middle is covered by default; plain text does not appear
        compose.onNodeWithText("key-one-…6789").assertIsDisplayed()
        compose.onNodeWithText("key-one-0123456789").assertDoesNotExist()
        compose.onNodeWithText("生效中").assertIsDisplayed()
        compose.onNodeWithText("再添加一个 Key 到轮换池").assertIsDisplayed()
        compose.onNodeWithText("再添加几个 Key，就能自动故障转移轮换。").assertIsDisplayed()
        // If there is only one handful, it will not be removed individually.
        compose.onNodeWithText("移除").assertDoesNotExist()
    }

    @Test
    fun showKeysToggleRevealsTheKeysInPlain() {
        var showKeys by mutableStateOf(false)
        compose.setContent {
            MaxTheme {
                KeyPoolSection(listOf("key-one-0123456789"), showKeys, onToggleShow = { showKeys = !showKeys }, onRemove = {}, onAdd = {})
            }
        }
        compose.onNodeWithText("显示 Key").assertIsDisplayed()
        compose.onNodeWithTag("toggle-show-keys").performClick()
        compose.onNodeWithText("key-one-0123456789").assertIsDisplayed()
        compose.onNodeWithText("隐藏 Key").assertIsDisplayed()
    }

    @Test
    fun severalKeysAreEachRemovableAndTheFooterExplainsRotation() {
        show(listOf("key-one-0123456789", "key-two-0123456789", "key-abc-0123456789"))
        compose.onNodeWithText("API Key 池 · 3 个 Key · 自动轮换").assertIsDisplayed()
        compose.onNodeWithText("Key 2").assertIsDisplayed()
        compose.onNodeWithText("Key 会自动轮换。遇到 429 限流或超时的 Key 会被跳过，等它恢复再用，任务不中断。").assertIsDisplayed()
        compose.onNodeWithTag("remove-key-0").assertIsDisplayed()
        compose.onNodeWithTag("remove-key-2").assertIsDisplayed()
        compose.onNodeWithTag("remove-key-1").performClick()
        assertEquals(listOf("key-two-0123456789"), removed)
        compose.onNodeWithText("添加 API Key").performClick()
        assertEquals(1, added)
    }
}
