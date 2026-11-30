package com.hmx.assistant.proactive

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.hmx.assistant.MaxApp
import com.hmx.assistant.R
import com.hmx.assistant.cap.phone.a11y.launchableApps
import com.hmx.assistant.core.proactive.ContactRelation
import com.hmx.assistant.core.proactive.ContactType
import com.hmx.assistant.core.proactive.DayDigest
import com.hmx.assistant.core.proactive.DigestLine
import com.hmx.assistant.core.proactive.DigestNote
import com.hmx.assistant.core.proactive.DigestPool
import com.hmx.assistant.core.proactive.LearnLevel
import com.hmx.assistant.core.proactive.NoticeJournal
import com.hmx.assistant.core.proactive.ObservedContact
import com.hmx.assistant.core.proactive.ObservedTopic
import com.hmx.assistant.core.proactive.SpanDigest
import com.hmx.assistant.core.proactive.SpanKind
import com.hmx.assistant.core.proactive.TopicKind
import com.hmx.assistant.core.proactive.TopicPool
import com.hmx.assistant.core.proactive.TriageGate
import com.hmx.assistant.core.proactive.TriageTarget
import com.hmx.assistant.core.model.usage.ProactiveBudget
import com.hmx.assistant.ui.components.EmptyNote
import com.hmx.assistant.ui.components.FooterNote
import com.hmx.assistant.ui.components.GroupCard
import com.hmx.assistant.ui.components.GroupLabel
import com.hmx.assistant.ui.components.ListRow
import com.hmx.assistant.ui.components.MaxDialog
import com.hmx.assistant.ui.components.PageBackground
import com.hmx.assistant.ui.components.PageScaffold
import com.hmx.assistant.ui.components.RowChevron
import com.hmx.assistant.ui.components.TopBar
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxRadius
import com.hmx.assistant.ui.theme.MaxSpace
import com.hmx.assistant.ui.theme.MaxTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Pages at all levels in "What MAX Know". The top is the index (the stack is empty): one line for each day, week, and month, and one entry for topic, contact, and clear.
 * Next: sentences about a certain day ([Day]), a certain week or a certain month ([Span]); further down are the basis of a sentence ([DayLine], [SpanLine] and a sentence summary
 * The original text of the notice during that period ([Note]).
 *
 * Use stable things to identify (which day, which week, which sentence, id of the sentence) instead of the position in the list: the following data may change at any time (redo, delete, upload, expire).
 * If the thing you are referring to is no longer there, just go back to the previous level ([KnowData.valid]), and the deletion will not fall on "the other one currently ranked at that position".
 */
internal sealed interface KnowPage {
    data object Topics : KnowPage
    data object Contacts : KnowPage
    data object Clear : KnowPage
    data class Day(val day: Long) : KnowPage
    data class Span(val kind: SpanKind, val start: Long) : KnowPage
    /** One sentence in the summary of the day: look at the segmented summary it is based on. */
    data class DayLine(val day: Long, val line: DigestLine) : KnowPage
    /** A sentence in the summary of weeks and months: Look at which day and week it comes from. */
    data class SpanLine(val kind: SpanKind, val start: Long, val line: DigestLine) : KnowPage
    /** To summarize in one sentence: look at the original notice from that period. */
    data class Note(val id: String) : KnowPage
}

/** The summary stored on this page (the current values ​​of the streams at runtime), and what is calculated from it: what is listed in the index, and whether the things pointed to by a certain page are still there. */
internal class KnowData(
    val today: Long,
    /** Now you can do new summarization (the main switch, "news summary of the day" are both turned on, and the model has been confirmed): Today, this week, and this month each have their own line even if there is nothing yet. */
    val canMake: Boolean,
    val notes: List<DigestNote>,
    val days: List<DayDigest>,
    val weeks: List<SpanDigest>,
    val months: List<SpanDigest>,
) {
    fun spans(kind: SpanKind): List<SpanDigest> = if (kind == SpanKind.Week) weeks else months

    fun current(kind: SpanKind): Long = if (kind == SpanKind.Week) DigestPool.weekOf(today) else DigestPool.monthOf(today)

    fun day(day: Long): DayDigest? = days.firstOrNull { it.day == day }

    fun span(kind: SpanKind, start: Long): SpanDigest? = spans(kind).firstOrNull { it.start == start }

    /** For the days listed in the "every day" column on the index, the newer one is first: there are those summarized on the day, and those summarized in sections (the summary has not been done yet, or has been deleted, but the sentence is still there), and today is added when it can be done. */
    fun dayKeys(): List<Long> =
        (days.map { it.day } + notes.map { it.day } + if (canMake) listOf(today) else emptyList()).distinct().sortedDescending()

    /** In the "Weekly" and "Monthly" columns on the index, the new one is first: if it is saved, add this week (this month) when possible. */
    fun spanKeys(kind: SpanKind): List<Long> =
        (spans(kind).map { it.start } + if (canMake) listOf(current(kind)) else emptyList()).distinct().sortedDescending()

    fun valid(page: KnowPage): Boolean = when (page) {
        KnowPage.Topics, KnowPage.Contacts, KnowPage.Clear -> true
        is KnowPage.Day -> page.day in dayKeys()
        is KnowPage.Span -> page.start in spanKeys(page.kind)
        is KnowPage.DayLine -> day(page.day)?.lines?.contains(page.line) == true
        is KnowPage.SpanLine -> span(page.kind, page.start)?.lines?.contains(page.line) == true
        is KnowPage.Note -> notes.any { it.id == page.id }
    }
}

/** Those that are used in pages at all levels: data, how to name, how to write dates, going down a level and going back to the previous level. */
private class KnowUi(
    val runtime: ProactiveRuntime,
    val data: KnowData,
    val removedDays: Set<Long>,
    val removedSpans: Set<Pair<SpanKind, Long>>,
    val label: (String) -> String,
    val dayText: (Long) -> String,
    val monthText: (Long) -> String,
    val dateFormat: java.text.DateFormat,
    val timeFormat: java.text.DateFormat,
    /** "Summary to the present" is the reason why I can't do it now; if I can do it, it is null. */
    val blockedNote: String?,
    val listState: (KnowPage) -> LazyListState,
    val open: (KnowPage) -> Unit,
    val up: () -> Unit,
) {
    /** The summary of a month refers to the weeks that end in this month, and the difference between the month on the calendar and the number of days: write down the actual days. */
    fun cover(month: Long): String = DigestPool.monthCover(month).let { "${dayText(it.first)} – ${dayText(it.last)}" }

    fun spanName(kind: SpanKind, start: Long): String =
        if (kind == SpanKind.Week) "${dayText(start)} – ${dayText(start + 6)}" else "${monthText(start)} (${cover(start)})"

    fun time(fromMs: Long, toMs: Long): String {
        val from = timeFormat.format(java.util.Date(fromMs))
        val to = timeFormat.format(java.util.Date(toMs))
        return if (to == from) from else "$from–$to"
    }

    fun noteSub(n: DigestNote): String = listOfNotNull(label(n.packageName), n.title, time(n.fromMs, n.toMs)).joinToString(" · ")

    fun apps(line: DigestLine): String = line.apps.joinToString(" · ") { label(it) }
}

/**
 * Active ability › "What MAX knows": summarized contents, and their deletion. Divided into several levels ([KnowPage]): First there is a one-page index, then click on it to list the sentences.
 * Click on another sentence to see what it is written as. The settings are all on the previous page ([ProactiveScreen]); even if you don’t look at the switch here, the stored things will still be displayed (the things will still be there when it is turned off),
 * Only the lines "Summary to the present" must be opened and the model has been confirmed before being given.
 * Sentences, summaries, topic names, names, and the original text of the notice all come from elsewhere (the model is written according to the notice, and it is in the notice), and they are all displayed as ordinary text.
 *
 * There can be hundreds of lines of things saved (dozens or hundreds of sentences are summarized in sections a day, and there are hundreds of topics and contacts): the index page has only a dozen lines, and the long lists are at the next level.
 * One line per line is rendered on demand ([LazyPage], [card]).
 */
@Composable
fun ProactiveLearnScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as MaxApp
    val runtime = app.proactive
    val enabled by runtime.enabled.collectAsState()
    val state by runtime.learnState.collectAsState()
    val topics by runtime.learnTopics.collectAsState()
    val topicsBlocked by runtime.learnTopicsBlocked.collectAsState()
    val removedSpans by runtime.learnDigestRemoved.collectAsState()
    val removedDays by runtime.learnDigestRemovedDays.collectAsState()
    val consent by runtime.consent.collectAsState()
    val level by runtime.learnLevel.collectAsState()
    val limit by runtime.triageLimit.collectAsState()
    val digestOn by runtime.learnDigest.collectAsState()
    val notes by runtime.learnDigestNotes.collectAsState()
    val days by runtime.learnDigestDays.collectAsState()
    val weeks by runtime.learnDigestWeeks.collectAsState()
    val months by runtime.learnDigestMonths.collectAsState()
    val contactsView by runtime.learnContactsView.collectAsState()
    val contacts = contactsView.contacts
    var editRelation by remember { mutableStateOf<ObservedContact?>(null) }
    var merging by remember { mutableStateOf<ObservedTopic?>(null) }
    // Model configuration and usage ledger are only touched when the active ability is turned on (same as the active ability page); they can also be used when topics and deletion are turned off.
    var usageTick by remember { mutableStateOf(0) }
    val budgetOut = remember(enabled, state, limit, usageTick) {
        if (!enabled) false else runtime.triageUsage().let { (tokens, calls) ->
            ProactiveBudget.exhausted(tokens, calls, limit) != null
        }
    }
    if (enabled) {
        val version by remember { runtime.usageVersion() }.collectAsState()
        LaunchedEffect(version) { usageTick++ }
    }

    var target by remember { mutableStateOf<TriageTarget?>(null) }
    var targetRead by remember { mutableStateOf(0) }
    LaunchedEffect(enabled, consent, targetRead) { target = if (enabled) runtime.triageTarget() else null }
    LifecycleResumeEffect(Unit) {
        targetRead++
        // Read out the topic pool and sort it out when you open (return to) this page
        runtime.onLearn { open() }
        onPauseOrDispose {}
    }
    var confirmClearAll by remember { mutableStateOf(false) }
    var confirmClearApp by remember { mutableStateOf<String?>(null) }
    var labels by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(Unit) {
        labels = withContext(Dispatchers.IO) {
            runCatching { launchableApps(app.packageManager, app.packageName) }.getOrDefault(emptyList()).toMap()
        }
    }
    fun label(pkg: String) = labels[pkg] ?: pkg
    val dateFormat = remember { android.text.format.DateFormat.getMediumDateFormat(context) }
    val timeFormat = remember { android.text.format.DateFormat.getTimeFormat(context) }
    // "November 9" "November 2026": According to the writing method of the system language and calendar (the system's own formatter does not use its writing method to feed other formatters)
    val dayFormat = remember { android.icu.text.DateFormat.getInstanceForSkeleton("MMMd", java.util.Locale.getDefault()) }
    val monthFormat = remember { android.icu.text.DateFormat.getInstanceForSkeleton("yMMMM", java.util.Locale.getDefault()) }
    fun dayText(epochDay: Long): String = dayFormat.format(java.util.Date(java.time.LocalDate.ofEpochDay(epochDay).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()))
    fun monthText(epochDay: Long): String = monthFormat.format(java.util.Date(java.time.LocalDate.ofEpochDay(epochDay).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()))
    val gate = TriageGate.of(enabled, consent, target)
    // The things that have been summarized will still be retained even if the switch is turned off (just no new ones will be made). Those lines of "summarizing to the present" will only be given when you can really do it.
    val canMake = enabled && digestOn && gate == TriageGate.Ready
    val blockedNote = makeBlocked(budgetOut, state.status)?.let { stringResource(it) }
    val today = java.time.LocalDate.now().toEpochDay()
    val data = remember(today, canMake, notes, days, weeks, months) { KnowData(today, canMake, notes, days, weeks, months) }

    // The stack goes down level by level (the empty one is the index). The levels where the pointed thing is no longer displayed are not displayed and removed from the stack.
    var stack by remember { mutableStateOf(listOf<KnowPage>()) }
    val shown = stack.dropLastWhile { !data.valid(it) }
    LaunchedEffect(shown, stack) { if (shown != stack) stack = shown }
    // Where do the pages at each level scroll to? They are still there when you come back from the next level; they are not left when that level goes out of the stack.
    val indexScroll = rememberScrollState()
    val listStates = remember { HashMap<KnowPage, LazyListState>() }
    LaunchedEffect(shown) { listStates.keys.retainAll(shown.toSet()) }
    val up = { if (shown.isEmpty()) onBack() else stack = shown.dropLast(1) }
    // Return to the previous level first, and then leave this page after reaching the index.
    BackHandler(onBack = up)
    var moreDays by remember { mutableStateOf(false) }
    var moreWeeks by remember { mutableStateOf(false) }
    var moreMonths by remember { mutableStateOf(false) }

    val ui = KnowUi(
        runtime, data, removedDays, removedSpans, ::label, ::dayText, ::monthText, dateFormat, timeFormat, blockedNote,
        listState = { listStates.getOrPut(it) { LazyListState() } },
        open = { stack = shown + it },
        up = up,
    )
    when (val page = shown.lastOrNull()) {
        null -> IndexPage(
            ui, indexScroll, topics.size, contacts.size,
            moreDays, { moreDays = true }, moreWeeks, { moreWeeks = true }, moreMonths, { moreMonths = true },
        )
        is KnowPage.Day -> DayPage(ui, page)
        is KnowPage.Span -> SpanPage(ui, page)
        is KnowPage.DayLine -> DayLinePage(ui, page)
        is KnowPage.SpanLine -> SpanLinePage(ui, page)
        is KnowPage.Note -> NotePage(ui, page)
        KnowPage.Topics -> TopicsPage(ui, topics, level, state.status == LearnStatus.StoreUnavailable) { merging = it }
        KnowPage.Contacts -> ContactsPage(ui, contacts, topics) { editRelation = it }
        KnowPage.Clear -> ClearPage(
            ui, remember(topics, contacts, notes, days, weeks, months, state.journalApps, labels) {
                clearableApps(topics, contacts, notes, days, weeks + months, state.journalApps).sortedBy { label(it).lowercase() }
            },
            topicsBlocked, contactsView.blocked, { confirmClearAll = true }, { confirmClearApp = it },
        )
    }

    if (confirmClearAll) {
        MaxDialog(
            onDismissRequest = { confirmClearAll = false },
            title = { Text(stringResource(R.string.proactive_learn_clear_all)) },
            text = { Text(stringResource(R.string.proactive_learn_clear_all_body)) },
            confirmButton = {
                TextButton({
                    runtime.onLearn { clearAll() }
                    confirmClearAll = false
                }) { Text(stringResource(R.string.proactive_learn_delete)) }
            },
            dismissButton = { TextButton({ confirmClearAll = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    editRelation?.let { c ->
        // Relationships are set by the user: List several relationships and "uncertain"; "Return to MAX for judgment" clears the user-set
        MaxDialog(
            onDismissRequest = { editRelation = null },
            title = { Text(stringResource(R.string.proactive_learn_relation_title, c.name)) },
            text = {
                Column {
                    ContactRelation.entries.forEach { r ->
                        TextButton({
                            runtime.onLearn { setContactRelation(c.id, r) }
                            editRelation = null
                        }) { Text(stringResource(relationLabel(r)) + if (c.userRelation == r) " ✓" else "") }
                    }
                    if (c.userRelation != null) {
                        TextButton({
                            runtime.onLearn { setContactRelation(c.id, null) }
                            editRelation = null
                        }) { Text(stringResource(R.string.proactive_learn_relation_reset)) }
                    }
                }
            },
            // Clicking on an item will set it up and turn it off, so there is only a "Cancel" button. It should be placed on confirmButton: MaxDialog will always draw that square,
            // If you put it on dismissButton, there will be an extra blue button with no words next to it (the same way as the pop-up window for changing categories in "Application Access")
            confirmButton = { TextButton({ editRelation = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    merging?.let { t ->
        // Merge this topic into another: List other topics (those with similar names are listed first), click on one to merge and close it. They are inseparable, as stated in the pop-up window.
        // There can be hundreds of topics: the list is limited to high and can be scrolled.
        // They are only arranged once when the pop-up window is open: the topic pool will change when it is open (a batch of summaries will come, and notifications will be clicked). If it is rearranged,
        // The line that your finger landed on may have been changed to another topic, and they merged and became inseparable after just one click. Topics that are no longer available will be removed from the list.
        val order = remember(t.id) { TopicPool.mergeCandidates(t, topics, System.currentTimeMillis()).map { it.id } }
        val others = remember(order, topics) { topics.associateBy { it.id }.let { now -> order.mapNotNull(now::get) } }
        MaxDialog(
            onDismissRequest = { merging = null },
            title = { Text(stringResource(R.string.proactive_learn_topic_merge_title, t.label)) },
            text = {
                Column {
                    Text(stringResource(R.string.proactive_learn_topic_merge_body))
                    LazyColumn(Modifier.heightIn(max = 320.dp).testTag("merge_targets")) {
                        items(others, key = { it.id }) { other ->
                            TextButton({
                                runtime.onLearn { mergeTopic(t.id, other.id) }
                                merging = null
                            }) { Text(other.label + " · " + stringResource(kindLabel(other.kind))) }
                        }
                    }
                }
            },
            // There is only one "Cancel" button, placed on confirmButton (same as the pop-up window that changes the relationship above)
            confirmButton = { TextButton({ merging = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    confirmClearApp?.let { pkg ->
        MaxDialog(
            onDismissRequest = { confirmClearApp = null },
            title = { Text(stringResource(R.string.proactive_learn_clear_app, label(pkg))) },
            text = { Text(stringResource(R.string.proactive_learn_clear_app_body, label(pkg))) },
            confirmButton = {
                TextButton({
                    runtime.onLearn { clearApp(pkg) }
                    confirmClearApp = null
                }) { Text(stringResource(R.string.proactive_learn_delete)) }
            },
            dismissButton = { TextButton({ confirmClearApp = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

// ---- The skeleton of the page: a long list is rendered on demand, one line at a time ----

/** An on-demand rendering list below the returned top bar (same blank as [PageScaffold] , except instead of drawing all rows at once). */
@Composable
private fun LazyPage(title: String, onBack: () -> Unit, state: LazyListState, content: LazyListScope.() -> Unit) {
    PageBackground {
        Column(Modifier.fillMaxSize()) {
            TopBar(title, MaxIcons.Back, onBack, stringResource(R.string.back))
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars),
                state = state,
                contentPadding = PaddingValues(start = MaxSpace.Page, end = MaxSpace.Page, top = MaxSpace.S4, bottom = MaxSpace.S24),
                content = content,
            )
        }
    }
}

/** Items in a card: rows ([row], with separators) and descriptions ([note], without lines. */
private class CardRows {
    class Entry(val key: String?, val isRow: Boolean, val content: @Composable (first: Boolean) -> Unit)

    val entries = ArrayList<Entry>()

    /** [key]: This line refers to something (id in the sentence, etc.). Even if the list changes, it can recognize it as the same line; if not, just press the position. [first]: There are no other rows on the card before it. */
    fun row(key: String? = null, content: @Composable (first: Boolean) -> Unit) {
        entries += Entry(key, true, content)
    }

    fun note(content: @Composable () -> Unit) {
        entries += Entry(null, false) { content() }
    }
}

/** When a card is split into lazy-loaded rows, the corners of each row will be rounded: the first row will be rounded at the top, and the last row will be rounded at the bottom. */
private fun cardRowShape(i: Int, n: Int): RoundedCornerShape {
    val r = MaxRadius.Card
    return RoundedCornerShape(
        topStart = if (i == 0) r else 0.dp, topEnd = if (i == 0) r else 0.dp,
        bottomStart = if (i == n - 1) r else 0.dp, bottomEnd = if (i == n - 1) r else 0.dp,
    )
}

/**
 * Lazy load a grouped card in the list (looks like [GroupCard], split into one line and one item). [id] cannot be repeated on this page.
 * The key in the list will collapse if it is too heavy, so if the key you bring is too heavy (there are two identical id in the stored data), return to the corresponding position.
 */
private fun LazyListScope.card(id: String, build: CardRows.() -> Unit) {
    val entries = CardRows().apply(build).entries
    if (entries.isEmpty()) return
    val firstRow = entries.indexOfFirst { it.isRow }
    val seen = HashSet<String>()
    val keys = entries.mapIndexed { i, e -> e.key?.let { "$id/k:$it" }?.takeIf(seen::add) ?: "$id/#$i" }
    itemsIndexed(entries, key = { i, _ -> keys[i] }, contentType = { _, e -> if (e.isRow) 1 else 0 }) { i, e ->
        Box(
            Modifier.fillMaxWidth().padding(bottom = if (i == entries.lastIndex) 12.dp else 0.dp)
                .clip(cardRowShape(i, entries.size)).background(MaxTheme.colors.surface),
        ) { e.content(i == firstRow) }
    }
}

private fun LazyListScope.label(id: String, text: @Composable () -> String) {
    item(key = "label:$id", contentType = 2) { GroupLabel(text()) }
}

// ---- Index ----

/** A line of small print summarized on the index: if there is an overview, write an overview; if there is no summary (old, deleted), write "a few sentences · which App"; if there is no sentence, write [empty]. */
@Composable
private fun digestSub(ui: KnowUi, brief: String, lines: List<DigestLine>, empty: Int): String = when {
    lines.isEmpty() -> stringResource(empty)
    brief.isNotEmpty() -> brief
    else -> (listOf(stringResource(R.string.proactive_know_lines, lines.size)) + lines.flatMap { it.apps }.distinct().take(3).map(ui.label)).joinToString(" · ")
}

@Composable
private fun dayTitle(ui: KnowUi, day: Long): String = when (day) {
    ui.data.today -> stringResource(R.string.proactive_learn_day_today)
    ui.data.today - 1 -> stringResource(R.string.proactive_learn_day_yesterday)
    else -> ui.dayText(day)
}

@Composable
private fun daySub(ui: KnowUi, day: Long): String {
    val d = ui.data.day(day)
    val count = ui.data.notes.count { it.day == day }
    return when {
        d != null -> digestSub(ui, d.brief, d.lines, R.string.proactive_learn_day_nothing)
        day in ui.removedDays -> stringResource(R.string.proactive_know_removed)
        count > 0 -> stringResource(R.string.proactive_know_pending, count)
        else -> stringResource(R.string.proactive_learn_empty)
    }
}

@Composable
private fun spanTitle(ui: KnowUi, kind: SpanKind, start: Long): String = when {
    start != ui.data.current(kind) -> ui.spanName(kind, start)
    kind == SpanKind.Week -> stringResource(R.string.proactive_learn_week_this)
    else -> stringResource(R.string.proactive_learn_month_this)
}

@Composable
private fun spanSub(ui: KnowUi, kind: SpanKind, start: Long): String {
    val d = ui.data.span(kind, start)
    return when {
        d != null -> digestSub(ui, d.brief, d.lines, R.string.proactive_learn_span_nothing)
        (kind to start) in ui.removedSpans -> stringResource(R.string.proactive_know_removed)
        else -> stringResource(R.string.proactive_learn_empty)
    }
}

/** List a few rows on the index first, and then click on them earlier to expand them (maximum 30 rows per day, 20 rows per week, no need to lazy load, but no need to display them all at once). */
private const val INDEX_DAYS = 7
private const val INDEX_WEEKS = 4
private const val INDEX_MONTHS = 3

@Composable
private fun IndexPage(
    ui: KnowUi, scroll: ScrollState, topics: Int, contacts: Int,
    moreDays: Boolean, onMoreDays: () -> Unit, moreWeeks: Boolean, onMoreWeeks: () -> Unit, moreMonths: Boolean, onMoreMonths: () -> Unit,
) {
    PageScaffold(stringResource(R.string.proactive_learn_title), ui.up, scrollState = scroll) {
        @Composable
        fun <T> section(title: Int, keys: List<T>, shown: Int, more: Boolean, onMore: () -> Unit, row: @Composable (T, Boolean) -> Unit) {
            if (keys.isEmpty()) return
            GroupLabel(stringResource(title))
            GroupCard {
                val visible = if (more) keys else keys.take(shown)
                visible.forEachIndexed { i, k -> row(k, i == 0) }
                if (visible.size < keys.size) {
                    ListRow(null, stringResource(R.string.proactive_know_older, keys.size - visible.size), onClick = onMore)
                }
            }
        }
        section(R.string.proactive_know_days, ui.data.dayKeys(), INDEX_DAYS, moreDays, onMoreDays) { day, first ->
            ListRow(null, dayTitle(ui, day), daySub(ui, day), first = first, onClick = { ui.open(KnowPage.Day(day)) }) { RowChevron() }
        }
        for (kind in SpanKind.entries) {
            val week = kind == SpanKind.Week
            section(
                if (week) R.string.proactive_know_weeks else R.string.proactive_know_months, ui.data.spanKeys(kind),
                if (week) INDEX_WEEKS else INDEX_MONTHS, if (week) moreWeeks else moreMonths, if (week) onMoreWeeks else onMoreMonths,
            ) { start, first ->
                ListRow(null, spanTitle(ui, kind, start), spanSub(ui, kind, start), first = first, onClick = { ui.open(KnowPage.Span(kind, start)) }) { RowChevron() }
            }
        }
        GroupLabel(stringResource(R.string.proactive_learn_topics))
        GroupCard {
            ListRow(
                null, stringResource(R.string.proactive_know_topics), stringResource(R.string.proactive_know_count, topics),
                first = true, onClick = { ui.open(KnowPage.Topics) },
            ) { RowChevron() }
            ListRow(
                null, stringResource(R.string.proactive_learn_contacts), stringResource(R.string.proactive_know_count, contacts),
                onClick = { ui.open(KnowPage.Contacts) },
            ) { RowChevron() }
        }
        GroupCard {
            ListRow(null, stringResource(R.string.proactive_know_clear), first = true, onClick = { ui.open(KnowPage.Clear) }) { RowChevron() }
        }
    }
}

// ---- A certain day: Sentences summarized on that day, and paragraphs summarized on this day ----

@Composable
private fun DayPage(ui: KnowUi, page: KnowPage.Day) {
    val day = page.day
    val isToday = day == ui.data.today
    val d = ui.data.day(day)
    val mine = remember(ui.data.notes, day) { ui.data.notes.filter { it.day == day }.sortedByDescending { it.toMs } }
    val canMake = isToday && ui.data.canMake
    val title = if (isToday || day == ui.data.today - 1) dayTitle(ui, day) else stringResource(R.string.proactive_learn_day_of, ui.dayText(day))
    LazyPage(title, ui.up, ui.listState(page)) {
        card("digest") {
            dayNote(d, day in ui.removedDays, isToday, ui.data.canMake)?.let { text -> note { EmptyNote(stringResource(text)) } }
            d?.lines?.forEach { line ->
                row { first -> ListRow(null, line.text, ui.apps(line), first = first, onClick = { ui.open(KnowPage.DayLine(day, line)) }) { RowChevron() } }
            }
            // There are too many sentences for this day, and I can’t fit them all in: Speak out, but this copy is not written according to them all.
            if (d != null && d.leftOut > 0) note { EmptyNote(stringResource(R.string.proactive_learn_left_out, d.leftOut)) }
            if (canMake) row { first ->
                val made = d?.let { stringResource(R.string.proactive_learn_day_made, ui.timeFormat.format(java.util.Date(it.madeAtMs))) }
                // The budget has been used up, etc.: I can’t send it even if I click on it. I’ll write down the reason and won’t give a button (if I can still click on it, there will be no response).
                ListRow(
                    null, stringResource(R.string.proactive_learn_day_make), ui.blockedNote ?: made, first = first,
                    onClick = if (ui.blockedNote != null) null else ({ ui.runtime.onLearn { digestToday() } }),
                ) {
                    if (ui.blockedNote == null) TextButton({ ui.runtime.onLearn { digestToday() } }, Modifier.testTag("proactive-learn-day-make")) {
                        Text(stringResource(R.string.proactive_learn_day_make_action))
                    }
                }
            }
            if (d != null) row { first ->
                ListRow(null, stringResource(R.string.proactive_learn_delete), first = first, onClick = { ui.runtime.onLearn { deleteDay(day) } })
            }
        }
        label("notes") {
            if (isToday) stringResource(R.string.proactive_learn_digest_today) else stringResource(R.string.proactive_learn_digest_of, ui.dayText(day))
        }
        card("notes") {
            if (mine.isEmpty()) note {
                EmptyNote(stringResource(if (isToday) R.string.proactive_learn_digest_empty else R.string.proactive_know_notes_gone))
            }
            mine.forEach { n -> row(n.id) { first -> NoteRow(ui, n, first) } }
        }
    }
}

/** Summarize it in one sentence: click to read the original notice of that period; delete it on the right. */
@Composable
private fun NoteRow(ui: KnowUi, n: DigestNote, first: Boolean) {
    ListRow(null, n.text, ui.noteSub(n), first = first, onClick = { ui.open(KnowPage.Note(n.id)) }) {
        TextButton({ ui.runtime.onLearn { deleteNote(n.id) } }) { Text(stringResource(R.string.proactive_learn_delete)) }
    }
}

// ---- A certain week, a certain month ----

@Composable
private fun SpanPage(ui: KnowUi, page: KnowPage.Span) {
    val kind = page.kind
    val start = page.start
    val isWeek = kind == SpanKind.Week
    val current = start == ui.data.current(kind)
    val d = ui.data.span(kind, start)
    val canMake = current && ui.data.canMake
    val title = when {
        current && isWeek -> stringResource(R.string.proactive_learn_week_this)
        current -> stringResource(R.string.proactive_learn_month_this) + " (${ui.cover(start)})"
        else -> stringResource(if (isWeek) R.string.proactive_learn_week_of else R.string.proactive_learn_month_of, ui.spanName(kind, start))
    }
    LazyPage(title, ui.up, ui.listState(page)) {
        card("digest") {
            spanNote(d, (kind to start) in ui.removedSpans, kind, canMake)?.let { text -> note { EmptyNote(stringResource(text)) } }
            d?.lines?.forEach { line ->
                // Below the sentence, write what day it is from (weekly summary) and where it comes from App
                val sub = ((if (isWeek) line.days.sorted().map(ui.dayText) else emptyList()) + line.apps.map(ui.label)).joinToString(" · ")
                row { first -> ListRow(null, line.text, sub, first = first, onClick = { ui.open(KnowPage.SpanLine(kind, start, line)) }) { RowChevron() } }
            }
            if (d != null && d.leftOut > 0) note { EmptyNote(stringResource(R.string.proactive_learn_left_out, d.leftOut)) }
            if (canMake) row { first ->
                val made = d?.let {
                    val at = java.util.Date(it.madeAtMs)
                    stringResource(R.string.proactive_learn_day_made, ui.dateFormat.format(at) + " " + ui.timeFormat.format(at))
                }
                val make = { ui.runtime.onLearn { if (isWeek) digestWeek() else digestMonth() } }
                ListRow(
                    null, stringResource(if (isWeek) R.string.proactive_learn_week_make else R.string.proactive_learn_month_make),
                    ui.blockedNote ?: made, first = first, onClick = if (ui.blockedNote != null) null else make,
                ) {
                    if (ui.blockedNote == null) TextButton(make, Modifier.testTag("proactive-learn-${kind.name.lowercase()}-make")) {
                        Text(stringResource(R.string.proactive_learn_day_make_action))
                    }
                }
            }
            if (d != null) row { first ->
                ListRow(null, stringResource(R.string.proactive_learn_delete), first = first, onClick = { ui.runtime.onLearn { deleteSpan(kind, start) } })
            }
        }
        // Days of this week (weeks of this month): Before this part is made, you can also see what has been done during this period from here
        if (isWeek) {
            val inWeek = ui.data.dayKeys().filter { DigestPool.weekOf(it) == start }
            if (inWeek.isNotEmpty()) {
                label("days") { stringResource(R.string.proactive_know_days) }
                card("days") {
                    inWeek.forEach { day ->
                        row(day.toString()) { first ->
                            ListRow(null, dayTitle(ui, day), daySub(ui, day), first = first, onClick = { ui.open(KnowPage.Day(day)) }) { RowChevron() }
                        }
                    }
                }
            }
        } else {
            val inMonth = ui.data.spanKeys(SpanKind.Week).filter { DigestPool.monthOfWeek(it) == start }
            if (inMonth.isNotEmpty()) {
                label("weeks") { stringResource(R.string.proactive_know_weeks) }
                card("weeks") {
                    inMonth.forEach { w ->
                        row(w.toString()) { first ->
                            ListRow(null, spanTitle(ui, SpanKind.Week, w), spanSub(ui, SpanKind.Week, w), first = first, onClick = { ui.open(KnowPage.Span(SpanKind.Week, w)) }) { RowChevron() }
                        }
                    }
                }
            }
        }
    }
}

// ---- Basis for a sentence ----

/** The sentence in the day's summary is written based on which sentences are summarized in sections (their sentences are recorded as id; only eight days are left for the section summary, and the number of expired and deleted ones is mentioned). */
@Composable
private fun DayLinePage(ui: KnowUi, page: KnowPage.DayLine) {
    val line = page.line
    val found = remember(ui.data.notes, line) { ui.data.notes.filter { it.id in line.notes }.sortedBy { it.fromMs } }
    val gone = line.notes.size - found.size
    LazyPage(stringResource(R.string.proactive_know_basis), ui.up, ui.listState(page)) {
        label("line") { stringResource(R.string.proactive_know_basis_line) }
        card("line") { row { first -> ListRow(null, line.text, ui.apps(line), first = first) } }
        label("notes") { stringResource(R.string.proactive_know_basis_notes) }
        card("notes") {
            if (found.isEmpty()) note { EmptyNote(stringResource(R.string.proactive_know_basis_none)) }
            found.forEach { n -> row(n.id) { first -> NoteRow(ui, n, first) } }
            if (found.isNotEmpty() && gone > 0) note { EmptyNote(stringResource(R.string.proactive_know_basis_gone, gone)) }
        }
    }
}

/**
 * Which day and week did the sentence in the week and month summary come from? The sentence only recorded "which day (which week)", but not which sentence it was from, so I clicked to go to the page of that day (that week).
 * For the one that has expired or been deleted, just write one sentence and cannot click.
 */
@Composable
private fun SpanLinePage(ui: KnowUi, page: KnowPage.SpanLine) {
    val line = page.line
    val isWeek = page.kind == SpanKind.Week
    LazyPage(stringResource(R.string.proactive_know_basis), ui.up, ui.listState(page)) {
        label("line") { stringResource(R.string.proactive_know_basis_line) }
        card("line") { row { first -> ListRow(null, line.text, ui.apps(line), first = first) } }
        label("from") { stringResource(if (isWeek) R.string.proactive_know_basis_days else R.string.proactive_know_basis_weeks) }
        card("from") {
            val from = (if (isWeek) line.days else line.weeks).distinct().sorted()
            if (from.isEmpty()) note { EmptyNote(stringResource(R.string.proactive_know_basis_none)) }
            from.forEach { key ->
                row(key.toString()) { first ->
                    if (isWeek) {
                        val there = key in ui.data.dayKeys()
                        ListRow(
                            null, ui.dayText(key), if (there) daySub(ui, key) else stringResource(R.string.proactive_know_gone), first = first,
                            onClick = if (there) ({ ui.open(KnowPage.Day(key)) }) else null,
                        ) { if (there) RowChevron() }
                    } else {
                        val there = ui.data.span(SpanKind.Week, key) != null
                        ListRow(
                            null, ui.spanName(SpanKind.Week, key),
                            if (there) spanSub(ui, SpanKind.Week, key) else stringResource(R.string.proactive_know_gone), first = first,
                            onClick = if (there) ({ ui.open(KnowPage.Span(SpanKind.Week, key)) }) else null,
                        ) { if (there) RowChevron() }
                    }
                }
            }
        }
    }
}

/**
 * A paragraph summary is based on which notices are written. The sentence only records App, the session name and the start and end time, so the session is listed (the one without the session name is App)
 * There may be several more paragraphs of notices extant from that period than were based on at that time. The original text is only kept for two days: when it is no longer available, please indicate whether it has expired, been deleted with the switch turned off, or cannot be read.
 */
@Composable
private fun NotePage(ui: KnowUi, page: KnowPage.Note) {
    val n = ui.data.notes.firstOrNull { it.id == page.id } ?: return
    val raw by produceState<RawNotices?>(null, n) { value = ui.runtime.learnRaw(n) }
    LazyPage(stringResource(R.string.proactive_know_raw), ui.up, ui.listState(page)) {
        label("note") { stringResource(R.string.proactive_know_basis_line) }
        card("note") {
            row { first -> ListRow(null, n.text, ui.noteSub(n), first = first) }
            row { first ->
                ListRow(null, stringResource(R.string.proactive_know_delete_note), first = first, onClick = { ui.runtime.onLearn { deleteNote(n.id) } })
            }
        }
        label("raw") { stringResource(if (n.title != null) R.string.proactive_know_raw_label else R.string.proactive_know_raw_label_app) }
        card("raw") {
            when (val r = raw) {
                null -> Unit
                RawNotices.Off -> note { EmptyNote(stringResource(R.string.proactive_know_raw_off)) }
                RawNotices.Unavailable -> note { EmptyNote(stringResource(R.string.proactive_know_raw_unavailable)) }
                is RawNotices.Found -> {
                    if (r.entries.isEmpty()) note {
                        val expired = n.toMs < System.currentTimeMillis() - NoticeJournal.KEEP_MS
                        EmptyNote(stringResource(if (expired) R.string.proactive_know_raw_expired else R.string.proactive_know_raw_none))
                    }
                    r.entries.forEach { e ->
                        row { first ->
                            // Sentences without conversation names: These paragraphs may come from several conversations. Write down the conversation names of each.
                            val chat = e.title.takeIf { n.title == null && it.isNotBlank() }
                            ListRow(null, e.text, listOfNotNull(chat, e.sender, ui.timeFormat.format(java.util.Date(e.atMs))).joinToString(" · "), first = first)
                        }
                    }
                }
            }
        }
    }
}

// ---- Topic, Contact, Clear ----

@Composable
private fun TopicsPage(ui: KnowUi, topics: List<ObservedTopic>, level: LearnLevel, storeUnavailable: Boolean, onMerge: (ObservedTopic) -> Unit) {
    // When there is only one topic, there is no mergeable object and no "merge" is given.
    val merge: ((ObservedTopic) -> Unit)? = if (topics.size > 1) onMerge else null
    // A few days have been established, depending on the degree of radicalization. Only re-arrange when the topic changes, not re-arrange it every time
    val (sure, unsure) = remember(topics, level) {
        val now = System.currentTimeMillis()
        topics.sortedByDescending { it.score(now) }.partition { level.established(it) }
    }
    LazyPage(stringResource(R.string.proactive_know_topics), ui.up, ui.listState(KnowPage.Topics)) {
        card("sure") {
            if (sure.isEmpty()) note {
                EmptyNote(stringResource(if (storeUnavailable) R.string.proactive_learn_state_store else R.string.proactive_learn_empty))
            }
            sure.forEach { t -> row(t.id) { first -> TopicRow(t, first, ui.label, ui.dateFormat, merge?.let { { it(t) } }) { ui.runtime.onLearn { deleteTopic(t.id) } } } }
        }
        if (unsure.isNotEmpty()) {
            label("unsure") { stringResource(R.string.proactive_learn_unsure) }
            card("unsure") {
                unsure.forEach { t -> row(t.id) { first -> TopicRow(t, first, ui.label, ui.dateFormat, merge?.let { { it(t) } }) { ui.runtime.onLearn { deleteTopic(t.id) } } } }
            }
        }
    }
}

@Composable
private fun ContactsPage(ui: KnowUi, contacts: List<ObservedContact>, topics: List<ObservedTopic>, onRelation: (ObservedContact) -> Unit) {
    val (sure, unsure) = remember(contacts) {
        val now = System.currentTimeMillis()
        contacts.sortedByDescending { it.score(now) }.partition { it.established }
    }
    val topicLabels = remember(topics) { topics.associate { it.id to it.label } }
    LazyPage(stringResource(R.string.proactive_learn_contacts), ui.up, ui.listState(KnowPage.Contacts)) {
        card("sure") {
            if (sure.isEmpty()) note { EmptyNote(stringResource(R.string.proactive_learn_contacts_empty)) }
            sure.forEach { c ->
                row(c.id) { first -> ContactRow(c, first, ui.label, topicLabels, ui.dateFormat, { onRelation(c) }) { ui.runtime.onLearn { deleteContact(c.id) } } }
            }
        }
        if (unsure.isNotEmpty()) {
            label("unsure") { stringResource(R.string.proactive_learn_unsure) }
            card("unsure") {
                unsure.forEach { c ->
                    row(c.id) { first -> ContactRow(c, first, ui.label, topicLabels, ui.dateFormat, { onRelation(c) }) { ui.runtime.onLearn { deleteContact(c.id) } } }
                }
            }
        }
        item(key = "footer") { FooterNote(stringResource(R.string.proactive_learn_contacts_sub)) }
    }
}

@Composable
private fun ClearPage(
    ui: KnowUi, clearable: List<String>, topicsBlocked: Int, contactsBlocked: Int, onClearAll: () -> Unit, onClearApp: (String) -> Unit,
) {
    PageScaffold(stringResource(R.string.proactive_know_clear), ui.up) {
        GroupCard {
            // "Clear All" is always on: there may be things even when nothing is listed on the page - when a save cannot be read, it can only be deleted by clearing it (see StoreCodec)
            ListRow(null, stringResource(R.string.proactive_learn_clear_all), first = true, onClick = onClearAll)
            // Clear a certain App: list all the App that have topic evidence, contacts, or sentences with it in various levels of summary
            clearable.forEach { pkg ->
                ListRow(null, stringResource(R.string.proactive_learn_clear_app, ui.label(pkg)), onClick = { onClearApp(pkg) })
            }
        }
        if (topicsBlocked > 0 || contactsBlocked > 0) GroupCard {
            if (topicsBlocked > 0) {
                ListRow(
                    null, stringResource(R.string.proactive_learn_topics_allow_again), stringResource(R.string.proactive_learn_topics_blocked, topicsBlocked),
                    first = true, onClick = { ui.runtime.onLearn { allowDeletedTopics() } },
                )
            }
            if (contactsBlocked > 0) {
                ListRow(
                    null, stringResource(R.string.proactive_learn_contacts_allow_again), stringResource(R.string.proactive_learn_contacts_blocked, contactsBlocked),
                    first = topicsBlocked == 0, onClick = { ui.runtime.onLearn { allowDeletedContacts() } },
                )
            }
        }
    }
}

/** A topic: name (plain text), type, which App has been verified in the past few days, last appeared, how many times it was clicked/crossed out; delete on the right. */
@Composable
private fun TopicRow(
    t: ObservedTopic, first: Boolean, label: (String) -> String, dateFormat: java.text.DateFormat, onMerge: (() -> Unit)?, onDelete: () -> Unit,
) {
    val apps = t.evidence.keys.joinToString(", ", transform = label)
    // The topic name is displayed as plain text; if it is sensitive, add a small plain text mark at the end.
    ListRow(
        null, if (t.sensitive) t.label + " · " + stringResource(R.string.proactive_learn_sensitive_tag) else t.label,
        stringResource(R.string.proactive_learn_topic_detail, stringResource(kindLabel(t.kind)), apps, t.days, dateFormat.format(java.util.Date(t.lastSeenMs))),
        first = first,
        detail = stringResource(R.string.proactive_learn_topic_outcomes, t.apps, t.opened, t.dismissed),
    ) {
        Row {
            if (onMerge != null) TextButton(onMerge) { Text(stringResource(R.string.proactive_learn_topic_merge)) }
            TextButton(onDelete) { Text(stringResource(R.string.proactive_learn_delete)) }
        }
    }
}

/**
 * A contact: name (plain text), type, which App, relationship (guessed with "guessed", user-set marked with "you set"), how many days it has appeared, and last time it appeared;
 * The next line is the connected topic. Change the relationship on the right and delete it.
 */
@Composable
private fun ContactRow(
    c: ObservedContact,
    first: Boolean,
    label: (String) -> String,
    topicLabels: Map<String, String>,
    dateFormat: java.text.DateFormat,
    onRelation: () -> Unit,
    onDelete: () -> Unit,
) {
    val rel = stringResource(relationLabel(c.relation))
    val relation = when {
        c.userSet -> stringResource(R.string.proactive_learn_rel_user, rel)
        c.relation == ContactRelation.Unknown -> rel
        else -> stringResource(R.string.proactive_learn_rel_guess, rel)
    }
    val type = stringResource(if (c.type == ContactType.Group) R.string.proactive_learn_type_group else R.string.proactive_learn_type_person)
    val linked = c.topics.mapNotNull(topicLabels::get)
    ListRow(
        null, c.name,
        stringResource(R.string.proactive_learn_contact_detail, type, label(c.packageName), relation, c.days.size, dateFormat.format(java.util.Date(c.lastSeenMs))),
        first = first,
        detail = if (linked.isEmpty()) null else stringResource(R.string.proactive_learn_contact_topics, linked.joinToString(", ")),
    ) {
        Row {
            TextButton(onRelation) { Text(stringResource(R.string.proactive_learn_relation)) }
            TextButton(onDelete) { Text(stringResource(R.string.proactive_learn_delete)) }
        }
    }
}

private fun relationLabel(r: ContactRelation): Int = when (r) {
    ContactRelation.Family -> R.string.proactive_learn_rel_family
    ContactRelation.Partner -> R.string.proactive_learn_rel_partner
    ContactRelation.Friend -> R.string.proactive_learn_rel_friend
    ContactRelation.Colleague -> R.string.proactive_learn_rel_colleague
    ContactRelation.Classmate -> R.string.proactive_learn_rel_classmate
    ContactRelation.Other -> R.string.proactive_learn_rel_other
    ContactRelation.Unknown -> R.string.proactive_learn_rel_unknown
}

private fun kindLabel(k: TopicKind): Int = when (k) {
    TopicKind.Interest -> R.string.proactive_learn_kind_interest
    TopicKind.Follow -> R.string.proactive_learn_kind_follow
    TopicKind.Shopping -> R.string.proactive_learn_kind_shopping
    TopicKind.Service -> R.string.proactive_learn_kind_service
    TopicKind.Routine -> R.string.proactive_learn_kind_routine
}

/**
 * "Clear from it" list which App: topics have evidence of it, have its contacts, summarize in sections, and have sentences based on it in the summary of the day (week, month),
 * The summary of a certain summary is written according to its sentences (the summary is still counted; after the segmented summary expires, it may only remain in the summary),
 * Or it still has the original text of the notification ([raw]) - a few notifications have just come in and nothing has been summarized yet. App only has the original text. If you don't list it, you can only clear it all.
 */
internal fun clearableApps(
    topics: List<com.hmx.assistant.core.proactive.ObservedTopic>,
    contacts: List<com.hmx.assistant.core.proactive.ObservedContact>,
    notes: List<com.hmx.assistant.core.proactive.DigestNote>,
    days: List<com.hmx.assistant.core.proactive.DayDigest>,
    spans: List<com.hmx.assistant.core.proactive.SpanDigest>,
    raw: Set<String> = emptySet(),
): Set<String> = LinkedHashSet<String>().apply {
    topics.forEach { addAll(it.evidence.keys) }
    contacts.forEach { add(it.packageName) }
    notes.forEach { add(it.packageName) }
    // The source record may still remain after the summary is cleared: it is only counted when there are still words in the summary, otherwise the listed App actually has nothing to clear.
    days.forEach { d ->
        d.lines.forEach { addAll(it.apps) }
        if (d.brief.isNotEmpty()) addAll(d.briefApps)
    }
    spans.forEach { s ->
        s.lines.forEach { addAll(it.apps) }
        if (s.brief.isNotEmpty()) addAll(s.briefApps)
    }
    addAll(raw)
}

/**
 * On a certain day's page, summarize the sentence at the top of the card that day; needless to say, it is null (there is a sentence). If what is written on the page is true:
 * The words "It will be summarized automatically" and "Click the line below" are only used if it can actually be done now ([canMake]: the main switch and "News summary of the day" are both turned on, and the model has been confirmed).
 */
internal fun dayNote(digest: DayDigest?, removed: Boolean, isToday: Boolean, canMake: Boolean): Int? = when {
    digest != null -> if (digest.lines.isEmpty()) R.string.proactive_learn_day_nothing else null
    // Deleted: It will no longer be automatically done. Today, when you can do it, you can click on the line below to do it again.
    removed -> if (isToday && canMake) R.string.proactive_learn_span_removed else R.string.proactive_know_removed
    !canMake -> R.string.proactive_learn_empty
    isToday -> R.string.proactive_learn_day_none
    else -> R.string.proactive_know_day_pending
}

/** On the page of a certain week (a certain month), the description on the top of the card; [canMake] is "This is this week (this month), and it can be done now." */
internal fun spanNote(digest: SpanDigest?, removed: Boolean, kind: SpanKind, canMake: Boolean): Int? = when {
    digest != null -> if (digest.lines.isEmpty()) R.string.proactive_learn_span_nothing else null
    removed -> if (canMake) R.string.proactive_learn_span_removed else R.string.proactive_know_removed
    !canMake -> R.string.proactive_learn_empty
    kind == SpanKind.Week -> R.string.proactive_learn_week_none
    else -> R.string.proactive_learn_month_none
}

/**
 * Why can't I manually "summarize to the present" now (the sentence to be displayed); I can do it as null.
 * The budget has been exhausted - calculated based on the ledger ([budgetOut]), or the request was rejected and the executor remembered that it will not be sent again today ([LearnStatus.BudgetUsedUp]);
 * The "Application Access" setting cannot be read and is completely stuck. At these times, no request will be sent when the button is clicked, and the page should speak out instead of being unresponsive.
 */
internal fun makeBlocked(budgetOut: Boolean, status: LearnStatus): Int? = when {
    status == LearnStatus.Suspended -> R.string.proactive_status_access
    budgetOut || status == LearnStatus.BudgetUsedUp -> R.string.proactive_learn_state_budget
    else -> null
}
