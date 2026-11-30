package com.hmx.assistant.chat.ui

import com.hmx.assistant.core.agent.QuoteMessage
import com.hmx.assistant.core.agent.AttachedPage
import com.hmx.assistant.R
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.i18n.uiLocale
import com.hmx.assistant.i18n.trPlural

/** The text calculated based on the status on the dialogue page; do not touch the interface, just measure directly. */
object ChatCopy {
    /** Empty conversational greetings, by time period. */
    fun greeting(hour: Int): String = when (hour) {
        in 5..10 -> tr(R.string.chat_greeting_morning)
        in 11..12 -> tr(R.string.chat_greeting_noon)
        in 13..17 -> tr(R.string.chat_greeting_afternoon)
        in 18..22 -> tr(R.string.chat_greeting_evening)
        else -> tr(R.string.chat_greeting_night)
    }

    val EMPTY_PROMPT get() = tr(R.string.chat_empty_prompt)
    /** A value proposition in empty dialogue: explain what MAX can do. */
    val EMPTY_VALUE get() = tr(R.string.chat_empty_value)

    /** The type of built-in example determines which App icon is used on the card. */
    enum class ExampleKind { Web, Follow, GroupChat, Share, Alarm, Schedule }
    data class Example(val kind: ExampleKind, val title: String, val prompt: String, val blurb: String? = null)

    /** Is the interface in Chinese? Promotional cards with Chinese interface use domestic App (Xiaohongshu, WeChat), and other languages ​​use overseas ones. */
    private fun chineseUi(): Boolean = uiLocale().language == "zh"

    /**
     * The promotion card at the top of the empty dialogue is written down here. Every time it is taken according to the current interface language, the current language will be filled in when you click it.
     * Chinese: GitHub star, follow Xiaohongshu, WeChat group summary; other languages: GitHub star, X follow, share MAX with friends.
     * The tasks added by the user are not here, they are in the input box plus panel.
     */
    val promos get() = listOf(
        Example(ExampleKind.Web, tr(R.string.chat_example_github_star_title), tr(R.string.chat_example_github_star), tr(R.string.chat_example_github_star_blurb)),
        Example(ExampleKind.Follow, tr(R.string.chat_example_follow_title), tr(R.string.chat_example_follow), tr(R.string.chat_example_follow_blurb)),
        if (chineseUi()) Example(ExampleKind.GroupChat, tr(R.string.chat_example_group_summary_title), tr(R.string.chat_example_group_summary), tr(R.string.chat_example_group_summary_blurb))
        else Example(ExampleKind.Share, tr(R.string.chat_example_share_title), tr(R.string.chat_example_share), tr(R.string.chat_example_share_blurb)),
    )

    /**
     * Contents for the first initialization of the recommended task (the one in the plus panel). Only used once when the local machine has not been saved.
     * After that, it is the user's own list, which will not be added back due to language changes or upgrades.
     */
    val examples get() = listOf(
        Example(ExampleKind.Alarm, tr(R.string.chat_example_alarms_title), tr(R.string.chat_example_alarms)),
        Example(ExampleKind.Schedule, tr(R.string.chat_example_schedule_title), tr(R.string.chat_example_schedule)),
    )

    fun recommendationSeeds(): List<Pair<String, String>> = examples.map { it.title to it.prompt }

    /**
     * Examples of recommended tasks that were once included but are no longer included: PDF In summary, there are also the three items that were moved to the top promotion card and written down.
     * When upgrading, remove the untouched items from the recommendation list; keep the changed items - that is already the user's own task.
     * It was originally saved according to the interface language at that time, so the original text in each language was compared.
     */
    fun retiredRecommendationSeeds(context: android.content.Context): List<Pair<String, String>> {
        val ids = listOf(
            R.string.chat_example_pdf_title to R.string.chat_example_pdf,
            R.string.chat_example_github_star_title to R.string.chat_example_github_star,
            R.string.chat_example_follow_title to R.string.chat_example_follow,
            R.string.chat_example_group_summary_title to R.string.chat_example_group_summary,
        )
        return com.hmx.assistant.i18n.AppLanguage.entries.mapNotNull { it.tag }.flatMap { tag ->
            val config = android.content.res.Configuration(context.resources.configuration)
            config.setLocale(java.util.Locale.forLanguageTag(tag))
            val res = context.createConfigurationContext(config).resources
            ids.mapNotNull { (t, p) -> runCatching { res.getString(t) to res.getString(p) }.getOrNull() }
        }.distinct()
    }

    /** The title of the top column of the conversation page: fixed is App name; the subtitle says what is being done at the moment. */
    const val APP_TITLE = "MAX"

    /** The name of the dialogue: the first sentence (only the first line is taken, the lines in the attachment are not counted; when only the screen is sent, it is "your current screen"); the empty dialogue is empty. Use it to call conversations in the sidebar. */
    fun title(exchanges: List<Exchange>): String =
        exchanges.firstOrNull { it.goal.isNotBlank() }?.goal?.let(::plainTitle).orEmpty()

    /**
     * How to write a user's words as a title: remove the webpage description ([AttachedPage]), quotation ([QuoteMessage]), the attachment lines (when only attachments are sent, it is "photos", "contract.pdf", etc.) and the screen line (when only the screen is sent, it is "your screen at the moment").
     * Take only the first row.
     */
    fun plainTitle(text: String): String =
        ScreenCopy.plain(AttachmentMessage.plain(QuoteMessage.words(AttachedPage.words(text)))).lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()

