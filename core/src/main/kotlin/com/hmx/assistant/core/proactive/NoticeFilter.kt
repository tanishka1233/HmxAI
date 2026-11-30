package com.hmx.assistant.core.proactive

/** [NoticeFilter.decide] Conclusion: Keep it, or why throw it away. */
enum class NoticeDecision {
    Keep,
    /** Not in App checked by the user. */
    NotWhitelisted,
    /** MAX Notifications from myself (various installation packages) will not be accepted even if I check the box. */
    SelfPackage,
    /** App is disabled in Application Access. */
    AppBlocked,
    Ongoing,
    GroupSummary,
    ForegroundService,
    NotClearable,
    /** Categories such as progress, playback control, background services, incoming calls, alarm clock, navigation, and stopwatch. */
    Category,
    /** Both title and body are empty. */
    Blank,
    /** Authentication secrets must never reach the inbox, journal or models. */
    AuthenticationSecret,
}

/**
 * Notification filtering: pure function, first look at the package name (whitelist → self → application access disabled), then check the notification characteristics, and finally check whether there is any content.
 * The package name level ([decidePackage] is done before reading the notification content: notifications that are not in the whitelist will not even read the content.
 */
object NoticeFilter {
    const val SELF_PREFIX = "com.hmx.assistant"
    const val TITLE_MAX = 200
    const val TEXT_MAX = 2_000
    const val MESSAGES_MAX = 20

    /** Category not to be collected (same value as android.app.Notification.CATEGORY_*). */
    val DROPPED_CATEGORIES = setOf("progress", "transport", "service", "call", "alarm", "navigation", "stopwatch")

    /** MAX Own packages: official version, .dev, .dev.test, etc. all count. */
    fun isSelf(packageName: String): Boolean = packageName.startsWith(SELF_PREFIX)

    /** Only look at the package name level; [blocked] is the package name disabled in "Application Access". */
    fun decidePackage(packageName: String, whitelist: Set<String>, blocked: Set<String>): NoticeDecision = when {
        packageName !in whitelist -> NoticeDecision.NotWhitelisted
        isSelf(packageName) -> NoticeDecision.SelfPackage
        packageName in blocked -> NoticeDecision.AppBlocked
        else -> NoticeDecision.Keep
    }

    /** The conclusion of the whole article. [record] should have passed [sanitize], and titles with only control characters are also considered empty. */
    fun decide(record: NoticeRecord, whitelist: Set<String>, blocked: Set<String>): NoticeDecision {
        val byPackage = decidePackage(record.packageName, whitelist, blocked)
        if (byPackage != NoticeDecision.Keep) return byPackage
        return when {
            LearnText.sensitive(listOf(record.title, record.text, record.messages.joinToString(" ") { it.text }).joinToString(" ")) -> NoticeDecision.AuthenticationSecret
            record.ongoing -> NoticeDecision.Ongoing
            record.groupSummary -> NoticeDecision.GroupSummary
            record.foregroundService -> NoticeDecision.ForegroundService
            !record.clearable -> NoticeDecision.NotClearable
            record.category in DROPPED_CATEGORIES -> NoticeDecision.Category
            record.title.isBlank() && record.text.isBlank() -> NoticeDecision.Blank
            else -> NoticeDecision.Keep
        }
    }

    /** Cleaning: Remove control characters, bidirectional text control characters and invisible format characters, merge blanks into one space, and truncate according to length; only the most recent [MESSAGES_MAX] messages will be retained. */
    fun sanitize(record: NoticeRecord): NoticeRecord = record.copy(
        title = clean(record.title, TITLE_MAX),
        conversationTitle = record.conversationTitle?.let { clean(it, TITLE_MAX) }?.ifBlank { null },
        text = clean(record.text, TEXT_MAX),
        messages = record.messages
            .map { m -> m.copy(sender = m.sender?.let { clean(it, TITLE_MAX) }?.ifBlank { null }, text = clean(m.text, TEXT_MAX)) }
            .filter { it.text.isNotBlank() }
            .takeLast(MESSAGES_MAX),
    )

    private val BIDI = Regex("[\\u202A-\\u202E\\u2066-\\u2069\\u200E\\u200F\\u061C]")
    // Invisible formatting characters: soft hyphens, Mongolian vowel separators, word connectors to invisible operators. Being sandwiched between the closing tag makes it look less like a tag;
    // Together with the bidirectional control characters, remove them before merging whitespace (U+180E is still considered a space on some platforms). U+200C / U+200D Do not use: emoji and some text.
    private val INVISIBLE = Regex("[\\u00AD\\u180E\\u2060-\\u2064]")
    // No need (?U): Android's built-in regular engine (ICU) does not recognize this switch and throws an exception as soon as it is loaded; here, the whitespace characters of Unicode are listed directly.
    // JVM on PC has the same result as on Android. \p{Z} are various spaces and line and paragraph separators, plus zero-width spaces and BOM.
    private val SPACES = Regex("[\\s\\p{Z}\\u200B\\uFEFF]+")

    internal fun clean(s: String, max: Int): String {
        val noControl = buildString(s.length) { s.forEach { append(if (Character.isISOControl(it)) ' ' else it) } }
        val collapsed = SPACES.replace(INVISIBLE.replace(BIDI.replace(noControl, ""), ""), " ").trim()
        return cap(collapsed, max)
    }

    /**
     * The display name of App should be collected before showing it to the model. The name is the one that App wrote in the installation package (a third-party word), but we wrote it outside the untrusted mark.
     * Use it as your own tag: clean, cut to [APP_NAME_MAX] characters, and remove symbols that can create marks and structures (angle brackets, square brackets, curly brackets, quotation marks, backtick marks,
     * colon, comma, semicolon). This just makes it unable to match the format of our input, but does not make it credible - the words in the name are still there.
     */
    fun appName(raw: String): String =
        clean(buildString(raw.length) { for (ch in raw) append(if (ch in APP_NAME_MARKUP) ' ' else ch) }, APP_NAME_MAX)

    /** Same as above; if it is empty after collecting it (the names are all symbols), use [packageName] to top it, leaving no empty tag. */
    fun appName(raw: String, packageName: String): String = appName(raw).ifEmpty { packageName }

    const val APP_NAME_MAX = 40
    // Character-by-character comparison, no regularization required: This class must be loaded every time a notification comes. Android's built-in regularization engine is more picky about writing than JVM on computers (see SPACES's comments below),
    // A writing method that works fine on a computer may throw an exception as soon as it is loaded on a mobile phone.
    private const val APP_NAME_MARKUP = "<>[]{}\"'`:：,，;；"

    /** To within [max] UTF-16 units, do not cut the agent in half. */
    internal fun cap(s: String, max: Int): String {
        if (s.length <= max) return s
        val end = if (Character.isHighSurrogate(s[max - 1])) max - 1 else max
        return s.substring(0, end)
    }
}
