package com.hmx.assistant.core.proactive

/**
 * All the adjustable numbers "summarized from notifications" are concentrated here. They are all tentative: first use the real machine to see if the saved stuff looks good, and then make changes.
 */
object LearnTuning {
    // ----Collect and send----
    /** The maximum number of events that can be kept in the memory (the oldest ones that have been summarized are discarded first when it is full). */
    const val BUFFER_CAP = 200
    /** There are at most a few items in a batch (there is only one App, the oldest one is sent first). */
    const val BATCH_MAX = 12
    /** When a App has accumulated so many items that have not been summarized, it is time to post them. */
    const val DUE_COUNT = 12
    /** Or the oldest one that has not been summarized has been so long (only read when something happens, not from time to time). */
    const val DUE_AGE_MS = 30 * 60_000L
    /** The maximum length of time to wait for a request. */
    const val TIMEOUT_MS = 30_000L
    /**
     * After a batch is not summarized, how long will it take to wait before issuing the next batch: it will be extended step by step according to the number of consecutive failures, and then it will be the last level (the same set of duration is used for judgment).
     * Unscheduled: Even after arriving at a certain time, you have to wait for the next thing to happen before watching.
     */
    val FAILURE_HOLD_MS: List<Long> = listOf(2 * 60_000L, 5 * 60_000L, 15 * 60_000L, 30 * 60_000L)

    /** How long to wait after the [failures]th consecutive failure (starting from 1). */
    fun failureHoldMs(failures: Int): Long = FAILURE_HOLD_MS[(failures - 1).coerceIn(0, FAILURE_HOLD_MS.lastIndex)]

    /** How long should the title and body of the notification sent to the model be cut off? */
    const val TITLE_MAX = 120
    const val TEXT_MAX = 200
    /**
     * The same notification (same key) and the same text, if it appears again after being quiet for so long, it will be considered a new one. Chat App will resend the same notification every time.
     * That's not new; but the same sentence sent the next day (daily greetings, fixed service reminders) is new, and the topics and contacts rely on it to "appear for several days."
     * Half a day: Much longer than the interval between repeated resends of a notification, and shorter than "once a day". The summary buffer is calculated from the latest occurrence (those that have been retransmitted are not counted);
     * The original text of the notification is counted from the last time it was written down (there is no place to note "last occurrence").
     */
    const val REPEAT_WINDOW_MS = 12 * 3_600_000L
    /** In the message list of a notification, summarize the most recent ones that you have seen this time (new ones first). */
    const val NEW_LINES_MAX = 5

    // ----Reply to verification----
    /** The maximum number of existing topics that can be shown to the model in one request (in order of intensity × retention from high to low). */
    const val EXISTING_MAX = 30
    /** A maximum of a few replies can be recognized at one time. */
    const val SIGNALS_MAX = 8
    /** The longest topic name (UTF-16 units). */
    const val LABEL_MAX = 24
    /** The topic name is not allowed to have such a long string of numbers (order number, phone number, verification code, etc.). */
    const val DIGIT_RUN_MAX = 5

    // ---- Topic pool ----
    /** How many different days can be recorded under each App (only the most recent one is kept). */
    const val DAYS_PER_APP = 60
    /** The maximum number of App evidences for a topic can be recorded (the one that has not appeared for the longest time App will be lost). */
    const val APPS_PER_TOPIC = 20
    /** The user clicks on it once, and the intensity increases by how much. */
    const val OPENED_BONUS = 0.5
    /** When the user crosses it out once, the intensity is reduced by how much (the intensity is not less than 0). */
    const val DISMISSED_PENALTY = 0.25
    /** The time scale of forgetting: S = so many days × (1 + intensity); the more often something is confirmed, the slower it is forgotten (Ebbinghaus / MemoryBank idea). */
    const val STABILITY_DAYS = 7.0
    /** Keep exp(-Δt / S) If the number is lower than this number, it will be discarded during the next sorting. */
    const val FORGET_BELOW = 0.1
    /** How many topics can be kept in the topic pool at most; if there are more, the ones with the lowest strength × retention will be discarded first. */
    const val POOL_CAP = 300
    /** It is considered "established" if it has appeared on at least a few different days. */
    const val ESTABLISHED_DAYS = 2

