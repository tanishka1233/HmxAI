package com.hmx.assistant.settings.ui

/** The subpages that can be entered in the settings; [Home] is the home page of the settings, [Advanced] centrally places connection, maintenance and engineering capabilities. */
internal enum class SettingsPage { Home, Advanced, AppAccess, SmsLogin, PhoneOps, Calls, Wechat, DuringWork, AppPace, Capsule, Language, Notifications, Recommendations, Checklists, Workflows, Sandbox, OpenCode, Plugins, EnvVars, Recovery, SelfCheck, ComputerAccess, McpServers, Root, Developer, DeviceDirectories, RunStats, Proactive, Backup, Pause }

/**
 * One level above the subpage. The return button on the top bar and the system return key all follow this table. Don’t write them down again on each sub-page——
 * If you write one set in each place, it will be missed. When you return, you will jump directly to the settings home page. [Home] If there is no previous level, return to itself.
 */
internal fun SettingsPage.parent(): SettingsPage = when (this) {
    SettingsPage.Home -> SettingsPage.Home
    SettingsPage.Advanced, SettingsPage.AppAccess, SettingsPage.SmsLogin, SettingsPage.PhoneOps,
    SettingsPage.Calls, SettingsPage.Wechat, SettingsPage.DuringWork, SettingsPage.Capsule,
    SettingsPage.Language, SettingsPage.Notifications, SettingsPage.Recommendations,
    SettingsPage.Proactive, SettingsPage.Backup, SettingsPage.Pause -> SettingsPage.Home
    SettingsPage.AppPace -> SettingsPage.DuringWork
    SettingsPage.Checklists, SettingsPage.Workflows -> SettingsPage.Recommendations
    SettingsPage.Sandbox, SettingsPage.OpenCode, SettingsPage.Plugins, SettingsPage.EnvVars, SettingsPage.Recovery,
    SettingsPage.ComputerAccess, SettingsPage.McpServers, SettingsPage.Root, SettingsPage.Developer -> SettingsPage.Advanced
    SettingsPage.SelfCheck -> SettingsPage.Recovery
    SettingsPage.DeviceDirectories, SettingsPage.RunStats -> SettingsPage.Developer
}
