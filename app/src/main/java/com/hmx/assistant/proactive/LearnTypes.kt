package com.hmx.assistant.proactive

import com.hmx.assistant.core.proactive.ContactDrop
import com.hmx.assistant.core.proactive.ContactPoolData
import com.hmx.assistant.core.proactive.DigestData
import com.hmx.assistant.core.proactive.LearnDrop
import com.hmx.assistant.core.proactive.LearnTuning
import com.hmx.assistant.core.proactive.NoticeEntry
import com.hmx.assistant.core.proactive.NoticeJournal
import com.hmx.assistant.core.proactive.NoticeJournalData
import com.hmx.assistant.core.proactive.ObservedContact
import com.hmx.assistant.core.proactive.TopicPoolData

enum class LearnStatus {
    Off,
    /** Induction is on, but the active ability is not under guard (during complete exit). */
    Paused,
    NoModel,
    NeedsConsent,
    /** The "Application Access" setting cannot be read: I don't know which App are not allowed to be touched, and are stopped; the saved ones are not moved. */
    Suspended,
    Locked,
    /** There is a task running, wait for it to end. */
    Busy,
    BudgetUsedUp,
    /** The topic pool cannot be read (the keystore is temporarily unavailable, etc.): Do not send, wait until something happens next time and try again. */
    StoreUnavailable,
    /** To be summarized, but none of App has expired; or the previous batch has not been summarized and is parked (see [LearnTuning.FAILURE_HOLD_MS]). */
    Waiting,
    Sending,
    Idle,
}

/**
 * A count of App (only in memory, without any content): how many items were accepted, how many items were summarized, how many batches were sent, how many batches failed, how many items were recognized, and how many items were lost based on reasons;
 * How many contacts are recognized and how many are lost according to reasons (calculated separately from topics).
 */
data class LearnFeed(
    val captured: Int = 0,
    val distilled: Int = 0,
    val batches: Int = 0,
    val failed: Int = 0,
    val accepted: Int = 0,
    val dropped: Map<LearnDrop, Int> = emptyMap(),
    val contactsAccepted: Int = 0,
    val contactDropped: Map<ContactDrop, Int> = emptyMap(),
) {
    val droppedTotal: Int get() = dropped.values.sum()
    val contactDroppedTotal: Int get() = contactDropped.values.sum()
}

/** The contact page looks like: who is there, and how many are in "No longer recorded" (only the number). */
data class ContactsView(val contacts: List<ObservedContact> = emptyList(), val blocked: Int = 0)

data class LearnState(
    val status: LearnStatus = LearnStatus.Off,
    val buffered: Int = 0,
    val pending: Int = 0,
    val lastDistilledAtMs: Long? = null,
    val feed: Map<String, LearnFeed> = emptyMap(),
    /** Several paragraphs of original text of notifications are now retained in the notification log (it is 0 when "News Summary of the Day" is turned off). */
    val journal: Int = 0,
    /** Which original text of the retained notification comes from App (only package name): App that has not summarized anything must also be able to be cleared separately, see "Clearing from it". */
    val journalApps: Set<String> = emptySet(),
)

/** Click on a sentence on the page to summarize it in sections and see which notices it is written according to ([LearnRunner.rawFor]). */
sealed interface RawNotices {
    /** The few paragraphs that still exist (maybe there are none at all: the retention period has expired, or it has been cleared). */
    data class Found(val entries: List<NoticeEntry>) : RawNotices
    /** The main switch or "news summary of the day" is turned off: the original text of the notification is deleted at that time. */
    data object Off : RawNotices
    /** It cannot be read at the moment (storage and "application access" cannot be read). */
    data object Unavailable : RawNotices
}

/**
 * Where to put the topic pool and how to read and write it: officially use [TopicPoolFile], test it in memory. Reading, writing, and deletion errors are all thrown and are caught by [LearnRunner].
 */
interface TopicPoolStore {
    fun load(): TopicPoolData
    fun save(data: TopicPoolData)
    /** Delete old files that were saved when they cannot be read: If the user deletes something, there may still be copies in those invisible copies. */
    fun dropBroken()
    /** Delete the entire file (documents, temporary files, old files saved separately): "Clear All" can clear even if it cannot be read. */
    fun wipe()
}

