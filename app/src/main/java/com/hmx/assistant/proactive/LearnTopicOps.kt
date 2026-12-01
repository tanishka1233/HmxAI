package com.hmx.assistant.proactive

import com.hmx.assistant.core.proactive.ContactPool
import com.hmx.assistant.core.proactive.ContactRelation
import com.hmx.assistant.core.proactive.DigestPool
import com.hmx.assistant.core.proactive.SpanKind
import com.hmx.assistant.core.proactive.TopicPool
import kotlinx.coroutines.CancellationException
import com.hmx.assistant.proactive.LearnRunner.Companion.PURGE_SENSITIVE
import com.hmx.assistant.proactive.LearnRunner.Companion.MARK_ALL
import com.hmx.assistant.proactive.LearnRunner.Companion.MARK_TOPIC
import com.hmx.assistant.proactive.LearnRunner.Companion.MARK_CONTACT
import com.hmx.assistant.proactive.LearnRunner.Companion.MARK_MERGE
import com.hmx.assistant.proactive.LearnRunner.Companion.MERGE_INTO
import com.hmx.assistant.proactive.LearnRunner.Companion.MARK_NOTE
import com.hmx.assistant.proactive.LearnRunner.Companion.MARK_DAY
import com.hmx.assistant.proactive.LearnRunner.Companion.MARK_WEEK
import com.hmx.assistant.proactive.LearnRunner.Companion.MARK_MONTH

// Learning: Delete, merge, clear and delete records of topics and contacts
internal fun LearnRunner.deleteTopic(id: String) {
    val p = loadedPool() ?: return
    if (p.delete(id)) {
        // Write it down first and then save it: If it is not saved or the process is gone, make it up next time you read it out (see [LearnPurges])
        val mark = MARK_TOPIC + id
        purges.topicPurges = purges.topicPurges - mark + mark
        topicPurgesApplied = topicPurgesApplied + mark
        topicsGone(setOf(id))
        save(p)
        dropBroken()
    }
}

/**
 * Merge the topic [fromId] into [intoId](done by the user on the topic page; rules in [TopicPool.merge]): change the event and contact pointing to [fromId] to [intoId].
 * Do not take the deletion route: the merged names will not be entered into "no longer recorded", and the connection will not be lost.
 *
 * Just like deleting, write it down first and then save it (see [LearnPurges]). Cross it out after it has been saved. If it is not saved or the process is gone, do it in the same order as you wrote down the next time you read it out:
 * - Topic part: If you don’t do it again, both topics will still be in the file. The user then deletes the merged one (the deletion is remembered and will be redone),
 * This merge was not in the file during the make-up, and the merged one came back with its evidence, and its name is not in the "no longer recorded".
 * - The contact person's copy: it cannot be read out at the moment, or it has been changed and not saved. The one connected in the file is still the merged one id; when the topic copy is saved,
 * Next time I organize it, I will treat these connections as pointing to empty spaces and remove them.
 * Write this down in two copies at once ([LearnPurges.addToTopicsAndContacts]): If you only write down the topic half, the link in the contact will be lost when you make up the work.
 *
 * There are only two id in the mark, and both topics must be in the file when making up the work. If there is a file that is not yet in the file (it has just been summarized and has not been saved), save it once. If it cannot be saved, it will not be merged——
 * I can't remember the merge: once the process is gone, the target is not in the file, this merge cannot be restored, and the merged one is back. The merger cannot be separated, and it is better not to do it when there is no way to save.
 *
 * Save the contact first and then the topic: the process is lost midway, and the contact is connected to the topic that is still there.
 */
internal fun LearnRunner.mergeTopic(fromId: String, intoId: String) {
    val p = loadedPool() ?: return
    if (p[fromId] == null || p[intoId] == null || fromId == intoId) return
    if ((fromId !in savedTopics || intoId !in savedTopics) && !save(p)) {
        log("learn merge not done: topic not saved")
        return
    }
    if (!p.merge(fromId, intoId)) return
    val mark = MARK_MERGE + fromId + MERGE_INTO + intoId
    purges.addToTopicsAndContacts(mark)
    topicPurgesApplied = topicPurgesApplied + mark
    buffer.remapTopic(fromId, intoId)
    val c = contactPool
    if (c == null) {
        // The contact has not been read out yet: delete what you remember (together with this item) the moment you read it out; if you cannot read it out, leave it until you can read it out.
        loadedContacts()
    } else {
        c.remapTopic(fromId, intoId)
        contactPurgesApplied = contactPurgesApplied + mark
        saveContacts(c)
    }
    save(p)
}

