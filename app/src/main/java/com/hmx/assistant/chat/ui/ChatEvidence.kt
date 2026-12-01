package com.hmx.assistant.chat.ui

import com.hmx.assistant.R
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.i18n.trPlural
import com.hmx.assistant.core.run.record.RunEvent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * The answers and evidence text on the result card are only taken from here. The new answer does not have a basis section (the source is found in the evidence ledger by the code, see [evidenceSource]);
 * The "Based:" section written by the model itself at the end of the old running records and conversation files is still removed. [evidence] Just use it if you give it.
 */
fun answerParts(answer: String, evidence: String? = null): Pair<String, String?> =
    evidence?.trim()?.takeIf { it.isNotEmpty() }?.let { answer.trim() to it } ?: splitEvidence(answer)

/**
 * The source of the answer: the App or website ([place], null if you don’t know), the relevant screen number, and the step-by-step explanation ([items], "Step 3 · 12306 · Train Query").
 * Take it from the running record: if there is a source of code recorded (sources event), use it; for old records, use the last step where the screen was saved.
 */
data class EvidenceSource(val place: String?, val screenshots: List<Int>, val items: List<String> = emptyList())

/** See [EvidenceSource];[appLabel] Replace the package name with App, and the website and URL will display the domain name. */
fun evidenceSource(events: List<RunEvent>, appLabel: (String) -> String = { it }): EvidenceSource {
    events.filterIsInstance<RunEvent.Sources>().lastOrNull()?.items?.takeIf { it.isNotEmpty() }?.let { list ->
        fun where(p: String?) = p?.let { placeLabel(it, appLabel) }
        val items = list.map { s -> listOfNotNull(tr(R.string.step_number, s.step), where(s.place), s.title).joinToString(" · ") }
        return EvidenceSource(list.asReversed().firstNotNullOfOrNull { where(it.place) }, list.flatMap { it.mediaIds }.distinct(), items)
    }
    val shots = events.filterIsInstance<RunEvent.Media>()
    val lastStep = shots.maxOfOrNull { it.step } ?: return EvidenceSource(null, emptyList())
    val final = shots.filter { it.step == lastStep }
    val place = shots.lastOrNull { it.place != null }?.place?.let { if (it.startsWith(SITE_PREFIX) || it.startsWith(LEGACY_SITE_PREFIX)) it.removePrefix(if (it.startsWith(SITE_PREFIX)) SITE_PREFIX else LEGACY_SITE_PREFIX) else appLabel(it) }
    return EvidenceSource(place, final.map { it.mediaId }.distinct())
}

/** In the running record, the "place" of the webpage screen is written as "website <domain name>". */
internal const val SITE_PREFIX = "Site "
internal const val LEGACY_SITE_PREFIX = "网站 "

/** In the source: "website domain name" and the URL display domain name, the package name is replaced with App name, and other (commands, files) remain unchanged. */
private fun placeLabel(place: String, appLabel: (String) -> String): String = when {
    place.startsWith(SITE_PREFIX) -> place.removePrefix(SITE_PREFIX)
place.startsWith(LEGACY_SITE_PREFIX) -> place.removePrefix(LEGACY_SITE_PREFIX)
    place.startsWith("http://") || place.startsWith("https://") -> runCatching { java.net.URI(place).host }.getOrNull() ?: place
    com.hmx.assistant.core.tool.PACKAGE_NAME_RE.matches(place) -> appLabel(place)
    else -> place
}

/** The "Source" line: "Source · 12306 · 2 screenshots"; omit that paragraph if there is no place or screenshots. */
fun sourceLabel(source: EvidenceSource?): String = listOfNotNull(
    tr(R.string.source_label), source?.place, source?.screenshots?.size?.takeIf { it > 0 }?.let { trPlural(R.plurals.screenshots, it) },
).joinToString(" · ")

/**
 * Break the answer into "conclusion" and "basis". In old running records and conversation files, the last line of the answer begins with "Based on:";
 * The model may not necessarily follow the instructions, so "evidence/source" and the situation written after the end of the sentence are also considered, and everything after that is considered as the basis.
 * If you don't recognize it, the entire paragraph will be the conclusion, and you won't put "source" below the answer.
 */
fun splitEvidence(answer: String): Pair<String, String?> {
    val m = EVIDENCE.find(answer) ?: return answer.trim() to null
    val evidence = answer.substring(m.range.last + 1).trim()
    val main = answer.substring(0, m.range.first + m.groupValues[1].length).trim()
    if (evidence.isEmpty() || main.isEmpty()) return answer.trim() to null
    return main to evidence
}

// After punctuation at the beginning of a paragraph or at the end of a sentence, prefixes such as **, #, - etc. of markdown can be used
private val EVIDENCE = Regex("""(^|\n|[。.!！?？]\s*)[\s*#>\-]*\**(?:依据|证据|来源)\**\s*[:：]\**""")