/**
 * Where to put the contact and how to read and write: Officially use [ContactPoolFile]. Separate from the topic pool: if the contact cannot be read, it will not delay the summary of topics.
 * There is no need to wait for the topic pool to operate on the contact on the page. The converse is not true: this batch will not be sent when the topic pool cannot be read (the contacts are based on the same request).
 */
interface ContactPoolStore {
    fun load(): ContactPoolData
    fun save(data: ContactPoolData)
    /** Same as [TopicPoolStore.dropBroken]. */
    fun dropBroken()
    /** Same as [TopicPoolStore.wipe]. */
    fun wipe()
}

/**
 * Where to put the notification log (original notification text, see [NoticeJournal]): Officially use [NoticeJournalFile]. It is not read as null; reading, writing, and deletion errors are all thrown, and are caught by [LearnRunner].
 */
interface NoticeJournalStore {
    fun load(): NoticeJournalData?
    fun save(data: NoticeJournalData)
    /** Delete the entire copy; you can also delete it if it cannot be read. */
    fun wipe()
}

/** Where to put the sentences summarizing the news of the day: formally use [DigestFile]. None are empty when read; errors in reading, writing, and deletion are all thrown, and are caught by [LearnRunner]. */
interface DigestStore {
    fun load(): DigestData
    fun save(data: DigestData)
    /** Delete the entire copy; you can also delete it if it cannot be read. */
    fun wipe()
}

/**
 * Deletion that has not yet been placed: the user wants to delete (turn off "sensitive category inference" and delete, clear a certain App, delete a topic or contact, a sentence, a summary of a certain day, week, or month),
 * At that time, the copy could not be read, or it was deleted but not saved. Write it down: when you can read it, do it again when you start it next time, and then cross it out after saving it.
 * If you don't remember it, it will be deleted but not saved, the process will be gone, the file will still be old, and the deleted things will come back next time you start it.
 *
 * Formal use [ProactivePrefs](still remembered even if the process dies). Inside is the package name (clear this App), and the symbol starting with a colon (there will be no colon in the package name):
 * [LearnRunner.PURGE_SENSITIVE], and those that have been deleted (only numbers and days, no content; the numbers of topics and sentences are random,
 * The contact's hash is calculated from App and the session name - the preference file is not encrypted and this item will sit in there for a while before being saved). Remember this as your best effort:
 * If the save disk cannot be written, it is probably because the storage is full, and then the preferences may not be written.
 *
 * The topics and contacts are arranged in the order they were written down (the traversal order of the collection is the order). When making up, do it in this order: for the same topic name,
 * "Delete" and "merge with others" are calculations done later, and the goal of merging must exist before the step of merging it. To achieve this, we need to save them together one after another.
 */
interface LearnPurges {
    /** For topics that have not yet been placed in the topic pool, please write them down in order. */
    var topicPurges: Set<String>
    /** For those whose orders have not yet been placed on the contact list, please follow the order noted down. */
    var contactPurges: Set<String>

    /**
     * The same mark is recorded at the end of both the topic and the contact (both copies must be changed once merged). Formal implementation ([ProactivePrefs]) one-time placement:
     * If you write it in two parts, you will only record half of it if there is no progress in the middle. When you make up for it, the topics will be merged and the links in the contacts will not be kept up.
     * The default writing method here is divided into two times (contact the person first), and is only used by the stand-in in the test.
     */
    fun addToTopicsAndContacts(mark: String) {
        contactPurges = contactPurges - mark + mark
        topicPurges = topicPurges - mark + mark
    }
    /** Sentences for segmented summarization and summarization at all levels have not yet been finalized. */
    var digestPurges: Set<String>
    /** For notifications that have not yet been posted on the original text: remove all the App package names of the original text, and the symbols of "the segments of a certain notification key for a certain period" (only the hash and time of the key). */
    var journalPurges: Set<String>
}
