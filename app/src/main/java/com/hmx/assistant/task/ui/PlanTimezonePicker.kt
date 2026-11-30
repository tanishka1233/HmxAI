package com.hmx.assistant.task.ui

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import android.icu.text.TimeZoneNames
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.hmx.assistant.R
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.i18n.uiLocale
import com.hmx.assistant.ui.components.EmptyNote
import com.hmx.assistant.ui.components.ListRow
import com.hmx.assistant.ui.components.MaxDialog
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Time zone selection: Display the city and time zone name according to the interface language. You can search by city, number, time zone name or offset such as "+8" or "GMT+8".
 * The localized names of hundreds of time zones are indexed once in the background thread. When input, they are only screened in the index and no longer look up the names one by one.
 */
@Composable
internal fun PlanTimezonePickerDialog(
    currentZoneId: String,
    onDismiss: () -> Unit,
    onPicked: (String) -> Unit,
) {
    val locale = uiLocale()
    var query by remember { mutableStateOf("") }
    // The editor has been preheated in the background when it is opened, and usually the ready-made index is obtained directly here; before it is built, it will be displayed in the background after it is built.
    val index by produceState(PlanZoneIndex.cached(locale), locale) {
        if (value == null) value = withContext(Dispatchers.Default) { PlanZoneIndex.get(locale) }
    }
    val zones = remember(index, query, currentZoneId) {
        index?.let { PlanTimeFormat.searchZones(it, query, currentZoneId) }
    }
    MaxDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(R.string.plans_timezone)) },
        text = {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val listMaxHeight = maxHeight * 0.52f
                Column(Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth().testTag("plan-zone-search"),
                        placeholder = { Text(tr(R.string.plans_timezone_search)) },
                        singleLine = true,
                    )
                    Spacer(Modifier.height(8.dp))
                    when {
                        zones == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(24.dp), color = MaxTheme.colors.accent, strokeWidth = 2.dp)
                        }
                        zones.isEmpty() -> EmptyNote(tr(R.string.plans_timezone_empty))
                        else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = listMaxHeight).testTag("plan-zone-list")) {
                            items(zones, key = { it.id }) { entry ->
                                ListRow(
                                    icon = null,
                                    title = entry.city,
                                    subtitle = "${entry.displayName} · ${entry.offsetLabel}",
                                    first = entry === zones.first(),
                                    onClick = { onPicked(entry.id) },
                                    modifier = Modifier.testTag("plan-zone-${entry.id}"),
                                ) {
                                    if (entry.id == currentZoneId) {
                                        Icon(MaxIcons.Check, null, Modifier.size(18.dp), tint = MaxTheme.colors.accent)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("plan-zone-cancel")) { Text(tr(R.string.cancel)) }
        },
    )
}

/** The selected time zone is expressed in the editor: localized city name + offset. */
internal fun zoneSummary(zoneId: String, locale: Locale): String {
    val city = runCatching { TimeZoneNames.getInstance(locale).getExemplarLocationName(zoneId) }.getOrNull()
    val offset = runCatching { PlanTimeFormat.zoneOffsetLabel(java.time.ZoneId.of(zoneId)) }.getOrNull()
    return listOfNotNull(city?.takeIf { it.isNotBlank() } ?: zoneId, offset).joinToString(" · ")
}

/**
 * The time zone index is built according to the interface language and reused in the process. Checking localized city names and time zone names for hundreds of time zones one by one takes hundreds of milliseconds to several seconds for the first time on a real machine.
 * Don't check it every time you open the selector. The offset will change with daylight saving time, and the index will be rebuilt after one hour. Only one copy of the same language is built at the same time, and other callers wait for it to be built.
 * [get] will block and will only be called on the background thread (or test thread).
 */
internal object PlanZoneIndex {
    private const val MAX_AGE_MS = 3_600_000L
    private class Built(val atMs: Long, val zones: List<ZoneEntry>)
    private val built = java.util.concurrent.ConcurrentHashMap<Locale, Built>()
    private val building = Any()

    /** The main thread is adjustable: only read the ready-made ones, not wait for the ones under construction. */
    fun cached(locale: Locale, nowMs: Long = System.currentTimeMillis()): List<ZoneEntry>? =
        built[locale]?.takeIf { nowMs - it.atMs < MAX_AGE_MS }?.zones

    fun get(locale: Locale): List<ZoneEntry> = synchronized(building) {
        val nowMs = System.currentTimeMillis()
        cached(locale, nowMs)?.let { return it }
        val names = TimeZoneNames.getInstance(locale)
        val zones = PlanTimeFormat.zoneIndex(
            locale,
            now = java.time.Instant.ofEpochMilli(nowMs),
            cityName = { id -> runCatching { names.getExemplarLocationName(id) }.getOrNull() },
        )
        built[locale] = Built(nowMs, zones)
        return zones
    }
}
