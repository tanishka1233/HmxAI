package com.hmx.assistant.settings.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import com.hmx.assistant.ui.components.MaxTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.hmx.assistant.R
import com.hmx.assistant.settings.EnvVarStore
import com.hmx.assistant.ui.components.GroupCard
import com.hmx.assistant.ui.components.ListRow
import com.hmx.assistant.ui.components.MaxDialog
import com.hmx.assistant.ui.components.PageScaffold
import com.hmx.assistant.ui.components.RowChevron
import com.hmx.assistant.ui.theme.MaxTheme

/** Settings › Environment variables: Name=value key-value pairs read by plug-in scripts (such as translate); add, delete, modify, and delete empty values. */
@Composable
fun EnvVarSettingsScreen(store: EnvVarStore, onBack: () -> Unit) {
    val vars by store.changes.collectAsState(initial = store.all())
    var adding by remember { mutableStateOf(false) }
    PageScaffold(stringResource(R.string.env_vars_title), onBack) {
        if (vars.isEmpty()) {
            Text(
                stringResource(R.string.env_vars_empty),
                Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                color = MaxTheme.colors.ink3,
            )
        } else {
            GroupCard {
                vars.entries.forEachIndexed { i, (k, v) ->
                    ListRow(null, k, v, first = i == 0) {
                        Text(
                            "✕",
                            Modifier.clickable { store.remove(k) }.padding(horizontal = 12.dp, vertical = 4.dp),
                            color = MaxTheme.colors.bad,
                        )
                    }
                }
            }
        }
        GroupCard {
            ListRow(null, stringResource(R.string.env_vars_add), first = true, onClick = { adding = true }) { RowChevron() }
        }
    }
    if (adding) {
        var name by remember { mutableStateOf("") }
        var value by remember { mutableStateOf("") }
        MaxDialog(
            onDismissRequest = { adding = false },
            title = { Text(stringResource(R.string.env_vars_add)) },
            text = {
                Column {
                    MaxTextField(
                        value = name, onValueChange = { name = it }, singleLine = true,
                        label = { Text(stringResource(R.string.env_vars_name)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    MaxTextField(
                        value = value, onValueChange = { value = it }, singleLine = true,
                        label = { Text(stringResource(R.string.env_vars_value)) },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { if (name.isNotBlank()) { store.set(name.trim(), value); adding = false } }) {
                    Text(stringResource(R.string.env_vars_add))
                }
            },
            dismissButton = { TextButton(onClick = { adding = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
