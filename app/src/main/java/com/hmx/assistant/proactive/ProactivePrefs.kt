package com.hmx.assistant.proactive

import android.content.SharedPreferences
import com.hmx.assistant.core.proactive.TriageConsent

/**
 * Several small states of active capabilities: the time when the function was opened, the last time the screen was locked, the deduplication table (only the hash and time of the notification key, not the notification content, and no original key),
 * The service provider id and model name that the user has agreed to; several sub-switches and the source files of each App; delete those that have not been placed in the summary ([LearnPurges]:
 * The package name, the mark "sensitive category", and those that are single-deleted - random numbers of topics and sentences, days of a certain day, a certain week and a certain month, and the identity of the contact person id.
 * The contact's identity id is a hash calculated from App and the session name, which is the same thing as the hash of the notification key in the deduplication table: no name itself, but not random);
 * Which conversation is today's reminder (conversation id and day). Neither the inbox nor the judgment results are saved;
 * The notification text is only written into that conversation when the user clicks on the reminder (see [NoticeTalks]), not here.
 */
class ProactivePrefs(private val prefs: SharedPreferences) : LearnPurges, AllowRevokes {
    var enabledAtMs: Long
        get() = prefs.getLong(ENABLED_AT, 0L)
        set(v) { prefs.edit().putLong(ENABLED_AT, v).apply() }

    var lastLockedAtMs: Long
        get() = prefs.getLong(LAST_LOCKED_AT, 0L)
        set(v) { prefs.edit().putLong(LAST_LOCKED_AT, v).apply() }

    var dedup: String?
        get() = prefs.getString(DEDUP, null)
        set(v) { prefs.edit().putString(DEDUP, v).apply() }

    fun clearDedup() { prefs.edit().remove(DEDUP).apply() }

    /**
     * The user agrees to send the notification text to which model of which company (it is used for judgment and induction); if he has not agreed, or after turning off the main switch, it will be null.
     * Without it, nothing is posted.
     */
    var consent: TriageConsent?
        get() {
            val provider = prefs.getString(CONSENT_PROVIDER, null) ?: return null
            val model = prefs.getString(CONSENT_MODEL, null) ?: return null
            return TriageConsent(provider, model)
        }
        set(v) {
            val e = prefs.edit()
            if (v == null) e.remove(CONSENT_PROVIDER).remove(CONSENT_MODEL)
            else e.putString(CONSENT_PROVIDER, v.providerId).putString(CONSENT_MODEL, v.model)
            e.commit()
        }

    /** "Sensitive category inference" (health, finance, religion, politics, sexual orientation); default is off. */
    var learnSensitive: Boolean
        get() = prefs.getBoolean(LEARN_SENSITIVE, false)
        set(v) { prefs.edit().putBoolean(LEARN_SENSITIVE, v).commit() }

    /**
     * "News summary of the day": Off by default. The original notification text of App summarized when it is turned on will be encrypted and stored on the local machine (up to two days, see [NoticeJournalFile]);
     * The original text that was saved when closing will be deleted (the sentences that have been summarized and the summarization at all levels will remain). It has its own instructions and will automatically turn on without following the consent of the main switch.
     */
    var learnDigest: Boolean
        get() = prefs.getBoolean(LEARN_DIGEST, false)
        set(v) { prefs.edit().putBoolean(LEARN_DIGEST, v).commit() }

    /** Radical level (see [com.hmx.assistant.core.proactive.LearnLevel]); what is saved is its name, and the default is the most conservative level. */
    var learnLevel: String?
        get() = prefs.getString(LEARN_LEVEL, null)
        set(v) { prefs.edit().putString(LEARN_LEVEL, v).commit() }

    /** The source file is adjusted to "High" App (only the package name); the "Low" one is in [learnOptOut], and the one that is not on both sides is read as "Medium". */
    var learnHigh: Set<String>
        get() = prefs.getStringSet(LEARN_HIGH, null)?.toSet().orEmpty()
        set(v) { prefs.edit().putStringSet(LEARN_HIGH, HashSet(v)).commit() }

    /** The source level is "low" App (only package name): read its notifications, judgments and reminders, but do not generalize from it. Default is empty. */
    var learnOptOut: Set<String>
        get() = prefs.getStringSet(LEARN_OPT_OUT, null)?.toSet().orEmpty()
        set(v) { prefs.edit().putStringSet(LEARN_OPT_OUT, HashSet(v)).commit() }

