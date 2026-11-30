package com.hmx.assistant.chat.ui


import com.hmx.assistant.R
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.chat.Project
import com.hmx.assistant.i18n.trPlural

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.hmx.assistant.chat.ConversationHit
import com.hmx.assistant.chat.ConversationSummary
import com.hmx.assistant.settings.Prerequisites
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle as DateTextStyle
import java.time.temporal.TemporalAdjusters
import com.hmx.assistant.i18n.uiLocale

/** A conversation in the sidebar. [id] is null which is the current conversation that has not yet been saved in the conversation list. */
data class DrawerConversation(
    val id: String?,
    val title: String,
    val subtitle: String,
    val running: Boolean,
    val current: Boolean,
    val enabled: Boolean,
    /** The time of the last change (written to the right of the title); the time that has not been saved in the conversation list is empty. */
    val time: String = "",
    /** Pinned: There is a small pushpin before the title, and the long-press menu shows "Unpin". */
    val pinned: Boolean = false,
    /** A conversation that starts on the browser page facing a page: that website (host name), with a small "web page" tag after the title; not null. */
    val site: String? = null,
    /** Branched off from another conversation: A small branch icon before the title. */
    val branch: Boolean = false,
    /** Archived: There is a small box icon in front of the title, and the long press menu is "Unarchive". */
    val archived: Boolean = false,
    /** It has been saved in the conversation list (there is a conversation file); the draft that has not been spoken yet is false and cannot be archived. */
    val saved: Boolean = true,
    /** The time of archiving; group by it in the archive view and calculate "archived a few days ago". */
    val archivedAt: Long? = null,
    /** The search result hits the text: jump to this message after opening the conversation; when only the title hits, it is null. */
    val target: ChatTarget? = null,
    /** The project group it belongs to is id; when it does not belong to a project, it is null. */
    val projectId: String? = null,
    /** The name of the project group to which it belongs (used to directly indicate ownership in the archived, search and ongoing lists). */
    val projectName: String? = null,
)

/** The result of batch archiving at one time: a few archived, a few archived because they were running tasks or the current conversation was untouched. */
data class ArchiveBatch(val archived: Int, val skipped: Int)

/** The one that was just filed: There is a "undo" for a few seconds at the bottom. */
data class ArchiveUndo(val id: String, val title: String)

/** Time period in the archive view: archived this week, earlier this month, and earlier. */
enum class ArchivePeriod { ThisWeek, ThisMonth, Earlier }

/** A group in the archive view. [rows] Keep the order in which they are passed in (in reverse order of archive time). */
data class ArchiveGroup(val period: ArchivePeriod, val rows: List<DrawerConversation>)

/** A project group and its member conversations in the sidebar. */
data class DrawerProjectGroup(val project: Project, val rows: List<DrawerConversation>)

/** Conversation segments in the sidebar: ongoing, project grouping, pinned, and recent. */
data class DrawerSections(
    val running: List<DrawerConversation>,
    val recent: List<DrawerConversation>,
    val pinned: List<DrawerConversation> = emptyList(),
    val projects: List<DrawerProjectGroup> = emptyList(),
)

/** Conversations that can be checked by multiple selections: the ones currently listed in the normal sidebar; those that are collapsed in the archive view. Unnumbered rows cannot be checked. */
fun drawerSelectableIds(
    sections: DrawerSections,
    archived: List<DrawerConversation>,
    archivedView: Boolean,
): Set<String> =
    if (archivedView) archived.mapNotNull { it.id }.toSet()
    else (sections.running + sections.pinned + sections.recent + sections.projects.flatMap { it.rows }).mapNotNull { it.id }.toSet()

/** Search candidates: deleted ones are not searched immediately; filter by archive status, and archived ones are also searched when they are all (result rows are marked with archive marks). */
internal fun drawerSearchCandidates(
    all: List<ConversationSummary>,
    deleted: Set<String>,
    filter: SearchArchiveFilter,
): List<ConversationSummary> =
    all.asSequence()
        .filter { it.id !in deleted }
        .filter {
            when (filter) {
                SearchArchiveFilter.All -> true
                SearchArchiveFilter.Active -> it.archivedAt == null
                SearchArchiveFilter.Archived -> it.archivedAt != null
            }
        }
        .map { it.copy(title = ChatCopy.plainTitle(it.title)) }
        .toList()