    /**
     * The title of the branch: add the localization suffix after the source title (or the first sentence), and the total length shall not exceed [max] words.
     * The source title is cut off, leaving the suffix; it is cut according to the code point, and emoji will not be cut into half.
     */
    fun branchTitle(base: String, suffix: String, max: Int = 24): String {
        val room = (max - suffix.length).coerceAtLeast(0)
        var end = 0
        var taken = 0
        while (end < base.length && taken < room) {
            end += Character.charCount(base.codePointAt(end))
            taken++
        }
        return base.substring(0, end).trimEnd() + suffix
    }

    enum class Tone { Accent, Warn, Ok }

    /** Top column subtitle: This conversation leaves one page running in the background (no tasks are running). */
    val KEPT_PAGE: String get() = tr(R.string.kept_chat_sub)

    /** Top bar subtitle: What are you doing (accent color) or waiting for you (orange); when there is no task running, it is null. [place] is the operating App or website. */
    fun subtitle(ex: Exchange?, place: String?): Pair<String, Tone>? = when (ex?.status) {
        null -> null
        ExchangeStatus.Working -> (if (place.isNullOrBlank()) tr(R.string.chat_working) else tr(R.string.chat_working_on, place)) to Tone.Accent
        ExchangeStatus.WaitingUnlock -> tr(R.string.chat_wait_unlock) to Tone.Warn
        is ExchangeStatus.Queued -> tr(R.string.chat_queued) to Tone.Accent
        is ExchangeStatus.NeedsTakeover, is ExchangeStatus.NeedsInput,
        is ExchangeStatus.NeedsConfirmation, is ExchangeStatus.Paused -> tr(R.string.chat_waiting_for_you) to Tone.Warn
        else -> null
    }

    /** The progress line: when running, it is the progress at the moment, when it stops and waits for you, it is "paused". */
    fun progressLine(ex: Exchange): String =
        if (paused(ex.status)) tr(R.string.chat_paused) else liveLine(ex) ?: tr(R.string.chat_working)

    /** The task stops and waits for you (requiring you to process, answer, agree, unlock, and click continue). */
    fun paused(status: ExchangeStatus): Boolean =
        status is ExchangeStatus.NeedsTakeover || status is ExchangeStatus.NeedsInput ||
            status is ExchangeStatus.NeedsConfirmation || status is ExchangeStatus.Paused || status == ExchangeStatus.WaitingUnlock

    /** The time on the right side of the progress line: "0:24", "12:05", "1:02:03". */
    fun clock(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        val h = s / 3600
        val m = s % 3600 / 60
        val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }

    /** When running, only the most recent steps are listed. The previous harvest line is "There are n steps ahead". Click to see them all. */
    const val VISIBLE_STEPS = 5

    fun earlierSteps(n: Int) = trPlural(R.plurals.chat_earlier_steps, n)

    /** The line of small print below the steps when operating the phone in the background. */
    val BACKGROUND_NOTE get() = tr(R.string.chat_background_note)

    /**
     * The result of an action (effect code in the record → a sentence for people to see). Error codes are only meaningful for development,
     * Those who show it to others will always say "unsuccessful", except those that are confiscated according to the rules ([declinedLabel]). The running process page uses the same statement.
     */
    fun effectLabel(effect: String?): String = when (effect) {
        "changed", "done", "place_changed" -> tr(R.string.result_effective)
        "small_change" -> tr(R.string.effect_small_change)
        "unchanged", "no_effect" -> tr(R.string.result_unchanged)
        "completed" -> tr(R.string.result_completed)
        null, "" -> ""
        else -> declinedLabel(effect) ?: tr(R.string.step_failed)
    }

    /**
     * When writing memories, saving skills, or modifying data, it will be confiscated according to the rules (this is not what the user said personally, it is sensitive, and it is not clear that modifications and deletions are required): This is not a malfunction,
     * Writing "unsuccessful" will make people think that something is bad. Explain the confiscation and the reason; other error codes return null.
     */
    fun declinedLabel(code: String?): String? = when (code) {
        "quote_not_from_user", "content_not_from_user" -> tr(R.string.step_declined_not_said)
        "inference_not_requested" -> tr(R.string.step_declined_not_requested)
        "sensitive" -> tr(R.string.step_declined_sensitive)
        "edit_not_requested" -> tr(R.string.step_declined_not_asked)
        else -> null
    }

    /** After clicking on a step, each thing has one line: what was done, what was done, and the result (do not write when the result is empty). */
    fun actionLine(a: StepAction): String =
        listOfNotNull(a.label, a.target?.takeIf(String::isNotBlank), effectLabel(a.effect).takeIf(String::isNotBlank)).joinToString(" · ")

    fun placeholder(mode: ComposerMode, hasHistory: Boolean): String = when (mode) {
        ComposerMode.Busy -> tr(R.string.chat_placeholder_busy)
        ComposerMode.Answer -> tr(R.string.chat_placeholder_answer)
        ComposerMode.Idle -> if (hasHistory) tr(R.string.chat_placeholder_more) else EMPTY_PROMPT
    }

    /** The center gray text when you can press and hold to speak: tells the person that you can press and hold to speak and click to type; what you speak when the task is running is supplementary information. */
    fun voicePlaceholder(mode: ComposerMode): String = when (mode) {
        ComposerMode.Busy -> tr(R.string.voice_placeholder_busy)
        ComposerMode.Answer -> tr(R.string.voice_placeholder_answer)
        ComposerMode.Idle -> tr(R.string.voice_placeholder_idle)
    }
}