    /** Today's reminder conversation (see [NoticeTalks]): conversation id, and the day it opened (the local date's epoch day). Not opened as null. */
    var hintTalk: Pair<String, Long>?
        get() {
            val id = prefs.getString(HINT_TALK_ID, null) ?: return null
            return id to prefs.getLong(HINT_TALK_DAY, Long.MIN_VALUE)
        }
        set(v) {
            val e = prefs.edit()
            if (v == null) e.remove(HINT_TALK_ID).remove(HINT_TALK_DAY) else e.putString(HINT_TALK_ID, v.first).putLong(HINT_TALK_DAY, v.second)
            e.apply()
        }

    /** Delete and merge unfinished topics in the topic pool (see [LearnPurges]) in the order noted. */
    override var topicPurges: Set<String>
        get() = ordered(LEARN_PURGE_TOPICS)
        set(v) { prefs.edit().putOrdered(LEARN_PURGE_TOPICS, v).commit() }

    /** For those that have not yet been recorded in the contact list, please write them down in the order they were written down. */
    override var contactPurges: Set<String>
        get() = ordered(LEARN_PURGE_CONTACTS)
        set(v) { prefs.edit().putOrdered(LEARN_PURGE_CONTACTS, v).commit() }

    /** Two copies are placed at once: even if there is no intermediate process, only half will be recorded. */
    override fun addToTopicsAndContacts(mark: String) {
        prefs.edit()
            .putOrdered(LEARN_PURGE_TOPICS, topicPurges - mark + mark)
            .putOrdered(LEARN_PURGE_CONTACTS, contactPurges - mark + mark)
            .commit()
    }

    /**
     * Read them out in the order they are written down. The string collections in preferences are not in order, so they are saved as strings per line ([key] plus [ORDER]), and written together with the collection.
     * When the two things don't match up (the old version that only recognized sets was later changed), if only sets are recognized, there will be no sequence.
     */
    private fun ordered(key: String): Set<String> {
        val set = prefs.getStringSet(key, null)?.toSet().orEmpty()
        val order = prefs.getString(key + ORDER, null)?.split('\n')?.filter { it.isNotEmpty() }.orEmpty()
        return if (order.size == set.size && order.toSet() == set) LinkedHashSet(order) else set
    }

    private fun SharedPreferences.Editor.putOrdered(key: String, v: Set<String>): SharedPreferences.Editor =
        putStringSet(key, HashSet(v)).putString(key + ORDER, v.joinToString("\n"))

    /** Sentences and deletions that have not been finalized at all levels of summary (package name, and single deletion mark: sentence number, day, week, and month). */
    override var digestPurges: Set<String>
        get() = prefs.getStringSet(LEARN_PURGE_DIGEST, null)?.toSet().orEmpty()
        set(v) { prefs.edit().putStringSet(LEARN_PURGE_DIGEST, HashSet(v)).commit() }

    /** If the original notification text has not yet been downloaded, press App to delete (package name). */
    override var journalPurges: Set<String>
        get() = prefs.getStringSet(LEARN_PURGE_JOURNAL, null)?.toSet().orEmpty()
        set(v) { prefs.edit().putStringSet(LEARN_PURGE_JOURNAL, HashSet(v)).commit() }

    /** The user selected "Don't read" and the list file was not written App (only the package name); it will be done at startup ([AllowEdits.replay]). */
    override var allowRevoked: Set<String>
        get() = prefs.getStringSet(ALLOW_REVOKED, null)?.toSet().orEmpty()
        set(v) { prefs.edit().putStringSet(ALLOW_REVOKED, HashSet(v)).commit() }

    companion object {
        const val FILE = "proactive"
        private const val ENABLED_AT = "enabled_at_ms"
        private const val LAST_LOCKED_AT = "last_locked_at_ms"
        private const val DEDUP = "dedup_v2"
        // The key name only says judgment, and what is stored is the agreement shared by judgment and induction.
        private const val CONSENT_PROVIDER = "triage_consent_provider"
        private const val CONSENT_MODEL = "triage_consent_model"
        private const val LEARN_OPT_OUT = "learn_opt_out"
        private const val LEARN_SENSITIVE = "learn_sensitive"
        private const val LEARN_DIGEST = "learn_digest"
        private const val LEARN_LEVEL = "learn_level"
        private const val LEARN_HIGH = "learn_high"
        private const val LEARN_PURGE_TOPICS = "learn_purge_topics"
        /** The order of those remembered (see [ordered]): The key is the key of the collection plus it. */
        private const val ORDER = "_order"
        private const val HINT_TALK_ID = "hint_talk_id"
        private const val HINT_TALK_DAY = "hint_talk_day"
        private const val LEARN_PURGE_CONTACTS = "learn_purge_contacts"
        private const val LEARN_PURGE_DIGEST = "learn_purge_digest"
        private const val LEARN_PURGE_JOURNAL = "learn_purge_journal"
        private const val ALLOW_REVOKED = "allow_revoked"
    }
}
