# Set up second-level/third-level page subtitles to simplify - implementation plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans (inline) to implement task-by-task, TDD per task.

**Goal:** According to the confirmed high-fidelity demo (`.superpowers/sdd/settings-secondary-demo.html`), delete the subtitle of "Restatement Title/List Directory/Static Default Value" in the 6 second-level/third-level pages of the settings page, move "Current Value/Quantity/Status" to the end-of-line value, and retain "Risk Consequences/Trigger Conditions/Option Differences/System Path".

**Architecture:** All changes are made in the existing Compose component by "passing one less subtitle parameter" or "replacing the subtitle parameter to trailing RowValue", without changing any interfaces or adding new strings.

**Tech Stack:** Jetpack Compose, Kotlin, stringResource / tr Multilingual resources (`values*/strings_*.xml`).

**Spec:** `docs/design/specs/2026-11-22-settings-home-clarity-design.md` (home page design); see the demo document for secondary page visual decisions.

## Global Constraints

- The categories, icons, functions, and levels are not changed; only the subtitle and line end values ​​are changed.
- **This plan does not add any new strings** ("Shorten subtitle" and "Restore page folding" that require new copywriting are shown in Ruling at the end and will be processed separately).
- Don't commit (follow the warehouse policy: commit only when explicitly asked).
- The test runs on the physical machine `A94VUT2C28001694` (`ANDROID_SERIAL=A94VUT2C28001694`), not the simulator.

## Judgment caliber (demo confirmed)

- **Delete**: Repeat title, list details page directory, static default value.
- **Shift right**: Current value, quantity, switch/connection status.
- **Reserved**: Risk consequences, trigger conditions, option differences, and system paths.

## Task splitting

### Task 1: Mobile phone operation (`SettingsSubPages.kt` `PhoneOpsScreen`)
- Delete `settings_a11y_sub` (Accessibility Services subtitle).
- Remove `phone_repair_sub` (fix link subtitle).
- Shizuku Diagnostics `phone_shizuku_detail` Displayed only if not ready.
- System version: Normally, the end-of-line value is changed from "satisfied" to the version number (`settings_android`), and the subtitle is left blank; the `tooOld`/`focusWarning` branch does not move.
- **RESERVED**: Built-in assistants `statusLine` (dynamic diagnosis), `phone_unpair_sub` (dangerous consequences).

### Task 2: Task running (`SettingsSubPages.kt` `DuringWorkScreen`)
- Delete `settings_keep_on_sub`, `settings_mute_sub`, `settings_show_task_cost_sub`, `settings_pip_operate_sub`.
- Upper limit of number of steps / Maximum running time of scheduled tasks / Upper limit of sandbox time / Token Budget 4 current values: from subtitle → end of line `RowValue` + `RowChevron`.
- **Reserved**: autonomous mode (payment risk), pocket anti-accidental touch (trigger condition), three-level difference in operating rhythm, application setting instructions, and reasons for parallel tasks.

### Task 3: Suspension Capsule (`SettingsSubPages.kt` `CapsuleScreen`)
- Delete `capsule_idle_opacity_detail`, `capsule_card_size_detail`.
- **Reserved**: three-mode difference description and two footer risk descriptions.

### Task 4: Notification (`SettingsSubPages.kt` `NotificationsScreen`)
- Delete the main switch subtitle (`NOTIF_APP_SUBTITLE_ON/OFF`).
- Delete `settings_scheduled_quiet_detail`.
- **Reserved**: Trigger timing of three channels, NOTIF_FOOTER system path.

### Task 5: Recovery and Repair (`RecoverySection.kt` `RecoverySection`)
- Delete `rec_default_on` ("open by default"); `WORKING` (busy feedback) remains.

### Task 6: Advanced (`SettingsScreen.kt` `AdvancedSettingsContent`)
- Delete `web_search_row_sub`.
- **RESERVED**: Network proxies `proxyNote` (dynamic range description), Root `rootEntryLine` (combined state, see Ruling), `quit_row_sub` (consequences).

## Ruling (decision record, written into ledger during execution)

- **R1** Built-in helper `statusLine` Reserved: it is a dynamic diagnostic (connected/failure reason), not a static recapitulation.
- **R2** Root `rootEntryLine` Reserved: It is the combined summary of "Autostart Assistant + root Command Status", and the tail value of the stuffing line is too narrow.
- **R3** Network proxy `proxyNote` Reserved: Dynamically indicates which connections it manages and whether the browser supports it.
- **R4** 4 "shortened subtitles" (`pocket_completion_lock_summary`, `settings_self_config_sub`, `settings_self_operate_sub`, `settings_external_schedule_sub`) are temporarily suspended: new copywriting × 12 languages ​​are required, and will be done separately.
- **R5** Recovery page "Collapse 4 paragraphs of description into expandable details" is on hold: new copy is required ×12 languages ​​+ folded status, will be done separately.

## Review Focus

- When the system version line is: `tooOld` (Android 12 or below), "Not Supported" is still displayed. The "Not Supported" signal cannot be lost by deleting the subtitle.
- Shizuku Line: The diagnostic will still appear when it is not ready, and will be hidden when it is ready - it cannot be hidden across the board, resulting in silent exceptions.
- Restore page `busy` status: The "Activating..." feedback when flipping the switch cannot disappear by deleting "Open by default".
- The task runs with 4 values: after the value is moved to the right from the subtitle, it must still be able to be changed by clicking on the dialog box (retain `onClick`).
- Notification master switch: When `o.appAllowed` is false, the "Open" link must still be clickable.
