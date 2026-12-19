package com.hmx.assistant.settings.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Set the upper level of the subpage: the top bar return button and the system return key share the [parent] table.
 * In the past, I wrote one set for each of the two places. When returning, the plug-in, list and workflow skipped the previous level and returned directly to the settings homepage.
 */
class SettingsNavigationTest {
    @Test
    fun subPagesReturnToThePageTheyCameFrom() {
        assertEquals(SettingsPage.Home, SettingsPage.Home.parent())

        for (page in listOf(
            SettingsPage.Advanced, SettingsPage.AppAccess, SettingsPage.SmsLogin, SettingsPage.PhoneOps,
            SettingsPage.Calls, SettingsPage.Wechat, SettingsPage.DuringWork, SettingsPage.Capsule,
            SettingsPage.Language, SettingsPage.Notifications, SettingsPage.Recommendations,
            SettingsPage.Proactive, SettingsPage.Backup, SettingsPage.Pause,
        )) assertEquals("$page 应返回设置首页", SettingsPage.Home, page.parent())

        assertEquals(SettingsPage.DuringWork, SettingsPage.AppPace.parent())
        assertEquals(SettingsPage.Recommendations, SettingsPage.Checklists.parent())
        assertEquals(SettingsPage.Recommendations, SettingsPage.Workflows.parent())

        for (page in listOf(
            SettingsPage.Sandbox, SettingsPage.OpenCode, SettingsPage.Plugins, SettingsPage.EnvVars, SettingsPage.Recovery,
            SettingsPage.ComputerAccess, SettingsPage.McpServers, SettingsPage.Root, SettingsPage.Developer,
        )) assertEquals("$page 应返回高级与其他", SettingsPage.Advanced, page.parent())

        assertEquals(SettingsPage.Recovery, SettingsPage.SelfCheck.parent())
        assertEquals(SettingsPage.Developer, SettingsPage.DeviceDirectories.parent())
        assertEquals(SettingsPage.Developer, SettingsPage.RunStats.parent())
    }

    /** Each page can follow the previous layer back to the settings homepage, without loops or getting stuck in the middle. */
    @Test
    fun everyPageReachesHomeWithoutCycles() {
        for (page in SettingsPage.entries) {
            var current = page
            val seen = mutableSetOf<SettingsPage>()
            while (current != SettingsPage.Home) {
                assertTrue("$page 的返回链有环:$seen", seen.add(current))
                current = current.parent()
            }
        }
    }
}