    // ---- Contacts and Relationships ----
    /**
     * How to calculate contact identity (see [ContactIdentity]): only look at the session name. It has been verified on the real machine that the notification button is not one for each conversation - some chat App notifications id
     * They are added upwards, and the same group will change its key every once in a while; if the key is included, one more contact will be added every time the key is changed in the same group, and no one can save enough days.
     */
    val CONTACT_ID = ContactIdStrategy.Title
    /** You can reply to up to several contacts at a time. */
    const val CONTACTS_MAX = 6
    /** The longest display name (UTF-16 units). */
    const val CONTACT_NAME_MAX = 40
    /** How many different days can be recorded for each contact at most (only the most recent ones are retained; tickets of each type and relationship are also recorded on a day-by-day basis, and only this many are retained). */
    const val CONTACT_DAYS = 60
    /** Each contact can be connected to a maximum of several topics (if there are more, the earliest one will be lost). */
    const val CONTACT_TOPICS = 12
    /** A contact is considered "established" if it has appeared on at least several different days. */
    const val CONTACT_ESTABLISHED_DAYS = 3
    /** To display a guessed relationship, you must have cast it on at least a few different days. */
    const val RELATION_MIN_DAYS = 2
    /** The maximum number of contacts will be retained; if there are more, the ones with the lowest strength × retention will be discarded first (those with relationships set up by the user will not be discarded). */
    const val CONTACT_CAP = 300
    /** The maximum number of topic names that will be "no longer recorded" after deletion can be remembered (the oldest ones will be discarded if there are more). */
    const val TOPIC_BLOCKED_CAP = 500
    /** The maximum number of merged topic names can be remembered (the oldest one will be lost if there are more; see [TopicPool.merge]). */
    const val TOPIC_MERGED_CAP = 500
    /** The maximum number of "no longer recorded" identities id can be recorded (the oldest one will be lost if there are more). */
    const val CONTACT_BLOCKED_CAP = 500

    // ---- Summary of the day's news: Level 1, segmented summary ----
    /** A batch of at most several paragraphs of notification original text (there is only one App, the oldest one is sent first). Bigger than a batch of summarizing topics: just a few sentences here. */
    const val NOTES_BATCH_MAX = 20
    /** Once a App has accumulated so many paragraphs that have not been summarized, it’s time to post them. */
    const val NOTES_DUE_COUNT = 20
    /** Or the oldest section has passed so long (only read when something happens, not from time to time). */
    const val NOTES_DUE_AGE_MS = 2 * 3_600_000L
    /** You can only recognize a few sentences at most in one reply. */
    const val NOTES_MAX = 10
    /** What is the longest sentence (UTF-16 units). On a real machine, 120 is too short: the only discussion left in a group is "talking about so-and-so", and it is necessary to leave out who said what and what the conclusion was. */
    const val NOTE_MAX = 240
    /** If the number in a sentence exceeds this many digits, replace it with "..." (bill number, card number, phone number; amount and date are short, keep them). */
    const val NOTE_DIGIT_RUN_MAX = 6
    /** How many days should be left for the segmented summary (used before the weekly summary is completed). */
    const val NOTES_KEEP_DAYS = 8L

    // ---- News summary of the day: Level 2, summary of the day ----
    /** The maximum number of sentences that can be summarized in sections in one request (if there are more, only the latest ones will be included). */
    const val DAY_NOTES_MAX = 60
    /** Summarize the maximum number of sentences that day and the length of each sentence. */
    const val DAY_LINES_MAX = 15
    const val DAY_LINE_MAX = 300
    /**
     * What is the longest summary of a summary (day, week, month): it is mainly [BRIEF_MAX_CJK] characters in Chinese, Japanese and Korean characters, and one word in other characters takes up several letters.
     * Relax to [BRIEF_MAX]. If it exceeds the limit, it will be cut off.
     */
    const val BRIEF_MAX_CJK = 50
    const val BRIEF_MAX = 120
    /** How many days should be reserved for daily summarization (used for weekly and monthly summarization). */
    const val DAYS_KEEP = 35L
    /**
     * When today is not over yet, when will the summary of the day "so far" be automatically done (the user does not have to click on it): the newly written sentences after the last one will be at least
     * [TODAY_AUTO_MIN_NOTES] sentences, and either there are already [TODAY_AUTO_READY_NOTES] sentences, or the earliest one among them, etc.
     * [TODAY_AUTO_WAIT_MS]; at least [TODAY_AUTO_INTERVAL_MS](only three or four times a day, so as not to spend budget on repeated rewrites) away from the previous one.
     * Like everything else, I only look at it when something happens, there is no timer.
     */
    const val TODAY_AUTO_MIN_NOTES = 2
    const val TODAY_AUTO_READY_NOTES = 5
    const val TODAY_AUTO_WAIT_MS = 2 * 3_600_000L
    const val TODAY_AUTO_INTERVAL_MS = 4 * 3_600_000L
    /** How many times can you try to sum up the same day in one process at most (don’t keep trying if you can’t understand the reply). */
    const val DAY_TRIES_MAX = 3

    // ---- Summary of the day's news: Level 3 (week), Level 4 (month) ----
    /** The maximum number of words that can be added to the sentences at the next level in a request; if more words are exceeded, each copy will be taken in turn, and each copy will be kept at the front. */
    const val SPAN_INPUT_CHARS = 16_000
    /** Summarize the maximum number of sentences for the week and month, and the length of each sentence. */
    const val SPAN_LINES_MAX = 20
    const val SPAN_LINE_MAX = 300
    /** How long to wait for weekly and monthly summary requests: The input is much longer than other batches, and 30 seconds is not enough for slower models to finish reading. */
    const val SPAN_TIMEOUT_MS = 90_000L
    /** How many days are left in the weekly summary (26 weeks). */
    const val WEEKS_KEEP_DAYS = 182L
    /** How many days are left in the month (two years). */
    const val MONTHS_KEEP_DAYS = 730L
    /** The summary of the same week (same month) can be tried at most several times in one process. */
    const val SPAN_TRIES_MAX = 3

    const val DAY_MS = 86_400_000L
}
