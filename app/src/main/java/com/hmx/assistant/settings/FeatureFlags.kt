package com.hmx.assistant.settings

import android.content.Context
import android.content.SharedPreferences
import com.hmx.assistant.capsule.CapsuleCardScale
import com.hmx.assistant.capsule.CapsuleDock
import com.hmx.assistant.capsule.CardDocking
import com.hmx.assistant.capsule.CapsuleIdleOpacity
import com.hmx.assistant.capsule.CapsuleMode
import com.hmx.assistant.capsule.DockSide
import com.hmx.assistant.core.agent.SpeedFlags
import com.hmx.assistant.core.cap.phone.OperatingPace
import com.hmx.assistant.core.learn.knowledge.GuideCatalog
import com.hmx.assistant.chat.AutoArchive
import com.hmx.assistant.core.model.usage.ProactiveBudget
import com.hmx.assistant.core.model.usage.TokenBudgetLimits
import com.hmx.assistant.task.ParallelCapability
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import java.time.LocalTime

/** Function switch. The speed increase switch is saved in the format of [SpeedFlags.describe], which can be overridden by parameters on the evaluation runner. */
class FeatureFlags(private val prefs: SharedPreferences) {
    fun scheduledQuietHours(): ScheduledQuietHours {
        val parts = prefs.getString(SCHEDULED_QUIET_HOURS, null)?.split(',')
        if (parts?.size != 3) return ScheduledQuietHours.DEFAULT
        return runCatching {
            ScheduledQuietHours(parts[0].toBooleanStrict(), LocalTime.parse(parts[1]), LocalTime.parse(parts[2]))
        }.getOrDefault(ScheduledQuietHours.DEFAULT)
    }

    fun setScheduledQuietHours(hours: ScheduledQuietHours) {
        prefs.edit().putString(SCHEDULED_QUIET_HOURS, "${hours.enabled},${hours.start},${hours.end}").apply()
    }

    fun personalStart(): Boolean = prefs.getBoolean(PERSONAL_START, false)

    /** When the user opens App, the opening screen advertisement will be automatically clicked (App opened in the MAX task will always be clicked). On by default. */
    fun splashSkip(): Boolean = prefs.getBoolean(SPLASH_SKIP, true)

    fun setSplashSkip(on: Boolean) {
        prefs.edit().putBoolean(SPLASH_SKIP, on).apply()
    }

    fun setPersonalStart(on: Boolean) {
        prefs.edit().putBoolean(PERSONAL_START, on).apply()
    }

    /** Do the default upgrades that have not been done yet (see [SPEED_UPGRADES]) once each; after the upgrade, the user manually turns it off and it remains off. */
    fun speedFlags(): SpeedFlags {
        val flags = prefs.getString(SPEED_FLAGS, null)?.let { runCatching { SpeedFlags.parse(it) }.getOrNull() } ?: SpeedFlags.OFF
        val pending = SPEED_UPGRADES.filter { (key, _) -> !prefs.getBoolean(key, false) }
        if (pending.isEmpty()) return flags
        val upgraded = pending.fold(flags) { f, (_, upgrade) -> upgrade(f) }
        setSpeed(upgraded)
        return upgraded
    }

    fun setSpeed(flags: SpeedFlags) {
        val edit = prefs.edit().putString(SPEED_FLAGS, flags.describe())
        SPEED_UPGRADES.forEach { (key, _) -> edit.putBoolean(key, true) }
        edit.commit()
    }

    /** A maximum of several tasks can operate the phone simultaneously (mobile phone seats, user settings, 1–3); the actual number of seats depends on the device, see ParallelCapability. */
    fun parallelMax(): Int = prefs.getInt(PARALLEL_MAX, ParallelCapability.DEFAULT_MAX)

    fun setParallelMax(max: Int) {
        prefs.edit().putInt(PARALLEL_MAX, max).commit()
    }

    /** The maximum number of steps for each task; null means no limit. There is no limit by default and will take effect from the next task. */
    fun taskStepLimit(): Int? = prefs.getInt(TASK_STEP_LIMIT, 0).takeIf { it in 1..MAX_TASK_STEP_LIMIT }

