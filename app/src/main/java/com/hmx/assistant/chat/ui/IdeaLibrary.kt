package com.hmx.assistant.chat.ui

import android.content.Context
import org.json.JSONObject
import java.util.Locale
import kotlin.random.Random

/**
 * Case library of two scroll bars at the bottom of an empty dialog (`assets/chat/empty_ideas.json`). One set for each interface language:
 * The Chinese interface uses the domestic App set (simplified and traditional writing), and other languages use the overseas App set, and the text is in that language.
 * Each package name bound to a specific App will be displayed only after it is installed on the mobile phone. The icon should be the one App that belongs to you.
 */
internal object IdeaLibrary {
    private const val ASSET_PATH = "chat/empty_ideas.json"

    /** A case: scene (eating, drinking, shopping..., only used to stagger similar ones), the name of the package that can receive it (take the first one installed in order), and this sentence. */
    data class Entry(val scene: String, val packages: List<String>, val text: String)

    @Volatile private var cached: JSONObject? = null

    fun load(context: Context, locale: Locale): List<Entry> = runCatching {
        val root = cached ?: JSONObject(context.assets.open(ASSET_PATH).use { it.readBytes().toString(Charsets.UTF_8) }).also { cached = it }
        val (set, key) = setFor(locale)
        val list = root.getJSONArray(set)
        (0 until list.length()).mapNotNull { i ->
            val e = list.getJSONObject(i)
            val texts = e.getJSONObject("text")
            val text = texts.optString(key).ifEmpty { texts.optString(if (set == "zh") "zh-Hans" else "en") }
            val pkgs = e.getJSONArray("packages").let { a -> (0 until a.length()).map(a::getString) }
            text.takeIf { it.isNotEmpty() }?.let { Entry(e.getString("scene"), pkgs, it) }
        }
    }.getOrDefault(emptyList())

    /** Interface language → (which set to use, which text to use). Chinese looks at the writing system or distinguishes between simplified and traditional; the old way of writing Indonesian is in as id. */
    internal fun setFor(locale: Locale): Pair<String, String> {
        val lang = locale.language.let { if (it == "in") "id" else it }
        if (lang == "zh") {
            val hant = locale.script == "Hant" || (locale.script.isEmpty() && locale.country in setOf("TW", "HK", "MO"))
            return "zh" to (if (hant) "zh-Hant" else "zh-Hans")
        }
        return "intl" to lang
    }

    /**
     * Arrange two lines: Each scene is shuffled internally, and one line is taken in turn between scenes (similar ones are not next to each other),
     * One more line for the first line and one line for the second line. [random] Change the dialogue every time. The order is always new.
     */
    internal fun <T> arrange(items: List<T>, scene: (T) -> String, random: Random): List<List<T>> {
        val groups = items.groupBy(scene).values.map { it.shuffled(random).toMutableList() }.shuffled(random)
        val woven = buildList {
            while (groups.any { it.isNotEmpty() }) groups.forEach { g -> if (g.isNotEmpty()) add(g.removeAt(0)) }
        }
        return listOf(woven.filterIndexed { i, _ -> i % 2 == 0 }, woven.filterIndexed { i, _ -> i % 2 == 1 }).filter { it.isNotEmpty() }
    }
}
