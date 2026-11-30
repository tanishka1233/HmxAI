package com.hmx.assistant.device.ui

import android.app.KeyguardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.hmx.assistant.R
import com.hmx.assistant.core.device.CredentialKind
import com.hmx.assistant.core.device.DeviceCredential
import com.hmx.assistant.settings.DeviceAccessSettings
import com.hmx.assistant.ui.components.ButtonKind
import com.hmx.assistant.ui.components.ButtonSize
import com.hmx.assistant.ui.components.FooterNote
import com.hmx.assistant.ui.components.GroupCard
import com.hmx.assistant.ui.components.GroupLabel
import com.hmx.assistant.ui.components.ListRow
import com.hmx.assistant.ui.components.MaxButton
import com.hmx.assistant.ui.components.MaxDialog
import com.hmx.assistant.ui.components.MaxSwitch
import com.hmx.assistant.ui.components.MaxTextField
import com.hmx.assistant.ui.components.RowActions
import com.hmx.assistant.ui.components.SegmentedControl
import com.hmx.assistant.settings.ui.SettingsFocusKey
import com.hmx.assistant.ui.components.TileTone
import com.hmx.assistant.ui.components.focusHighlightTarget
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The main screen preparation settings in the computer connection page; when [localTasks] is true, it transforms into the local task switch on the "Task Run" page:
 * The group name/switch line/footnote is replaced by the local task copy, and the binding is an independent localEnabled switch; the entire section is shared by the two variants in the credential editing area.
 * New credentials will not be entered into the recoverable state, and old credentials will not be displayed; screenshots are prohibited during editing.
 */
@Composable
fun DeviceAccessSection(settings: DeviceAccessSettings, localTasks: Boolean = false) {
    val config by settings.config.collectAsState()
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf(false) }
    var kind by remember { mutableStateOf(CredentialKind.Pin) }
    var value by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val context = LocalContext.current
    fun change(action: () -> Unit, done: () -> Unit = {}) {
        if (busy) return
        busy = true
        failed = false
        scope.launch {
            try { withContext(Dispatchers.IO) { action() }; done() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { failed = true }
            finally { busy = false }
        }
    }
    fun closeEditor() { value = ""; repeat = ""; editing = false }

    GroupLabel(stringResource(if (localTasks) R.string.device_local_group else R.string.device_access_group))
    GroupCard {
        ListRow(
            if (localTasks) MaxIcons.Phone else MaxIcons.Desktop,
            stringResource(if (localTasks) R.string.device_local_title else R.string.device_access_title),
            note = stringResource(if (localTasks) R.string.device_local_sub else R.string.device_access_sub),
            first = true,
            modifier = Modifier.focusHighlightTarget(if (localTasks) SettingsFocusKey.LOCK_SCREEN_TASKS else SettingsFocusKey.REMOTE_DEVICE_ACCESS),
        ) {
            MaxSwitch(if (localTasks) config.localEnabled else config.enabled,
                { on -> change({ if (localTasks) settings.setLocalEnabled(on) else settings.setEnabled(on) }) },
                Modifier.testTag(if (localTasks) "device-access-local-enabled" else "device-access-enabled"), enabled = !busy)
        }
        val unlockEnabled = if (localTasks) config.localEnabled else config.enabled
        // Mobile phones that slide to unlock or do not have a lock screen can unlock it without credentials; the reminder will only occur if a secure lock screen (PIN, password, pattern) is set. If you can't read it, just set it.
        val deviceSecure = runCatching { context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure }.getOrNull() ?: true
        val missingRequiredCredential = unlockEnabled && deviceSecure && config.kind == null && !config.blocked
        val subtitle = when {
            config.blocked -> R.string.device_access_blocked
            config.kind == CredentialKind.Pin -> R.string.device_access_pin_saved
            config.kind == CredentialKind.Password -> R.string.device_access_password_saved
            missingRequiredCredential -> R.string.device_access_credential_required
            else -> R.string.device_access_no_credential
        }
        ListRow(
            MaxIcons.Key, stringResource(R.string.device_access_credential), stringResource(subtitle),
            tone = when {
                config.blocked -> TileTone.Bad
                missingRequiredCredential -> TileTone.Warn
                else -> TileTone.Neutral
            },
            onClick = { if (!busy) { kind = config.kind ?: CredentialKind.Pin; editing = true } },
            modifier = if (localTasks) Modifier.focusHighlightTarget(SettingsFocusKey.LOCK_SCREEN_CREDENTIAL) else Modifier,
        )
        if (config.kind != null) RowActions {
            MaxButton(stringResource(R.string.device_access_clear), { change({ settings.clearCredential() }) }, kind = ButtonKind.Tonal, size = ButtonSize.Small, enabled = !busy)
        }
    }
    FooterNote(stringResource(if (localTasks) R.string.device_local_foot else R.string.device_access_foot))
    if (failed && !editing) FooterNote(stringResource(R.string.device_access_save_failed))
    if (editing) {
        val keyboard = if (kind == CredentialKind.Pin) KeyboardType.NumberPassword else KeyboardType.Password
        val mismatch = repeat.isNotEmpty() && value != repeat
        MaxDialog(
            onDismissRequest = { if (!busy) closeEditor() },
            title = { Text(stringResource(R.string.device_access_credential)) },
            text = {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SegmentedControl(
                        listOf(stringResource(R.string.device_access_pin), stringResource(R.string.device_access_password)),
                        if (kind == CredentialKind.Pin) 0 else 1,
                        onSelect = { idx ->
                            val next = if (idx == 0) CredentialKind.Pin else CredentialKind.Password
                            if (!busy && next != kind) { kind = next; value = ""; repeat = "" }
                        },
                        Modifier.fillMaxWidth(),
                    )
                    MaxTextField(
                        value = value,
                        onValueChange = { if (!busy) value = it.take(64) },
                        modifier = Modifier.fillMaxWidth().testTag("device-access-credential"),
                        enabled = !busy,
                        label = { Text(stringResource(R.string.device_access_value)) },
                        placeholder = { Text(stringResource(R.string.device_access_value_hint)) },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
                        singleLine = true,
                    )
                    MaxTextField(
                        value = repeat,
                        onValueChange = { if (!busy) repeat = it.take(64) },
                        modifier = Modifier.fillMaxWidth().testTag("device-access-repeat"),
                        enabled = !busy,
                        label = { Text(stringResource(R.string.device_access_repeat)) },
                        placeholder = { Text(stringResource(R.string.device_access_repeat_hint)) },
                        isError = mismatch,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
                        singleLine = true,
                    )
                    Text(
                        stringResource(if (kind == CredentialKind.Pin) R.string.device_access_pin_hint else R.string.device_access_password_hint),
                        style = MaxType.Hint,
                        color = MaxTheme.colors.ink3,
                    )
                    if (failed) {
                        Text(
                            stringResource(R.string.device_access_save_failed),
                            style = MaxType.Hint,
                            color = MaxTheme.colors.bad,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val k = kind; val v = value
                        change({ settings.setCredential(k, v) }, ::closeEditor)
                    },
                    enabled = !busy && value == repeat && DeviceCredential.valid(kind, value.toCharArray()),
                ) { Text(stringResource(R.string.save), maxLines = 1) }
            },
            dismissButton = {
                TextButton(onClick = ::closeEditor, enabled = !busy) { Text(stringResource(R.string.cancel), maxLines = 1) }
            },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        )
    }
}