    fun setTaskStepLimit(limit: Int?) {
        prefs.edit().putInt(TASK_STEP_LIMIT, (limit ?: 0).coerceIn(0, MAX_TASK_STEP_LIMIT)).commit()
    }

    /**
     * The maximum number of minutes a scheduled task can run at a time (no one is present, and no one stops if it gets stuck); null means no limit. There is no limit by default. Like the upper limit of steps, it will take effect from the next trigger.
     * Only the files in [TRIGGER_RUN_MINUTES] are recognized. If other values ​​are saved, there is no limit.
     */
    fun triggerRunMinutes(): Int? = prefs.getInt(TRIGGER_RUN_LIMIT, 0).takeIf { it in TRIGGER_RUN_MINUTES }

    fun setTriggerRunMinutes(minutes: Int?) {
        prefs.edit().putInt(TRIGGER_RUN_LIMIT, minutes?.takeIf { it in TRIGGER_RUN_MINUTES } ?: 0).commit()
    }

    /**
     * The maximum number of minutes the sandbox command can run in a task (it is easy to exceed the limit for tasks such as installing dependencies and compiling); only recognize the files in [SANDBOX_BUDGET_MINUTES],
     * If no other value is set or saved, the default value (consistent with [SANDBOX_BUDGET_MS] will be used and will take effect from the next task.
     */
    fun sandboxBudgetMinutes(): Int =
        prefs.getInt(SANDBOX_BUDGET_LIMIT, 0).takeIf { it in SANDBOX_BUDGET_MINUTES } ?: DEFAULT_SANDBOX_BUDGET_MINUTES

    fun setSandboxBudgetMinutes(minutes: Int) {
        prefs.edit().putInt(SANDBOX_BUDGET_LIMIT, minutes.takeIf { it in SANDBOX_BUDGET_MINUTES } ?: 0).commit()
    }

    /**
     * The maximum size of a single uploaded file (chat attachments, WeChat pictures, files sent with computer tasks) is MB; only the files in [ATTACHMENT_FILE_LIMIT_MB] are recognized.
     * If no other value is set or saved, it will be calculated as the default (consistent with Attachments.MAX_BYTES), and the next import will take effect after the change is made.
     */
    fun attachmentMaxMb(): Int =
        prefs.getInt(ATTACHMENT_FILE_LIMIT, 0).takeIf { it in ATTACHMENT_FILE_LIMIT_MB } ?: DEFAULT_ATTACHMENT_FILE_LIMIT_MB

    fun attachmentMaxBytes(): Long = attachmentMaxMb().toLong() shl 20

    fun setAttachmentMaxMb(mb: Int) {
        prefs.edit().putInt(ATTACHMENT_FILE_LIMIT, mb.takeIf { it in ATTACHMENT_FILE_LIMIT_MB } ?: 0).commit()
    }

    /**
     * The maximum number of files in GB that a workspace (dialog sandbox directory) occupies; only the files in [WORKSPACE_LIMIT_GB] are recognized.
     * If no other value is set or saved, the default value (consistent with Attachments.WORKSPACE_MAX will be used).
     */
    fun workspaceMaxGb(): Int =
        prefs.getInt(WORKSPACE_LIMIT, 0).takeIf { it in WORKSPACE_LIMIT_GB } ?: DEFAULT_WORKSPACE_LIMIT_GB

    fun workspaceMaxBytes(): Long = workspaceMaxGb().toLong() shl 30

    /** Chat attachments and device files are imported into the same volume file, and each time they are retrieved, they are the current settings. */
    fun attachmentLimits() = com.hmx.assistant.cap.sandbox.AttachmentLimits(attachmentMaxBytes(), workspaceMaxBytes())

    fun setWorkspaceMaxGb(gb: Int) {
        prefs.edit().putInt(WORKSPACE_LIMIT, gb.takeIf { it in WORKSPACE_LIMIT_GB } ?: 0).commit()
    }

    /** Each task allows a total of Token reported input plus output; null means no limit and will take effect from the next task. */
    fun taskTokenBudget(): Long? = prefs.getLong(TASK_TOKEN_BUDGET, 0L).takeIf(TokenBudgetLimits::valid)