/** A merger to remember: the merged topic id, the merged topic id; the notation of the merge, which is written incorrectly, is null. */
internal fun LearnRunner.mergeIn(mark: String): Pair<String, String>? {
    if (!mark.startsWith(MARK_MERGE)) return null
    val ids = mark.removePrefix(MARK_MERGE).split(MERGE_INTO)
    return if (ids.size == 2 && ids[0].isNotEmpty() && ids[1].isNotEmpty()) ids[0] to ids[1] else null
}

/**
 * Clear all: topics and contacts (contacts will not be recorded in "No more records", it will be a restart). If any file cannot be read, delete the entire file:
 * Clearing cannot mean doing nothing just because it cannot be read (when the contact is deleted in this way, the "no longer recorded" list is gone: it cannot be read and cannot be retained).
 * Clear and save the files that can be read as usual, and delete the old files saved separately.
 */
internal fun LearnRunner.clearAll() {
    // The batch that is being sent is cancelled, and the unsent ones in the buffer are also cleared: otherwise, the newly cleared ones will be added back when you reply, and the remaining notification text will be sent to the model later.
    stopRequest()
    buffer.clear()
    val p = loadedPool()
    val topicsCleared: Boolean
    if (p != null) {
        topicsGone(p.all().map { it.id }.toSet())
        p.clear()
        // Cleared but not saved: the file is still old and will be read back next time it is started. Then delete the file
        topicsCleared = save(p) || wipe("topics") { store.wipe() }
    } else {
        topicsCleared = wipe("topics") { store.wipe() }
        pool = TopicPool()
        topicsFlow.value = emptyList()
        topicsBlockedFlow.value = 0
    }
    val c = loadedContacts()
    val contactsCleared: Boolean
    if (c != null) {
        // Even if the memory is empty, it is still saved: it may be that it was deleted but not saved before, and the file is still old - it will be skipped and not saved at this time.
        // Next, cross out the ones you remember to delete, and the old contacts will be back the next time you start it.
        c.clear()
        contactsCleared = saveContacts(c) || wipe("contacts") { contactStore.wipe() }
    } else {
        contactsCleared = wipe("contacts") { contactStore.wipe() }
        contactPool = ContactPool()
        contactsFlow.value = ContactsView()
    }
    dropBroken()
    // If the disk has been cleared or dropped, there is no need to make up for the deletion. For files that have neither been saved nor deleted (the files are still old): record "Full Clear".
    // The memory is already empty, so cross it out the next time it is saved; if the process is gone before that, it will be cleared the next time it is read out (see purgeTopics, purgeContacts)
    purges.topicPurges = if (topicsCleared) emptySet() else setOf(MARK_ALL)
    topicPurgesApplied = purges.topicPurges
    purges.contactPurges = if (contactsCleared) emptySet() else setOf(MARK_ALL)
    contactPurgesApplied = purges.contactPurges
    // The original text of the notification and the summary of the day's messages are also cleared (if they cannot be deleted, they are remembered separately, see dropJournal, dropDigest)
    dropJournal()
    dropDigest()
    if (host != null) evaluate()
}

/** Turn off "sensitive inference" and select delete: delete topics marked as sensitive and remove "partner" votes from contacts. Write down the part that you can't read at that time, and make up for it when you can. */
internal fun LearnRunner.deleteSensitive() = purge(PURGE_SENSITIVE)

/** Clear a certain App's: its evidence on the topic, and its contacts (also not recorded in "no longer recorded"). Write down the part that you can't read at that time, and make up for it when you can. */
internal fun LearnRunner.clearApp(packageName: String) = purge(packageName)

