package com.hmx.assistant.core.frontdesk

/** The longest progress line in the front desk has so many words, which exceeds truncation; you can understand it at a glance/listen, and the details should not be included in the first place. */
const val DESK_LINE_MAX_CHARS = 40

/** The upper limit of the text of the task results handed to the front desk: When returning to the real-time model, the protocol frame has a total length limit on the tool results, leaving a margin for the outer packaging. */
const val DESK_RESULT_MAX_CHARS = 1_800

/**
 * When adding history, the most recent MAX sentence (mostly the complete result of the conversation that was just written) can contain at most this many words: when the user looks at the full text and asks "What is Article 8?"
 * The model of the reply must also be visible, otherwise it will be like MAX forgetting what he just said. Earlier photo [DESK_RESULT_MAX_CHARS] cut.
 */
const val DESK_SEED_LATEST_MAX_CHARS = 12_000

/** Coordinate form: Common interface tree/click positions [x, y], (x, y) and their full-width variants; bounds are two adjacent pairs, peeled one by one. */
private val COORDINATE_PATTERN = Regex("""[\[\(（【]\s*\d+\s*[,，、]\s*\d+\s*[\]\)）】]""")

/**
 * A paragraph in quotation marks: details such as schedule title, contact name, and message content are usually quoted and the entire paragraph is stripped off. [] is also stripped according to quotation marks (non-numeric form).
 * Half-width single quotation marks are also apostrophes in English (don't, it's): only those that are neither preceded nor followed by letters and numbers are considered quotation marks, and they do not move within words.
 */
private val QUOTED_PATTERN = Regex(
    """「[^」]*」|『[^』]*』|《[^》]*》|【[^】]*】|"[^"]*"|“[^”]*”|‘[^’]*’|(?<![\p{L}\p{N}])'[^']*'(?![\p{L}\p{N}])""",
)

private val WHITESPACE_RUN = Regex("""\s+""")

/** Peel off details such as coordinates and titles wrapped in quotation marks, and close the stripped white space. */
fun stripDetails(text: String): String =
    WHITESPACE_RUN.replace(COORDINATE_PATTERN.replace(QUOTED_PATTERN.replace(text, ""), ""), " ").trim()

/** A sentence of progress description becomes a line in the front desk: stripping details and cutting off to [DESK_LINE_MAX_CHARS] words; when stripping is finished and there are no words, it is null. */
fun deskLine(narration: String?): String? =
    narration?.let { stripDetails(it).take(DESK_LINE_MAX_CHARS) }?.ifBlank { null }
