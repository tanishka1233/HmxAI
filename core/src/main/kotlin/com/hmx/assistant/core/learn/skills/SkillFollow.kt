package com.hmx.assistant.core.learn.skills

import com.hmx.assistant.core.learn.knowledge.SiteMatch
import com.hmx.assistant.core.learn.knowledge.SkillPlaces
import com.hmx.assistant.core.screen.observation.Place
import com.hmx.assistant.core.screen.observation.PlaceKind
import com.hmx.assistant.core.run.record.RunEvent
import com.hmx.assistant.core.tool.ToolIndex
import com.hmx.assistant.core.tool.Verb
import com.hmx.assistant.core.tool.argStr
import com.hmx.assistant.core.tool.parseArgs
import com.hmx.assistant.core.tool.placeAfter
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObject

/**
 * Which personal skills did I follow during this run? Using `skill_read` to read only means that you have read it, and the result should be recorded in the skill that was actually followed (#569):
 *
 * 1. Successful actions after reading (click, enter, open App, open web pages, run commands..., see [ACTION_VERBS]); those who answer or give up after reading will not be counted.
 * 2. When the skill header is written with App or website, the result of the same successful action must be able to confirm that it was executed in one of the places.
 *
 * All calculations are based on what actually happened in the running records, and the model does not need to declare it by itself. It’s better to admit it less: I didn’t recognize it but I didn’t remember it this time. If you admit it wrong, good skills will be deactivated.
 */
object SkillFollow {
    /** [places] Give a description of the skill App and website; if you don’t know the skill, it will be null, and it will be counted as if it is not written. */
    fun followed(events: List<RunEvent>, used: List<RunEvent.SkillUsed>, tools: ToolIndex, places: (String) -> SkillPlaces?): Set<String> =
        used.groupBy { it.name }.filter { (name, reads) ->
            val readAt = reads.minOf { it.atMs }
            actedAfter(events, readAt, tools, places(name) ?: SkillPlaces())
        }.keys

    private fun actedAfter(events: List<RunEvent>, at: Long, tools: ToolIndex, places: SkillPlaces): Boolean {
        val domains = places.domains.toList()
        return events.filterIsInstance<RunEvent.ToolResult>().any { result ->
            val verb = tools.verb(result.tool)
            if (result.atMs <= at || verb !in ACTION_VERBS) return@any false
            val content = parseArgs(result.resultJson)
            if (content["ok"] != JsonPrimitive(true)) return@any false
            if (!places.declared) return@any true
            val place = actionPlace(verb, content) ?: return@any false
            when (place.kind) {
                PlaceKind.App -> place.name in places.packages
                PlaceKind.Site -> SiteMatch.score(place.name, domains) != null
                else -> false
            }
        }
    }

    private fun actionPlace(verb: Verb?, content: JsonObject): Place? {
        content.argStr("actionApp")?.let { return Place.app(it) }
        content.argStr("actionSite")?.let { return Place.site(it) }
        if (verb == Verb.LaunchApp) {
            val opened = content["opened"] as? JsonObject
            opened?.takeUnless { it["picker"] == JsonPrimitive(true) || it["needsUser"] == JsonPrimitive(true) }
                ?.argStr("package")?.let { return Place.app(it) }
        }
        if (verb != Verb.LaunchApp && verb != Verb.Navigate &&
            (content["effect"] as? JsonObject)?.argStr("kind") == "place_changed") return null
        return placeAfter(verb, content)
    }
}
