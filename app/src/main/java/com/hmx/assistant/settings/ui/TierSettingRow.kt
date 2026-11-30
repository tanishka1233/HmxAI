package com.hmx.assistant.settings.ui

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.hmx.assistant.R
import com.hmx.assistant.i18n.trPlural
import com.hmx.assistant.ui.components.ListRow
import com.hmx.assistant.ui.components.MaxDialog
import com.hmx.assistant.ui.components.RadioRow
import com.hmx.assistant.ui.components.RowChevron
import com.hmx.assistant.ui.components.RowValue
import com.hmx.assistant.ui.theme.MaxIcons

/** Only recognize settings for a few files (sandbox duration, upload volume, workspace space, etc.): one line displays the current file, click to open the radio; there is no "no limit". */
@Composable
internal fun TierSettingRow(
    @StringRes title: Int,
    @StringRes description: Int,
    tiers: List<Int>,
    @PluralsRes label: Int,
    current: Int,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var editing by remember { mutableStateOf(false) }
    ListRow(MaxIcons.Clock, stringResource(title), onClick = { editing = true }, modifier = modifier) {
        RowValue(trPlural(label, current))
        RowChevron()
    }
    if (editing) MaxDialog(
        onDismissRequest = { editing = false },
        title = { Text(stringResource(title)) },
        text = {
            Column {
                Text(stringResource(description), Modifier.padding(bottom = 8.dp))
                tiers.forEachIndexed { i, value ->
                    RadioRow(trPlural(label, value), selected = current == value, onClick = { onPick(value); editing = false }, first = i == 0)
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = { editing = false }) { Text(stringResource(R.string.cancel)) } },
    )
}