/** Search for the original hit; before displaying, press the pin, run, and time at this moment to change to the row in the sidebar. */
internal data class SearchOutcome(
    val query: String,
    val hits: List<ConversationHit>,
    val searching: Boolean,
    val truncated: Boolean = false,
)

/** How the current conversation looks in the sidebar: whether there are any tasks running, title, subtitle (what is being done). */
data class CurrentConversation(val id: String?, val running: Boolean, val title: String, val subtitle: String)

/**
 * There are three sections in the sidebar: "In progress" refers to the current conversation (when there is a task) and other conversations with tasks running; "Pinned" refers to the other conversations that have been pinned to the top, with the most recently pinned dialogue first;
 * "Recent" is the rest of the dialogue, with the most recently changed first. Each dialogue only appears in one paragraph: the pinned dialogue has tasks listed as in progress (with push pins) when running, and returns to the top after running.
 * Archived conversations are not included in the pinned and recent ones, but they are still listed as in progress when running tasks; the one you are currently watching will be kept even if it is archived, so you can easily know where you are.
 */
fun drawerSections(
    all: List<ConversationSummary>,
    current: CurrentConversation,
    others: List<String>,
    otherTitle: (String) -> String?,
    now: Long,
    zone: ZoneId = ZoneId.systemDefault(),
    projects: List<Project> = emptyList(),
): DrawerSections {
    val byId = all.associateBy { it.id }
    val projectNames = projects.associate { it.id to it.name }
    fun timeOf(id: String?) = byId[id]?.takeIf { it.updatedAt != 0L }?.let { conversationTime(it.updatedAt, now, zone) }.orEmpty()
    fun pinned(id: String?) = byId[id]?.pinnedAt != null
    fun archived(id: String?) = byId[id]?.archivedAt != null
    fun saved(id: String?) = byId[id]?.updatedAt?.let { it != 0L } ?: false
    fun projectOf(id: String?) = byId[id]?.projectId?.takeIf { it in projectNames }
    val running = buildList {
        if (current.running) {
            val pid = projectOf(current.id)
            add(DrawerConversation(current.id, current.title.ifBlank { tr(R.string.chat_new) }, current.subtitle, true, true, true, time = timeOf(current.id), pinned = pinned(current.id), site = byId[current.id]?.page?.host, branch = byId[current.id]?.branchOf != null, archived = archived(current.id), saved = saved(current.id), projectId = pid, projectName = pid?.let(projectNames::get)))
        }
        others.filter { it != current.id }.distinct().forEach { id ->
            val title = (byId[id]?.title ?: otherTitle(id))?.let(ChatCopy::plainTitle)?.ifBlank { null } ?: tr(R.string.drawer_running_task)
            val pid = projectOf(id)
            add(DrawerConversation(id, title, tr(R.string.drawer_running), running = true, current = false, enabled = true, time = timeOf(id), pinned = pinned(id), site = byId[id]?.page?.host, branch = byId[id]?.branchOf != null, archived = archived(id), saved = saved(id), projectId = pid, projectName = pid?.let(projectNames::get)))
        }
    }
    val runningIds = running.mapNotNull { it.id }.toSet()
    fun entry(s: ConversationSummary): DrawerConversation =
        drawerEntry(s, current.id, running = s.id in runningIds, time = timeOf(s.id), projectName = s.projectId?.let(projectNames::get))
    // The archived conversation is not in the main list; the exception is the one you are currently viewing, otherwise you will not know where you are after opening the archived conversation.
    val rest = all.filter { it.id !in runningIds && (it.archivedAt == null || it.id == current.id) }
    val grouped = rest.filter { it.projectId != null && it.projectId in projectNames }.groupBy { it.projectId!! }
    val projectGroups = projects.map { project ->
        val rows = grouped[project.id].orEmpty()
            .sortedWith(compareByDescending<ConversationSummary> { it.pinnedAt != null }.thenByDescending { it.pinnedAt ?: 0L }.thenByDescending { it.updatedAt })
            .map(::entry)
        DrawerProjectGroup(project, rows)
    }
    val standalone = rest.filter { it.projectId == null || it.projectId !in projectNames }
    val pinnedRows = standalone.filter { it.pinnedAt != null }.sortedByDescending { it.pinnedAt }.map(::entry)
    val recent = standalone.asSequence().filter { it.pinnedAt == null }.take(MAX_RECENT).map(::entry).toList()
    return DrawerSections(running, recent, pinnedRows, projectGroups)
}

