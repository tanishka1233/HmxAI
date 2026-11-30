package com.hmx.assistant.chat.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.hmx.assistant.R
import com.hmx.assistant.chat.AutoArchive
import com.hmx.assistant.ui.components.MaxDialog
import com.hmx.assistant.ui.components.RadioRow

/** Number of days for automatic archiving: turn it off, or put it into the archive if there are no new messages for a few days. It takes effect when selected, and can be restored in the archive view after archiving. */
@Composable
internal fun AutoArchiveDialog(current: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    MaxDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_auto_archive)) },
        text = {
            Column {
                Text(stringResource(R.string.settings_auto_archive_hint), Modifier.padding(bottom = 8.dp))
                AutoArchive.DAYS.forEachIndexed { index, days ->
                    RadioRow(
                        title = if (days <= 0) stringResource(R.string.state_off)
                        else pluralStringResource(R.plurals.settings_auto_archive_days, days, days),
                        selected = current == days,
                        onClick = { onPick(days) },
                        first = index == 0,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok_got_it)) } },
    )
}
