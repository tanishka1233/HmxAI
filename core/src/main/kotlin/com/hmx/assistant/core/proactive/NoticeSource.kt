package com.hmx.assistant.core.proactive

import java.time.ZoneId

/**
 * Sources for task reading notices (read-only): the original text and segmented summary of the notices of the past two days, as well as the stored summaries of each day, week, and month (retained longer than the original text, and the monthly summary is retained for two years). Given by App (see ProactiveRuntime): Only when the active ability and "News Summary of the Day" are turned on,
 * It is only available when the radical level allows you to bring things into the task; when it is not allowed, the tool for reading notifications does not appear. Only the sources with qualified App are given.
 */
interface NoticeSource {
    val zone: ZoneId

    /** What time is it now ("today" and "yesterday" are calculated according to it and [zone]. */
    fun now(): Long = System.currentTimeMillis()

    /** The name of App (read from the system according to the package name, not from the notification). */
    fun appLabel(packageName: String): String

    /**
     * The original text and segmented summary of the notice between [fromMs](inclusive) to [toMs](exclusive).
     * Unable to read (the task was turned off while the task was running, the saved copy could not be read at the moment, the wait was too long) is null: and cannot be regarded as "nothing has been received during this period."
     */
    suspend fun read(fromMs: Long, toMs: Long): NoticeView?

    /**
     * Summarize the stored days (weeks, months), newest first; only sentences with qualified source files App. It cannot be read as null (same as [read]).
     */
    suspend fun digests(level: DigestLevel): DigestsView?
}

/** Which level of summary: day, week, month. */
enum class DigestLevel { Day, Week, Month }

/**
 * A summary read for the task: [start] to [end] are the days it manages (epoch day, both ends are counted); [partial] to true are done before that period of time has passed.
 * "Until now" ([madeAtMs] means when it was done; [lines] are qualified sentences, together with which App (package name) each sentence comes from.
 * [leftOut]: There are a few lower-level sentences that I couldn’t put down and didn’t see when I was doing this part (more than 0 means that I didn’t write them all in this part).
 */
class DigestView(val start: Long, val end: Long, val madeAtMs: Long, val partial: Boolean, val lines: List<DigestViewLine>, val leftOut: Int = 0)

class DigestViewLine(val text: String, val apps: List<String>)

/** [withheldLines]: How many sentences are not given because the source is not qualified (only the number is given). */
class DigestsView(val digests: List<DigestView>, val withheldLines: Int = 0)

/**
 * [sinceMs] is the notification record since when it was complete (there was no earlier one, or part of it was squeezed out because there were too many); [entries] is the original text of the notification (from old to new),
 * [notes] is a segmented summary of this period of time (from old to new). The text is written by others App and others (the segmented summary is written according to the model).
 * [withheldApps]: There are several notifications during this period, but the source level is not qualified so they are not given App (only the number is given).
 * [notesUnavailable]: The segmented summary cannot be read at the moment - [notes] is empty, but that means "don't know", not "nothing".
 */
class NoticeView(
    val sinceMs: Long, val entries: List<NoticeEntry>, val notes: List<DigestNote>, val withheldApps: Int = 0,
    val notesUnavailable: Boolean = false,
)