/** Delete a contact: the same conversation will not be remembered again. */
internal fun LearnRunner.deleteContact(id: String) {
    loadedContacts()?.let {
        if (it.delete(id)) {
            val mark = MARK_CONTACT + id
            purges.contactPurges = purges.contactPurges + mark
            contactPurgesApplied = contactPurgesApplied + mark
            saveContacts(it)
            dropBroken()
        }
    }
}

/** The user sets the relationship; null is returned to MAX for judgment. */
internal fun LearnRunner.setContactRelation(id: String, relation: ContactRelation?) {
    loadedContacts()?.let { if (it.setRelation(id, relation)) saveContacts(it) }
}

/** Re-allow deleted topics (all at once). */
internal fun LearnRunner.allowDeletedTopics() {
    loadedPool()?.let { if (it.allowAgain()) save(it) }
}

/** Re-allow deleted contacts (all at once). */
internal fun LearnRunner.allowDeletedContacts() {
    loadedContacts()?.let { if (it.allowAgain()) saveContacts(it) }
}

/**
 * [what] is [PURGE_SENSITIVE] or a package name: delete both copies. Write down [purges] first and then cross it out after saving the deleted copy:
 * Therefore, those that could not be read at the time, or those that were deleted but not saved and the process disappeared, will be redone the next time they are read ([loadedPool], [loadedContacts]).
 * Once you save it, you won’t remember it anymore, you won’t do it again later, and you will delete the new ones you saved after that.
 */
internal fun LearnRunner.purge(what: String) {
    if (what != PURGE_SENSITIVE) {
        // This App cancels the batch that is being sent (those summarizing topics and summarizing by segments), and the unsent ones in the buffer are also deleted:
        // Otherwise, when you reply, you will add back the topics and contacts you just cleared, and the remaining notification text will be sent to the model later.
        if (notesApp == what || buffer.sending().firstOrNull()?.packageName == what) stopRequest()
        buffer.purge { it != what }
        // "Clear this App" also clears those paragraphs in the original text of the notice; if the log cannot be read at this time, the entire log will be deleted (the original text will not be retained for later addition and deletion).
        // When the switch is turned off, the log is deleted.
        if (on() && digest()) {
            if (loadedJournal() == null) {
                // Delete the entire copy; if you can’t delete it dropJournal remember, make it up when you can read it.
                dropJournal()
            } else {
                journalRemove(setOf(what))
            }
        }
        // Sentences and summaries at all levels: It remains clear even when the switch is turned off, so it is still clear. If it cannot be read at this time (the keystore is temporarily unavailable), do not delete the entire copy——
        // There is a monthly summary for two years; write it down and make it up when you can read it out (see loadedDigest)
        digestRemove(setOf(what), stopRequests = true)
    }
    purges.addToTopicsAndContacts(what)
    // I just read it out this time. When I read it out, I had already deleted what I had memorized (including this item).
    val hadTopics = pool != null
    val p = loadedPool()
    if (p != null && hadTopics) purgeTopics(p, setOf(what))
    val hadContacts = contactPool != null
    val c = loadedContacts()
    if (c != null && hadContacts) purgeContacts(c, setOf(what))
    dropBroken()
}

internal fun LearnRunner.purgeTopics(p: TopicPool, what: Set<String>) {
    if (what.isEmpty()) return
    val gone = HashSet<String>()
    // Do it in the order noted down (see [LearnPurges]): If you delete it after merging it, the one you deleted is the merged one, and the name of the merging name must be followed by "no more records";
    // First one name was deleted, and then another name with the same name was merged into another one. This name was considered merged. If you do it again if you have already saved it, nothing will change:
    // The merged or deleted id is no longer there, and id will not be posted to other topics.
    for (w in what) when {
        w == MARK_ALL -> { gone += p.all().map { it.id }; p.clear() }
        w == PURGE_SENSITIVE -> gone += p.deleteSensitive()
        w.startsWith(MARK_MERGE) -> mergeIn(w)?.let { (from, into) -> p.merge(from, into) }
        w.startsWith(MARK_TOPIC) -> w.removePrefix(MARK_TOPIC).let { if (p.delete(it)) gone += it }
        // Other tokens are not a matter of the topic pool (nor can they be used as package names to clear)
        w.startsWith(":") -> {}
        else -> gone += p.clearApp(w)
    }
    topicPurgesApplied = topicPurgesApplied + what
    topicsGone(gone)
    save(p)
}

