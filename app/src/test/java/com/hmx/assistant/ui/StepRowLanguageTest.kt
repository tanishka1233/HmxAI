package com.hmx.assistant.ui

import com.hmx.assistant.R
import com.hmx.assistant.i18n.UiText
import com.hmx.assistant.i18n.UiTexts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import com.hmx.assistant.chat.ui.StepRow
import com.hmx.assistant.chat.ui.StepState

class StepRowLanguageTest {

    @Before
    fun setUp() {
        // The single test does not have the App process to install UiText.source; give ui_locale an English value to make the default "Chinese interface or not" judgment stable.
        UiText.source = object : UiTexts {
            override fun string(id: Int, args: Array<out Any?>): String =
                if (id == R.string.ui_locale) "en" else ""

            override fun plural(id: Int, count: Int, args: Array<out Any?>): String = ""
        }
    }

    @Test
    fun testShouldHideChineseReasonInNonChineseLocale() {
        assertTrue(StepRow.shouldHideRawReason("点击搜索按钮查找联系人 Ved", isChineseLocale = false))
        assertTrue(StepRow.shouldHideRawReason("在搜索框输入“ved”", isChineseLocale = false))
    }

    @Test
    fun testShouldKeepEnglishReasonInNonChineseLocale() {
        assertFalse(StepRow.shouldHideRawReason("Tap search button to find Ved", isChineseLocale = false))
        assertFalse(StepRow.shouldHideRawReason("Type \"ved\" in search box", isChineseLocale = false))
        assertFalse(StepRow.shouldHideRawReason("", isChineseLocale = false))
    }

    @Test
    fun testShouldKeepChineseReasonInChineseLocale() {
        assertFalse(StepRow.shouldHideRawReason("点击搜索按钮查找联系人 Ved", isChineseLocale = true))
    }

    @Test
    fun testShouldKeepJapaneseReasonInNonChineseLocale() {
        // The Japanese meaning of the model written according to the language instructions in the Japanese interface: contains Chinese characters and kana, is not Chinese, and should not be hidden.
        assertFalse(StepRow.shouldHideRawReason("検索ボタンをタップして連絡先を探す", isChineseLocale = false))
        assertFalse(StepRow.shouldHideRawReason("「微信」アプリを開く", isChineseLocale = false))
        // Japanese meanings are displayed as usual in the Chinese interface (the Chinese interface is never hidden).
        assertFalse(StepRow.shouldHideRawReason("設定を開いてBluetoothを確認する", isChineseLocale = true))
    }

    @Test
    fun testShouldHideKanjiOnlyReasonInNonChineseLocale() {
        // Text with pure Chinese characters and no pseudonyms cannot be distinguished from Chinese, and will still fall back in non-Chinese interfaces (remaining limitations, truthfully asserted).
        assertTrue(StepRow.shouldHideRawReason("設定確認", isChineseLocale = false))
    }

    @Test
    fun testStepRowTextFallback() {
        // When the interface language is English (ui_locale=en installed above), the Chinese output of the model will fall back to the localized title.
        val rowFallback = StepRow(
            step = 1,
            title = "Tap · WeChat",
            subtitle = "",
            state = StepState.Ok,
            reason = "点击“微信”应用图标",
        )
        assertEquals("Tap · WeChat", rowFallback.text)

        // When the model outputs English intent, it is always displayed directly.
        val rowEnglish = StepRow(
            step = 1,
            title = "Tap · WeChat",
            subtitle = "",
            state = StepState.Ok,
            reason = "Tap \"WeChat\" icon to open app",
        )
        assertEquals("Tap \"WeChat\" icon to open app", rowEnglish.text)
    }

    @Test
    fun testStepRowTextShowsJapaneseReasonUnderJapaneseUi() {
        // Japanese interface (ui_locale=ja): The model displays the Japanese meaning (including Chinese characters) written according to the language instructions directly without falling back to the localized title.
        UiText.source = object : UiTexts {
            override fun string(id: Int, args: Array<out Any?>): String =
                if (id == R.string.ui_locale) "ja" else ""

            override fun plural(id: Int, count: Int, args: Array<out Any?>): String = ""
        }
        val row = StepRow(
            step = 1,
            title = "タップ · WeChat",
            subtitle = "",
            state = StepState.Ok,
            reason = "「微信」アプリを開く",
        )
        assertEquals("「微信」アプリを開く", row.text)
    }
}