/** What a conversation looks like in the sidebar: The sidebar list and search results are shared to prevent the two rules from diverging. */
internal fun drawerEntry(
    s: ConversationSummary,
    currentId: String?,
    running: Boolean,
    time: String,
    subtitle: String = "",
    target: ChatTarget? = null,
    projectName: String? = null,
): DrawerConversation {
    val isCurrent = s.id == currentId
    return DrawerConversation(
        s.id, ChatCopy.plainTitle(s.title), subtitle, running, isCurrent, true, time,
        pinned = s.pinnedAt != null, site = s.page?.host, branch = s.branchOf != null,
        archived = s.archivedAt != null, saved = s.updatedAt != 0L, archivedAt = s.archivedAt, target = target,
        projectId = s.projectId, projectName = projectName,
    )
}

/** Time of conversation: write the time today, write "yesterday" yesterday, write the day of the week in a week, write the month and day this year, and add the year earlier. */
fun conversationTime(at: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val t = Instant.ofEpochMilli(at).atZone(zone)
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val day: LocalDate = t.toLocalDate()
    val days = today.toEpochDay() - day.toEpochDay()
    return when {
        days <= 0L -> "%d:%02d".format(t.hour, t.minute)
        days == 1L -> tr(R.string.drawer_yesterday)
        days < 7L -> t.dayOfWeek.getDisplayName(DateTextStyle.SHORT, uiLocale())
        day.year == today.year -> tr(R.string.date_month_day, day.monthValue, day.month.getDisplayName(DateTextStyle.SHORT, uiLocale()), day.dayOfMonth)
        else -> tr(R.string.date_year_month_day, day.year, day.monthValue, day.month.getDisplayName(DateTextStyle.SHORT, uiLocale()), day.dayOfMonth)
    }
}

/** Which period does the archive fall in: this week (counting from Monday), earlier this month, or earlier. */
fun archivePeriod(at: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): ArchivePeriod {
    val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    return when {
        !day.isBefore(weekStart) -> ArchivePeriod.ThisWeek
        day.year == today.year && day.month == today.month -> ArchivePeriod.ThisMonth
        else -> ArchivePeriod.Earlier
    }
}

/** The archive view is grouped by time period; those whose archive time is not recorded are grouped into "earlier" and will not be missed. Empty groups do not appear. */
fun archiveGroups(
    rows: List<DrawerConversation>,
    now: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): List<ArchiveGroup> =
    ArchivePeriod.values().mapNotNull { period ->
        val group = rows.filter {
            (it.archivedAt?.let { at -> archivePeriod(at, now, zone) } ?: ArchivePeriod.Earlier) == period
        }
        if (group.isEmpty()) null else ArchiveGroup(period, group)
    }

/** Group title: This week / This month / Earlier. */
fun archivePeriodLabel(period: ArchivePeriod): String = tr(
    when (period) {
        ArchivePeriod.ThisWeek -> R.string.drawer_archive_this_week
        ArchivePeriod.ThisMonth -> R.string.drawer_archive_this_month
        ArchivePeriod.Earlier -> R.string.drawer_archive_earlier
    }
)

/** "Archived 3 days ago"; if it is archived on the same day, it is said "Archived today". */
fun archivedAgo(at: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val days = (today.toEpochDay() - day.toEpochDay()).coerceAtLeast(0L).toInt()
    return if (days == 0) tr(R.string.drawer_archived_today)
    else trPlural(R.plurals.drawer_archived_days_ago, days, days)
}

/** The status line below the MAX name at the top of the sidebar, and whether it is good (green dot) or needs to be processed (orange dot). */
fun readiness(check: Prerequisites.Check): Pair<String, Boolean> = when {
    !check.canStartTask -> tr(R.string.chat_cannot_start) to false
    !check.phoneReady -> tr(R.string.drawer_phone_not_ready) to false
    else -> tr(R.string.all_ready) to true
}

private const val MAX_RECENT = 50