internal fun LearnRunner.purgeContacts(c: ContactPool, what: Set<String>) {
    if (what.isEmpty()) return
    // Do it in the order noted. Remembered merge: the one connected to the merged topic, the one connected to the merged topic
    for (w in what) when {
        w == MARK_ALL -> c.clear()
        w == PURGE_SENSITIVE -> c.deleteSensitive()
        w.startsWith(MARK_MERGE) -> mergeIn(w)?.let { (from, into) -> c.remapTopic(from, into) }
        // Even if it is no longer available, it will be recorded as "no longer recorded" (see [ContactPool.forget])
        w.startsWith(MARK_CONTACT) -> c.forget(w.removePrefix(MARK_CONTACT))
        w.startsWith(":") -> {}
        else -> c.clearApp(w)
    }
    contactPurgesApplied = contactPurgesApplied + what
    saveContacts(c)
}

/**
 * In the summary copy, delete it as [marks] (package name: remove this App; mark: delete only that sentence, that day, that week, that month).
 * Return the number of items that have been deleted.
 */
internal fun LearnRunner.applyDigestPurges(d: DigestPool, marks: Set<String>): Set<String> = marks.filterTo(HashSet()) { w ->
    when {
        w == MARK_ALL -> d.clear()
        w.startsWith(MARK_NOTE) -> d.delete(w.removePrefix(MARK_NOTE))
        w.startsWith(MARK_DAY) -> w.removePrefix(MARK_DAY).toLongOrNull()?.let(d::deleteDay) ?: false
        w.startsWith(MARK_WEEK) -> w.removePrefix(MARK_WEEK).toLongOrNull()?.let { d.deleteSpan(SpanKind.Week, it) } ?: false
        w.startsWith(MARK_MONTH) -> w.removePrefix(MARK_MONTH).toLongOrNull()?.let { d.deleteSpan(SpanKind.Month, it) } ?: false
        w.startsWith(":") -> false
        else -> d.removePackages { it != w }
    }
}

/**
 * Delete things from the summary (see [applyDigestPurges] for [marks]. If you delete something, write it down first in [purges] and then save it. Cross it out after you have saved it (see [saveDigest]):
 * If it is not saved and the process is gone, it will be done next time it is read out ([loadedDigest]). Write down everything you can't read at this time, and make up for it when you can.
 * Nothing has been deleted, but there are some that were not saved last time: save again. [stopRequests]: If you delete something, cancel the summary on the day (week, month) you did it.
 */
internal fun LearnRunner.digestRemove(marks: Set<String>, stopRequests: Boolean = false) {
    if (marks.isEmpty()) return
    val pending = purges.digestPurges
    val d = loadedDigest()
    if (d == null) {
        if (!pending.containsAll(marks)) purges.digestPurges = pending + marks
        return
    }
    val done = applyDigestPurges(d, marks)
    if (done.isNotEmpty()) {
        if (stopRequests && (dayInFlight != null || spanInFlight != null)) stopRequest()
        if (!purges.digestPurges.containsAll(done)) purges.digestPurges = purges.digestPurges + done
        digestPurgesApplied = digestPurgesApplied + done
        saveDigest(d)
    } else if (marks.any { it in purges.digestPurges }) {
        saveDigest(d)
    }
}

/** The user deleted something: both old copies of the saved files were deleted (there may be newly deleted files in the unreadable copy). If you can't delete it, just remember it once. */
internal fun LearnRunner.dropBroken() {
    wipe("topics copies") { store.dropBroken() }
    wipe("contacts copies") { contactStore.dropBroken() }
}

/** If deleted, true will be returned; if not deleted, only one entry will be recorded, and false will be returned. */
internal inline fun LearnRunner.wipe(what: String, block: () -> Unit): Boolean =
    try {
        block()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("learn could not delete $what: ${e.javaClass.simpleName}")
        false
    }
