package com.hmx.assistant.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hmx.assistant.ChineseUi
import com.hmx.assistant.R
import com.hmx.assistant.teach.TeachNotice
import com.hmx.assistant.ui.theme.MaxTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import com.hmx.assistant.teach.ui.Summarizing
import com.hmx.assistant.teach.ui.TeachDonePage
import com.hmx.assistant.teach.ui.TeachIntroPage
import com.hmx.assistant.teach.ui.TeachSummaryPage
import com.hmx.assistant.teach.ui.TeachSummaryView

@RunWith(AndroidJUnit4::class)
class TeachScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun str(id: Int, vararg args: Any): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)

    private fun view(
        folded: List<String> = listOf("切到「桌面」", "点了「小红书」"),
        basic: Boolean = false,
    ) = TeachSummaryView(
        display = "小红书搜装修并收藏",
        description = "当你说「帮我找装修案例并收藏第一条」时用",
        body = """
            ## entrance
            直接启动小红书。
            ## steps
            1. 启动小红书
            ## What's easy to make mistakes
            收藏在笔记右下角。
            ## How to calculate it (verify evidence)
            底部出现已收藏。
            ## When to stop and hand it over to the user
            进入登录页时停。
        """.trimIndent(),
        folded = folded,
        basic = basic,
    )

    @Test fun summaryShowsTheSkillSectionsAndFoldedNote() {
        compose.setContent { MaxTheme { TeachSummaryPage(view(), {}, {}, {}) } }
        compose.onNodeWithText("入口").assertIsDisplayed()
        compose.onNodeWithText("怎样算办成", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(str(R.string.teach_folded_n, 2)).assertIsDisplayed()
        compose.onNodeWithTag("teach-accept").assertHasClickAction()
    }

    @Test fun summaryWithoutFoldedStepsHidesTheNote() {
        compose.setContent { MaxTheme { TeachSummaryPage(view(folded = emptyList()), {}, {}, {}) } }
        compose.onNodeWithTag("teach-folded").assertDoesNotExist()
    }

    @Test fun summaryWithoutModelExplainsTheLocalSummary() {
        compose.setContent { MaxTheme { TeachSummaryPage(view(basic = true), {}, {}, {}) } }
        compose.onNodeWithText(str(R.string.teach_basic_note)).assertIsDisplayed()
    }

    @Test fun acceptButtonCallsBack() {
        var accepted = 0
        compose.setContent { MaxTheme { TeachSummaryPage(view(), { accepted++ }, {}, {}) } }
        compose.onNodeWithTag("teach-accept").performClick()
        assertEquals(1, accepted)
    }

    @Test fun introStartCallsBack() {
        val started = mutableListOf<String>()
        compose.setContent { MaxTheme { TeachIntroPage("", { started += it }) } }
        // No goal written: don’t start, just say it directly below the box
        compose.onNodeWithTag("teach-start").performClick()
        assertEquals(0, started.size)
        compose.onNodeWithText("先写一句目标。").assertExists()
        // Write down your goals before starting
        compose.onNodeWithTag("teach-goal").performTextInput("每天早上打卡")
        compose.onNodeWithTag("teach-start").performClick()
        assertEquals(listOf("每天早上打卡"), started)
    }

    @Test fun donePageOffersChatAndTeachAgain() {
        compose.setContent {
            MaxTheme { TeachDonePage("小红书搜装修并收藏", "帮你在小红书找案例并收藏第一条", {}, {}) }
        }
        compose.onNodeWithTag("teach-done").assertIsDisplayed()
        compose.onNodeWithTag("teach-back-chat").assertHasClickAction()
        compose.onNodeWithTag("teach-again").assertHasClickAction()
    }

    /** I didn’t see the summary page of the operation: explain clearly what kind of failure it was, and leave two options: "organize it again" and "give up". */
    @Test fun failedSummaryExplainsItselfAndOffersRetryAndDiscard() {
        var retried = 0
        var discarded = 0
        compose.setContent {
            MaxTheme {
                Summarizing(failed = true, notice = TeachNotice.NoSteps, onRetry = { retried++ }, onDiscard = { discarded++ })
            }
        }
        compose.onNodeWithText(str(R.string.teach_no_steps_again)).assertIsDisplayed()
        compose.onNodeWithTag("teach-retry").assertHasClickAction().performClick()
        compose.onNodeWithTag("teach-discard").assertHasClickAction().performClick()
        assertEquals(1, retried)
        assertEquals(1, discarded)
    }
}
