package com.hmx.assistant.settings.ui

import androidx.annotation.StringRes
import java.text.Normalizer

/** The search jumps to the model subpage. */
enum class SettingsModelRoute { Usage, Speech, Voice, CallMode, VoiceServices, Image, Video }

/** Where to go after clicking on the search results: a subpage in the settings (optional to locate an item within the page), or a page and pop-up window opened outside the settings. */
internal sealed interface SettingsDestination {
    data class Page(val page: SettingsPage, val item: String? = null) : SettingsDestination
    data object Models : SettingsDestination
    data class ModelRoute(val route: SettingsModelRoute) : SettingsDestination
    data object Plans : SettingsDestination
    data object Files : SettingsDestination
    data object Personal : SettingsDestination
    data object Personas : SettingsDestination
    data object Memory : SettingsDestination
    data object AutoArchive : SettingsDestination
    data object Proxy : SettingsDestination
    data object WebSearch : SettingsDestination
    data object Quit : SettingsDestination
    data object About : SettingsDestination
}

/** An entrance that only appears when a certain ability or switch is on; corresponds one-to-one with the display conditions of the corresponding row in the settings. */
internal enum class SettingsRequirement {
    /** The system version is sufficient for the built-in assistant ("Recovery and Repair" and "Compatibility Self-Test"). */
    Recovery,
    /** This phone supports files and computing environments. */
    Sandbox,
    /** External MCP server settings imported. */
    McpServers,
    /** You have su on your phone. */
    Root,
    /** Developer options available only for debug and performance test versions. */
    Developer,
    /** "Personal Assistant as First Screen" is open. */
    PersonalStart,
    Personas,
    Memory,
    /** The subpage routing under the model is accessed. */
    ModelSubPages,
    /** Android Real-time task notifications for 16+. */
    LiveTaskUpdates,
}

/**
 * A search item: stable [id], clicked [destination], string resource of title and its location (group name, parent page),
 * and synonymous option resources for auxiliary matching ([aliases]). Only the resource number is saved. When displaying and matching, the words are taken according to the current interface language. There is no need to rebuild when changing languages.
 */
internal data class SettingsSearchEntry(
    val id: String,
    val destination: SettingsDestination,
    @StringRes val title: Int,
    val path: List<Int> = emptyList(),
    val requires: SettingsRequirement? = null,
    val aliases: List<Int> = emptyList(),
)

/** What an entry looks like after changing to the current language: [path] is a line connected by "Group › Parent Page". */
internal data class SettingsSearchItem(
    val entry: SettingsSearchEntry,
    val title: String,
    val path: String,
    val aliases: List<String> = emptyList(),
)

/** A hit: the interval to be highlighted in the title and position (the subscript points to the original text). */
internal data class SettingsSearchHit(
    val item: SettingsSearchItem,
    val titleMatches: List<IntRange>,
    val pathMatches: List<IntRange>,
)

/**
 * Matching and sorting: The query is divided into words by blanks, and each word must appear in the title, position or synonyms.
 * Sort to see where each word falls: at the beginning of the title, at the beginning of a word in the title, in the middle of the title, only in position, only in synonyms, and so on;
 * At the same time, the shortest time-sharing titles come first, and then follow the registration order.
 * Before comparison, remove the additional symbols on uppercase and lowercase letters and Latin letters (you can also find them in Vietnamese, Turkish, and Spanish-Portuguese without tones), and compare other texts as they are.
 */
internal object SettingsSearch {
    fun search(items: List<SettingsSearchItem>, query: String): List<SettingsSearchHit> {
        val words = fold(query).split(WHITESPACE).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        return items.mapNotNull { item -> score(item, words) }
            .sortedWith(compareBy<Pair<SettingsSearchHit, Int>> { it.second }.thenBy { it.first.item.title.length })
            .map { it.first }
    }

    private fun score(item: SettingsSearchItem, words: List<String>): Pair<SettingsSearchHit, Int>? {
        val title = fold(item.title)
        val path = fold(item.path)
        val aliases = item.aliases.map(::fold)
        var total = 0
        for (w in words) {
            val at = title.indexOf(w)
            total += when {
                at == 0 -> 0
                at > 0 && wordStartIn(title, w) -> 1
                at > 0 -> 2
                path.contains(w) -> 3
                aliases.any { it.contains(w) } -> 4
                else -> return null
            }
        }
        return SettingsSearchHit(item, ranges(title, words), ranges(path, words)) to total
    }

    private fun wordStartIn(text: String, word: String): Boolean {
        var at = text.indexOf(word)
        while (at >= 0) {
            if (at == 0 || !text[at - 1].isLetterOrDigit()) return true
            at = text.indexOf(word, at + 1)
        }
        return false
    }

    /** [words] Every occurrence of [text] in [text], overlapping or connected ones are merged into one paragraph. */
    private fun ranges(text: String, words: List<String>): List<IntRange> {
        val found = buildList {
            for (w in words) {
                var at = text.indexOf(w)
                while (at >= 0) {
                    add(at until at + w.length)
                    at = text.indexOf(w, at + 1)
                }
            }
        }.sortedBy { it.first }
        val merged = mutableListOf<IntRange>()
        for (r in found) {
            val last = merged.lastOrNull()
            if (last != null && r.first <= last.last + 1) merged[merged.lastIndex] = last.first..maxOf(last.last, r.last)
            else merged += r
        }
        return merged
    }

    /** Fold it word by word into lowercase and remove the additional symbols of Latin letters; the length remains unchanged, and the hit subscript can be used directly on the original text. */
    fun fold(text: String): String = buildString(text.length) { for (c in text) append(foldChar(c)) }

    private fun foldChar(c: Char): Char {
        if (c == 'đ' || c == 'Đ') return 'd'
        if (c == 'ı') return 'i'
        val base = Normalizer.normalize(c.toString(), Normalizer.Form.NFD)
        val stripped = if (base.length > 1 && base[0].code < LATIN_END && base.drop(1).all { Character.getType(it) == Character.NON_SPACING_MARK.toInt() }) base[0] else c
        return stripped.lowercaseChar()
    }

    private const val LATIN_END = 0x0250
    private val WHITESPACE = Regex("\\s+")
}
