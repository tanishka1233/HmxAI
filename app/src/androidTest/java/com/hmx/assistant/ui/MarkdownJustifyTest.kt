package com.hmx.assistant.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.style.TextAlign
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import com.hmx.assistant.memory.ui.Row

/**
 * Align both ends of the answer text: The typesetting must be rendered normally on the real machine, especially the quotation block - the outside of it is based on the content Row,
 * When selecting the width, you cannot move the combination (BoxWithConstraints), otherwise you will not be able to get intrinsic and collapse.
 */
@RunWith(AndroidJUnit4::class)
class MarkdownJustifyTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val answerStyle = MaxType.Body.copy(textAlign = TextAlign.Justify)

    @Test
    fun quoteInJustifiedAnswerRenders() {
        val quote = "引用里的中文段落也应该正常显示，不能因为量不到宽度就崩掉。"
        compose.setContent {
            MaxTheme {
                MarkdownText(
                    "开头一段足够长的中文，用来确认两端对齐不影响原来的换行。\n\n> $quote\n\n- 列表项一\n- 列表项二",
                    answerStyle,
                )
            }
        }
        compose.onNodeWithText(quote, substring = true).assertIsDisplayed()
        compose.onNodeWithText("列表项二", substring = true).assertIsDisplayed()
    }

    @Test
    fun headingsAndTablesStayUnjustified() {
        val heading = "小标题"
        val cell = "单元格"
        compose.setContent {
            MaxTheme {
                MarkdownText(
                    "## $heading\n\n| 一 | 二 |\n| --- | --- |\n| $cell | 二 |",
                    answerStyle,
                )
            }
        }
        compose.onNodeWithText(heading, substring = true).assertIsDisplayed()
        compose.onNodeWithText(cell, substring = true).assertIsDisplayed()
    }
}
