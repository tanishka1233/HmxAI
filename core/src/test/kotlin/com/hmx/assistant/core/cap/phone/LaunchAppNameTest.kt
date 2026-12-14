package com.hmx.assistant.core.cap.phone

import com.hmx.assistant.core.assembly.toolDispatcher
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.screen.uistate.ActionResult
import com.hmx.assistant.core.screen.uistate.ScreenPort
import com.hmx.assistant.core.tool.FakeScreen
import com.hmx.assistant.core.tool.ToolExecution
import com.hmx.assistant.core.tool.execute
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Opening an app by the name the user said: one installed label must fit, or nothing is opened. */
class LaunchAppNameTest {
    private class AppsScreen(private val apps: List<Pair<String, String>>) : ScreenPort by FakeScreen() {
        val opened = mutableListOf<String>()
        override suspend fun listApps() = apps
        override suspend fun openApp(packageName: String, cold: Boolean): ActionResult {
            opened += packageName
            return ActionResult.Ok()
        }
    }

    private val apps = listOf(
        "com.instagram.android" to "Instagram",
        "com.amazon.mShop.android.shopping" to "Amazon",
        "com.amazon.business" to "Amazon Business",
        "com.android.phone" to "Phone",
        "com.phonepe.app" to "PhonePe",
    )

    private suspend fun launch(screen: ScreenPort, args: String) =
        toolDispatcher(screen).execute(Part.ToolCall("l", "phone_launch_app", args))

    private fun error(r: ToolExecution) = r.content["error"]?.jsonPrimitive?.content
    private fun message(r: ToolExecution) = r.content["message"]?.jsonPrimitive?.content.orEmpty()

    @Test fun theNameOpensTheInstalledAppTheUserMeant() = runTest {
        val screen = AppsScreen(apps)
        val r = launch(screen, """{"name":"Instagram"}""")
        assertEquals("true", r.content["ok"]?.jsonPrimitive?.content)
        assertEquals(listOf("com.instagram.android"), screen.opened)
        val resolved = r.content["resolved"] as JsonObject
        assertEquals("Instagram", resolved["label"]?.jsonPrimitive?.content)
        assertEquals("com.instagram.android", resolved["package"]?.jsonPrimitive?.content)
        assertNull(resolved["approximate"])
    }

    @Test fun aPartialNameOpensNothingAndNamesTheWholeLabel() = runTest {
        val screen = AppsScreen(apps)
        val r = launch(screen, """{"name":"insta"}""")
        assertEquals(LaunchApp.APP_NAME_NOT_FOUND, error(r))
        assertTrue(message(r), "Instagram" in message(r) && "com.instagram.android" in message(r))
        assertTrue(screen.opened.isEmpty())
    }

    @Test fun twoAppsWithTheSameLabelOpenNothingAndListThePackages() = runTest {
        val screen = AppsScreen(listOf("com.a" to "Photos", "com.b" to "Photos"))
        val r = launch(screen, """{"name":"Photos"}""")
        assertEquals(LaunchApp.APP_AMBIGUOUS, error(r))
        assertTrue(message(r), "com.a" in message(r) && "com.b" in message(r))
        assertTrue(screen.opened.isEmpty())
    }

    @Test fun anUnknownNameOpensNothingAndSuggestsInstalledNames() = runTest {
        val screen = AppsScreen(apps)
        val r = launch(screen, """{"name":"Amazon shopping"}""")
        assertEquals(LaunchApp.APP_NAME_NOT_FOUND, error(r))
        assertTrue(message(r), "com.amazon.mShop.android.shopping" in message(r))
        assertTrue(screen.opened.isEmpty())
    }

    @Test fun aNameAndPackageThatDisagreeAreRejected() = runTest {
        val screen = AppsScreen(apps)
        val r = launch(screen, """{"name":"Instagram","package":"com.android.phone"}""")
        assertEquals("invalid_arguments", error(r))
        assertTrue(screen.opened.isEmpty())
    }

    @Test fun aNameAndTheSamePackageAgreeAndOpenIt() = runTest {
        val screen = AppsScreen(apps)
        val r = launch(screen, """{"name":"Instagram","package":"com.instagram.android"}""")
        assertEquals("true", r.content["ok"]?.jsonPrimitive?.content)
        assertEquals(listOf("com.instagram.android"), screen.opened)
    }

    @Test fun neitherNameNorPackageIsAnArgumentError() = runTest {
        val screen = AppsScreen(apps)
        val r = launch(screen, """{"cold":true}""")
        assertEquals("invalid_arguments", error(r))
        assertTrue(screen.opened.isEmpty())
    }

    @Test fun aPackageAloneStillWorksAndWins() = runTest {
        val screen = AppsScreen(apps)
        launch(screen, """{"package":"com.phonepe.app"}""")
        assertEquals(listOf("com.phonepe.app"), screen.opened)
    }
}
