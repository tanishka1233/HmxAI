package com.hmx.assistant.ui

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hmx.assistant.ui.components.GroupCard
import com.hmx.assistant.ui.components.ListRow
import com.hmx.assistant.ui.components.PageScaffold
import com.hmx.assistant.ui.components.PageScrolls
import com.hmx.assistant.ui.components.PlainListTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The page displayed when the page is cut at one place returns from the sub-page and stops at the original position: it has the same structure as the setting page. The side of the page cut holds [PageScrolls], and each page takes its own from it.
 * Each line on the list page has a description: in the simple list, the description is received as a footnote under the card, and comes out one frame later. The first frame of the page is too short, and the position with it will be truncated when it stops near the bottom.
 */
@RunWith(AndroidJUnit4::class)
class PageScrollsDeviceTest {
    @get:Rule val compose = createComposeRule()

    private enum class Page { List, Child }

    private var page by mutableStateOf(Page.List)

    @Before fun startOnTheList() {
        page = Page.List
    }

    private fun show(scrolls: @Composable () -> PageScrolls) {
        compose.setContent { Screens(scrolls()) }
    }

    @Composable private fun Screens(scrolls: PageScrolls) {
        PlainListTheme {
            when (page) {
                Page.List -> PageScaffold("列表", onBack = {}, scrollState = scrolls.of(Page.List)) {
                    GroupCard {
                        repeat(ROWS) { i ->
                            key(i) { ListRow(null, "第 $i 行", note = "第 $i 行的说明", onClick = { page = Page.Child }) }
                        }
                    }
                    Text("列表结尾", Modifier.testTag("end"))
                }
                Page.Child -> PageScaffold("子页", onBack = { page = Page.List }) {
                    TextButton(onClick = { page = Page.List }) { Text("返回列表") }
                }
            }
        }
    }

    /** The screen ordinate of this row. The coordinate of the line that scrolls out of the screen is 0 after being cropped, so first make sure it is really on the screen, so as not to leave 0 empty on both sides. */
    private fun topOf(row: String): Float =
        compose.awaitOne(row).fetchSemanticsNode().boundsInRoot.top.also { assertTrue("$row 要在屏幕里", it > 0f) }

    private fun roundTrip(row: String) {
        val before = topOf(row)
        compose.awaitOne(row).performClick()
        compose.awaitOne("返回列表").assertIsDisplayed()
        compose.awaitOne("返回列表").performClick()
        compose.waitForIdle()
        assertEquals(before, topOf(row), 1f)
    }

    // Stopped at the bottom: The footer of the returned first frame card has not yet come out, and the position it carries is truncated by the small upper limit. You have to wait for the upper limit to grow back before putting it back.
    @Test fun aPageScrolledToTheBottomComesBackWhereItWas() {
        show { PageScrolls() }
        compose.onNodeWithTag("end").performScrollTo()
        compose.waitForIdle()
        roundTrip("第 ${ROWS - 1} 行")
    }

    @Test fun aPageScrolledToTheMiddleComesBackWhereItWas() {
        show { PageScrolls() }
        compose.awaitOne("第 ${ROWS / 2} 行").performScrollTo()
        compose.waitForIdle()
        roundTrip("第 ${ROWS / 2} 行")
    }

    // After the interface language is changed and the process is recycled, the page is rebuilt: the location is saved through PageScrolls.Saver and then reconnected. Stopped at the bottom, the reconstructed first frame is also truncated
    @Test fun positionsComeBackAfterThePageIsRebuilt() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent { Screens(rememberSaveable(saver = PageScrolls.Saver) { PageScrolls() }) }
        compose.onNodeWithTag("end").performScrollTo()
        compose.waitForIdle()
        val row = "第 ${ROWS - 1} 行"
        val before = topOf(row)

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()

        assertEquals(before, topOf(row), 1f)
    }

    private companion object {
        /** It’s long enough to scroll several screens on a mobile phone’s vertical screen. */
        const val ROWS = 30
    }
}