    fun setTaskTokenBudget(limit: Long?) {
        prefs.edit().putLong(TASK_TOKEN_BUDGET, limit?.takeIf(TokenBudgetLimits::valid) ?: 0L).commit()
    }

    /** The active ability allows reported Token every day (local calendar day, total of all service providers); if it is not set or is illegal, the default value is used, and there is no "no limit". */
    fun proactiveDailyTokenBudget(): Long =
        ProactiveBudget.limitOf(prefs.getLong(PROACTIVE_DAILY_TOKEN_BUDGET, 0L))

    /** Values ​​that are not within the range of [TokenBudgetLimits] (including null) are stored as "not set" and are read as the default value. */
    fun setProactiveDailyTokenBudget(limit: Long?) {
        prefs.edit().putLong(PROACTIVE_DAILY_TOKEN_BUDGET, limit?.takeIf(TokenBudgetLimits::valid) ?: 0L).commit()
    }

    /** The screen stays on while working; it is on by default and can be turned off by the user. */
    fun keepScreenOn(): Boolean = prefs.getBoolean(KEEP_SCREEN_ON, true)

    fun setKeepScreenOn(on: Boolean) {
        prefs.edit().putBoolean(KEEP_SCREEN_ON, on).commit()
    }

    /** Hide this activity in Recents; changing it is synchronized with the system by RecentsExclusion. */
    fun excludeFromRecents(): Boolean = prefs.getBoolean(EXCLUDE_FROM_RECENTS, false)

    fun setExcludeFromRecents(on: Boolean): Boolean = prefs.edit().putBoolean(EXCLUDE_FROM_RECENTS, on).commit()

    fun showTaskCost(): Boolean = prefs.getBoolean(SHOW_TASK_COST, false)

    fun setShowTaskCost(on: Boolean) {
        prefs.edit().putBoolean(SHOW_TASK_COST, on).apply()
    }

    /** Mute the operated App when working; it is enabled by default and can be turned off by the user. */
    fun muteTarget(): Boolean = prefs.getBoolean(MUTE_TARGET, true)

    fun setMuteTarget(on: Boolean) {
        prefs.edit().putBoolean(MUTE_TARGET, on).commit()
    }

    /** The rhythm of operation in App: fast, standard (default), human-like (see [OperatingPace]). */
    fun operatingPace(): OperatingPace = OperatingPace.parse(prefs.getString(OPERATING_PACE, null)) ?: OperatingPace.DEFAULT

    fun setOperatingPace(pace: OperatingPace) {
        prefs.edit().putString(OPERATING_PACE, pace.name).commit()
    }

    /**
     * Cover according to the application's operating rhythm (package name → gear). Before the list is initialized, first preset the App of the built-in App knowledge mark careful to "like a person"
     * (See [GuideCatalog.carefulApps]); Afterwards, only this list will be looked at when running, and pace of App knowledge will no longer participate.
     * If the parsing fails, it will be treated as not initialized (reset for next reading).
     */
    fun appPaceOverrides(): Map<String, OperatingPace> {
        val stored = prefs.getString(APP_PACE_OVERRIDES, null)
        if (stored != null) {
            val parsed = runCatching { parseAppPaceOverrides(stored) }.getOrNull()
            if (parsed != null) return parsed
        }
        val seeded = GuideCatalog.loadBundled().carefulApps().associateWith { OperatingPace.HUMAN }
        setAppPaceOverrides(seeded)
        return seeded
    }

    /** The entire table is written back (called after adding, deleting, or modifying the settings page); empty tables are also written to the disk (the user deletes them all = it is clear that they will no longer be distinguished by application, and do not preset again). */
    fun setAppPaceOverrides(overrides: Map<String, OperatingPace>) {
        val json = overrides.toSortedMap().entries.joinToString(prefix = "{", postfix = "}") { (pkg, pace) ->
            "\"${pkg.replace("\\", "\\\\").replace("\"", "\\\"")}\":\"${pace.name}\""
        }
        prefs.edit().putString(APP_PACE_OVERRIDES, json).commit()
    }

    private fun parseAppPaceOverrides(json: String): Map<String, OperatingPace> =
        kotlinx.serialization.json.Json.parseToJsonElement(json).let { o ->
            buildMap {
                for ((k, v) in (o as kotlinx.serialization.json.JsonObject)) {
                    OperatingPace.parse((v as kotlinx.serialization.json.JsonPrimitive).content)?.let { pace -> put(k, pace) }
                }
            }
        }

    /** Interface color matching: follow the system, always light color, always dark color (see [ThemeMode]). The interface will be changed on the spot following [themeModeChanges] without rebuilding. */
    fun themeMode(): ThemeMode = ThemeMode.parse(prefs.getString(THEME_MODE, null))

    /** The current value of the appearance will be sent again every time it is changed (the changes on the settings page and the changes in the task are the same). */
    fun themeModeChanges(): Flow<ThemeMode> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == THEME_MODE) trySend(themeMode())
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        send(themeMode())
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.distinctUntilChanged()

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString(THEME_MODE, mode.name).commit()
    }

    /** Accent color (see [ThemeAccent]), default blue. Just like the appearance, follow [themeAccentChanges] and replace it on the spot without rebuilding. */
    fun themeAccent(): ThemeAccent = ThemeAccent.parse(prefs.getString(THEME_ACCENT, null))

    /** The current value of the accent color, and will be sent again each time it is changed. */
    fun themeAccentChanges(): Flow<ThemeAccent> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == THEME_ACCENT) trySend(themeAccent())
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        send(themeAccent())
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.distinctUntilChanged()

    fun setThemeAccent(accent: ThemeAccent) {
        prefs.edit().putString(THEME_ACCENT, accent.name).commit()
    }

    /** How to display the background image (see [SkinSpec]); when the stored value exceeds the range, pull it back into the range. Follow [skinChanges] and replace it on the spot without rebuilding. */
    fun skin(): SkinSpec = SkinSpec(
        version = prefs.getLong(SKIN_VERSION, 0L),
        scrim = prefs.getInt(SKIN_SCRIM, SkinSpec.DEFAULT_SCRIM).coerceIn(SkinSpec.MIN_SCRIM, SkinSpec.MAX_SCRIM),
        blur = SkinBlur.parse(prefs.getString(SKIN_BLUR, null)),
        focus = prefs.getFloat(SKIN_FOCUS, 0f).coerceIn(-1f, 1f),
        accentFromImage = prefs.getBoolean(SKIN_ACCENT_FOLLOW, true),
        hue = if (prefs.contains(SKIN_HUE)) prefs.getFloat(SKIN_HUE, 0f) else null,
    )

    fun skinChanges(): Flow<SkinSpec> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key in SKIN_KEYS) trySend(skin())
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        send(skin())
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.distinctUntilChanged()

    fun setSkin(spec: SkinSpec) {
        prefs.edit()
            .putLong(SKIN_VERSION, spec.version)
            .putInt(SKIN_SCRIM, spec.scrim.coerceIn(SkinSpec.MIN_SCRIM, SkinSpec.MAX_SCRIM))
            .putString(SKIN_BLUR, spec.blur.name)
            .putFloat(SKIN_FOCUS, spec.focus.coerceIn(-1f, 1f))
            .putBoolean(SKIN_ACCENT_FOLLOW, spec.accentFromImage)
            .also { e -> if (spec.hue == null) e.remove(SKIN_HUE) else e.putFloat(SKIN_HUE, spec.hue) }
            .commit()
    }

    /**
     * Allow MAX to change their own settings (see core's SelfConfig): Models and Key, and deleting data are not allowed.
     * It is off by default; when it is on, there are only two tools settings_list and settings_set in the task.
     */
    fun selfConfig(): Boolean = prefs.getBoolean(SELF_CONFIG, false)

    fun setSelfConfig(on: Boolean) {
        prefs.edit().putBoolean(SELF_CONFIG, on).commit()
    }

    /**
     * Allow MAX to operate its own interface (see core's SelfPort): open the page of MAX, open the workspace file with the viewer in App,
     * Send notifications, write to the clipboard. The default is off; the model cannot change this switch.
     */
    fun selfOperate(): Boolean = prefs.getBoolean(SELF_OPERATE, false)

    fun setSelfOperate(on: Boolean) {
        prefs.edit().putBoolean(SELF_OPERATE, on).commit()
    }

    /**
     * Allow users to directly operate (click/swipe/return) on the virtual screen window in the conversation without having to move the entire App to the home screen.
     * Off by default: When the small window is open and you click on it when you expand it, the picture will actually be injected into the virtual screen. If you slide your hand, you may click on the running task AI incorrectly.
     */
    fun pipOperate(): Boolean = prefs.getBoolean(PIP_OPERATE, false)

    fun setPipOperate(on: Boolean) {
        prefs.edit().putBoolean(PIP_OPERATE, on).commit()
    }

    /**
     * Allow external scripts to create scheduled tasks via broadcast (com.hmx.assistant.SCHEDULE); off by default.
     * When it is turned on, the flow is still limited (a few messages per minute) and the source is marked as "external script", so that the incident can be traced back.
     */
    fun externalSchedule(): Boolean = prefs.getBoolean(EXTERNAL_SCHEDULE, false)

    fun setExternalSchedule(on: Boolean) {
        prefs.edit().putBoolean(EXTERNAL_SCHEDULE, on).commit()
    }

    /** Importing device files is an experimental feature and is turned off by default. It will take effect in the next task. */
    fun deviceFiles(): Boolean = prefs.getBoolean(DEVICE_FILES, false)

    fun setDeviceFiles(on: Boolean) {
        prefs.edit().putBoolean(DEVICE_FILES, on).commit()
    }

    /** Auto-archiving: how long it takes for conversations without new messages to be automatically archived; 0 means off (default). */
    fun autoArchiveDays(): Int = prefs.getInt(AUTO_ARCHIVE_DAYS, 0).takeIf { it in AutoArchive.DAYS } ?: 0

    fun setAutoArchiveDays(days: Int) {
        prefs.edit().putInt(AUTO_ARCHIVE_DAYS, days.takeIf { it in AutoArchive.DAYS } ?: 0).commit()
    }

    /** Active ability (see [com.hmx.assistant.proactive.ProactiveRuntime]): Read notifications for the selected App; default off. */
    fun proactive(): Boolean = prefs.getBoolean(PROACTIVE, false)

    fun setProactive(on: Boolean) {
        prefs.edit().putBoolean(PROACTIVE, on).commit()
    }

    /** The current value of the active ability switch will be sent again every time it is changed (the capsule will only take the number of "remindable" items based on this, and the active ability will not be built when it is turned off). */
    fun proactiveChanges(): Flow<Boolean> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == PROACTIVE) trySend(proactive())
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        send(proactive())
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.distinctUntilChanged()

    /** Personality: On by default. The switch is left on, and can be turned off entirely when a problem occurs (after turning it off, the interface will not display the entrance, and the task will not read the binding on the dialogue). */
    fun persona(): Boolean = prefs.getBoolean(PERSONA, true)

    fun setPersona(on: Boolean) {
        prefs.edit().putBoolean(PERSONA, on).commit()
    }

    /**
     * Hands-free wake word ("Hey MAX"): off by default. When off, no microphone service ever runs;
     * when on, the device-local keyword spotter listens only for the wake phrase and discards
     * everything else (nothing is recorded, saved or sent before the phrase is heard).
     */
    fun handsFreeWake(): Boolean = prefs.getBoolean(HANDS_FREE_WAKE, false)

    fun setHandsFreeWake(on: Boolean) {
        prefs.edit().putBoolean(HANDS_FREE_WAKE, on).commit()
    }

    fun handsFreeWakeChanges(): Flow<Boolean> = booleanChanges(HANDS_FREE_WAKE, ::handsFreeWake)
    /** Suspended capsule: off, displayed when there is a task (default), always displayed. */
    fun capsuleMode(): CapsuleMode = CapsuleMode.parse(prefs.getString(CAPSULE_MODE, null))

    fun setCapsuleMode(mode: CapsuleMode) {
        val previous = capsuleMode()
        val edit = prefs.edit().putString(CAPSULE_MODE, mode.name)
        val resume = if (mode != CapsuleMode.Off) mode else previous
        if (resume != CapsuleMode.Off) edit.putString(CAPSULE_RESUME_MODE, resume.name)
        edit.commit()
    }

    /** Quick Settings restores the user's previous non-off mode. */
    fun toggleCapsule() {
        val saved = CapsuleMode.parse(prefs.getString(CAPSULE_RESUME_MODE, null))
        setCapsuleMode(if (capsuleMode() == CapsuleMode.Off) saved.takeIf { it != CapsuleMode.Off } ?: CapsuleMode.Always else CapsuleMode.Off)
    }

    fun capsuleHideAtEdge(): Boolean = prefs.getBoolean(CAPSULE_HIDE_AT_EDGE, false)
    fun setCapsuleHideAtEdge(on: Boolean) { prefs.edit().putBoolean(CAPSULE_HIDE_AT_EDGE, on).commit() }
    fun capsuleHideAtEdgeChanges(): Flow<Boolean> = booleanChanges(CAPSULE_HIDE_AT_EDGE, ::capsuleHideAtEdge)

    fun capsuleHideFullscreen(): Boolean = prefs.getBoolean(CAPSULE_HIDE_FULLSCREEN, false)
    fun setCapsuleHideFullscreen(on: Boolean) { prefs.edit().putBoolean(CAPSULE_HIDE_FULLSCREEN, on).commit() }
    fun capsuleHideFullscreenChanges(): Flow<Boolean> = booleanChanges(CAPSULE_HIDE_FULLSCREEN, ::capsuleHideFullscreen)

    private fun booleanChanges(prefKey: String, value: () -> Boolean): Flow<Boolean> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, changedKey ->
            if (changedKey == null || changedKey == prefKey) trySend(value())
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        send(value())
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.distinctUntilChanged()

    /** The current value of the capsule switch, which will be sent again every time it is changed. */
    fun capsuleModeChanges(): Flow<CapsuleMode> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            // When clearing all settings key becomes null
            if (key == null || key == CAPSULE_MODE) trySend(capsuleMode())
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        send(capsuleMode())
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.distinctUntilChanged()

    /** The opacity of the capsule after resting; only 20/40/70/100 is recognized, and the default is 40. */
    fun capsuleIdleOpacity(): CapsuleIdleOpacity = CapsuleIdleOpacity.parse(prefs.getInt(CAPSULE_IDLE_OPACITY, CapsuleIdleOpacity.DEFAULT.percent))

    fun setCapsuleIdleOpacity(opacity: CapsuleIdleOpacity) {
        prefs.edit().putInt(CAPSULE_IDLE_OPACITY, opacity.percent).commit()
    }

    fun capsuleIdleOpacityChanges(): Flow<CapsuleIdleOpacity> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == CAPSULE_IDLE_OPACITY) trySend(capsuleIdleOpacity())
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        send(capsuleIdleOpacity())
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.distinctUntilChanged()

    /** The overall zoom level of the expanded capsule card; only 85/100/115/130 is recognized, and the default is 100 (standard). */
    fun capsuleCardScale(): CapsuleCardScale = CapsuleCardScale.parse(prefs.getInt(CAPSULE_CARD_SCALE, CapsuleCardScale.DEFAULT.percent))

    fun setCapsuleCardScale(scale: CapsuleCardScale) {
        prefs.edit().putInt(CAPSULE_CARD_SCALE, scale.percent).commit()
    }

    fun capsuleCardScaleChanges(): Flow<CapsuleCardScale> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == CAPSULE_CARD_SCALE) trySend(capsuleCardScale())
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        send(capsuleCardScale())
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.distinctUntilChanged()

    /**
     * The user clicks "Complete Exit" until the next time the MAX interface is opened ([com.hmx.assistant.MaxQuit]).
     * During this period, the process may be restarted by the accessibility service: the capsule is not drawn, the background service is not started, and automatic recovery is not performed until the user opens App.
     */
    fun quitRequested(): Boolean = prefs.getBoolean(QUIT_REQUESTED, false)

    fun setQuitRequested(on: Boolean) {
        prefs.edit().putBoolean(QUIT_REQUESTED, on).commit()
    }

    /** The current value of the exit flag, which will be sent again every time it is changed. */
    fun quitChanges(): Flow<Boolean> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == QUIT_REQUESTED) trySend(quitRequested())
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        send(quitRequested())
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.distinctUntilChanged()

    /** Where should the capsule stop: left or right, height as a proportion of the swingable range; when it is not being dragged, it is in the upper right corner. */
    fun capsuleDock(): CapsuleDock = CapsuleDock(
        if (prefs.getString(CAPSULE_SIDE, null) == DockSide.Left.name) DockSide.Left else DockSide.Right,
        prefs.getFloat(CAPSULE_HEIGHT, 0f).coerceIn(0f, 1f),
    )

    fun setCapsuleDock(dock: CapsuleDock) {
        prefs.edit().putString(CAPSULE_SIDE, dock.side.name).putFloat(CAPSULE_HEIGHT, dock.fraction).apply()
    }

    /**
     * Where the expanded card stops: the proportion of the upper part in the range that can be placed (see [com.hmx.assistant.capsule.CardDocking.release]); if you don’t remember, the highest card is in the center.
     * In the past, the ratio of notes on a card with a fixed height was exactly the ratio above it, so it was read as usual.
     */
    fun capsuleCardFraction(): Float = prefs.getFloat(CAPSULE_CARD_HEIGHT, CardDocking.DEFAULT_FRACTION).coerceIn(0f, 1f)

    fun setCapsuleCardFraction(fraction: Float) {
        prefs.edit().putFloat(CAPSULE_CARD_HEIGHT, fraction.coerceIn(0f, 1f)).apply()
    }

    companion object {
        const val PREFS = "feature_flags"
        private const val SCHEDULED_QUIET_HOURS = "scheduled_quiet_hours"
        /** The maximum value that can be set for the upper limit of steps for each task; 0/null means no limit. */
        const val MAX_TASK_STEP_LIMIT = 500
        /** The maximum running time of the scheduled task can be selected in several levels (minutes). */
        val TRIGGER_RUN_MINUTES = listOf(15, 30, 60, 120)
        /** The cumulative duration of each task's sandbox command is selectable in several minutes (minutes). */
        val SANDBOX_BUDGET_MINUTES = listOf(30, 60, 120, 240)
        /** When the cumulative duration of each task's sandbox command is not set (or a value outside the gear is saved), this calculation is used, which is consistent with [SANDBOX_BUDGET_MS] of core. */
        val DEFAULT_SANDBOX_BUDGET_MINUTES = (com.hmx.assistant.core.cap.sandbox.SANDBOX_BUDGET_MS / 60_000L).toInt()
        /** Several optional files for the size of a single uploaded file (MB). */
        val ATTACHMENT_FILE_LIMIT_MB = listOf(200, 512, 1024, 2048)
        /** When the upper limit of a single file is not set (or a value outside the range is saved), this calculation is used, which is consistent with Attachments.MAX_BYTES. */
        val DEFAULT_ATTACHMENT_FILE_LIMIT_MB = (com.hmx.assistant.cap.sandbox.Attachments.MAX_BYTES shr 20).toInt()
        /** Several options for a single workspace space (GB). */
        val WORKSPACE_LIMIT_GB = listOf(4, 8, 16, 32)
        /** When the upper limit of the working area is not set (or a value outside the range is saved), this calculation is used, which is consistent with Attachments.WORKSPACE_MAX. */
        val DEFAULT_WORKSPACE_LIMIT_GB = (com.hmx.assistant.cap.sandbox.Attachments.WORKSPACE_MAX shr 30).toInt()
        private const val SPEED_FLAGS = "speed_flags"
        /**
         * To upgrade the default value of the speed-up switch, do it once each in sequence (key to note whether you have done it): v2 Turn on hierarchical screen reading, continuous operation, and picture viewing on demand;
         * v3 Turn on experience replay (you can only remember the route after learning to change the ending judgment); v4 Turn on the division of labor between large and small models (it will idle when you don’t have a lightweight model, and you will save money if you have it);
         * v5 Open the interface elements and press them into tables (repeat fields are pressed into columns on the first screen, save token).
         */
        private val SPEED_UPGRADES: List<Pair<String, (SpeedFlags) -> SpeedFlags>> = listOf(
            "speed_defaults_applied_v2" to { f -> f.copy(inlineScreen = true, batchSteps = true, adaptiveVision = true) },
            "speed_defaults_applied_v3" to { f -> f.copy(replay = true) },
            "speed_defaults_applied_v4" to { f -> f.copy(lightSteps = true) },
            "speed_defaults_applied_v5" to { f -> f.copy(tablesAtBirth = true) },
        )
        private const val PARALLEL_MAX = "parallel_max"
        private const val TASK_STEP_LIMIT = "task_step_limit"
        private const val TRIGGER_RUN_LIMIT = "trigger_run_limit_minutes"
        private const val SANDBOX_BUDGET_LIMIT = "sandbox_budget_limit_minutes"
        private const val ATTACHMENT_FILE_LIMIT = "attachment_file_limit_mb"
        private const val WORKSPACE_LIMIT = "workspace_limit_gb"
        private const val TASK_TOKEN_BUDGET = "task_token_budget"
        private const val PROACTIVE_DAILY_TOKEN_BUDGET = "proactive_daily_token_budget"
        private const val KEEP_SCREEN_ON = "keep_screen_on"
        private const val EXCLUDE_FROM_RECENTS = "exclude_from_recents"
        private const val SHOW_TASK_COST = "show_task_cost"
        private const val MUTE_TARGET = "mute_target"
        private const val OPERATING_PACE = "operating_pace"
        private const val APP_PACE_OVERRIDES = "app_pace_overrides"
        private const val AUTO_ARCHIVE_DAYS = "auto_archive_days"
        private const val SELF_CONFIG = "self_config"
        private const val SELF_OPERATE = "self_operate"
        private const val DEVICE_FILES = "device_files"
        private const val PIP_OPERATE = "pip_operate"
        private const val EXTERNAL_SCHEDULE = "external_schedule"
        private const val PROACTIVE = "proactive"
        private const val HANDS_FREE_WAKE = "hands_free_wake"
        private const val PERSONA = "persona"
        private const val THEME_MODE = "theme_mode"
        private const val PERSONAL_START = "personal_start"
        private const val SPLASH_SKIP = "splash_skip"
        private const val THEME_ACCENT = "theme_accent"
        private const val SKIN_VERSION = "skin_version"
        private const val SKIN_SCRIM = "skin_scrim"
        private const val SKIN_BLUR = "skin_blur"
        private const val SKIN_FOCUS = "skin_focus"
        private const val SKIN_ACCENT_FOLLOW = "skin_accent_follow"
        private const val SKIN_HUE = "skin_hue"
        private val SKIN_KEYS = setOf(SKIN_VERSION, SKIN_SCRIM, SKIN_BLUR, SKIN_FOCUS, SKIN_ACCENT_FOLLOW, SKIN_HUE)
        private const val CAPSULE_MODE = "capsule_mode"
        private const val CAPSULE_RESUME_MODE = "capsule_resume_mode"
        private const val CAPSULE_HIDE_AT_EDGE = "capsule_hide_at_edge"
        private const val CAPSULE_HIDE_FULLSCREEN = "capsule_hide_fullscreen"
        private const val CAPSULE_IDLE_OPACITY = "capsule_idle_opacity"
        private const val CAPSULE_CARD_SCALE = "capsule_card_scale"
        private const val QUIT_REQUESTED = "quit_requested"
        private const val CAPSULE_SIDE = "capsule_side"
        private const val CAPSULE_HEIGHT = "capsule_height"
        private const val CAPSULE_CARD_HEIGHT = "capsule_card_height"

        fun get(context: Context) = FeatureFlags(context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE))
    }
}
