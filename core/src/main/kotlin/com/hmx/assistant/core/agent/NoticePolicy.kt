package com.hmx.assistant.core.agent

import com.hmx.assistant.core.safety.guard.DIAGNOSTIC_VERBS
import com.hmx.assistant.core.screen.observation.Place
import com.hmx.assistant.core.screen.observation.PlaceKind
import com.hmx.assistant.core.prompt.Feedback
import com.hmx.assistant.core.tool.Verb

/** After a tool results, click on the reference materials it looks for. */
internal sealed interface KnowledgeLookup {
    /** Information for frontend App. */
    data class App(val pkg: String) : KnowledgeLookup
    /** Website information; [host] has been lowercase and removed www. Each site is only found when entering for the first time. */
    data class Site(val host: String) : KnowledgeLookup
}

/**
 * What follows the result of a tool: which description to accompany the attached picture, and which reference material to look for wherever you go. Pure function.
 */
internal object NoticePolicy {
    /** Look at the interface on the web page, read the page, open the web page: you have arrived at the site. */
    private val SITE_RESULT_VERBS = setOf(Verb.Observe, Verb.ListElements, Verb.Navigate, Verb.ReadPage)

    /** The description of the attached picture; [offScreen] is true, which means that it is an image file read by a tool that does not move the screen, not a screen image. */
    fun imageNote(verb: Verb?, offScreen: Boolean): String = when {
        // Looking back at the reissued picture, I put it here. It is a new picture for cropping.
        verb == Verb.ViewPastScreens -> Feedback["recalled_note"]
        offScreen -> Feedback["file_image_note"]
        verb in DIAGNOSTIC_VERBS -> Feedback["screenshot_note"]
        // The screen automatically attached after the action is successful; only it is the latest, earlier screens will be replaced with placeholders that can be viewed back.
        else -> Feedback["action_frame_note"]
    }

    /**
     * Reference materials to look for after arriving at [place]: after looking at an interface of App, look for this one App; after looking at the interface on a web page, reading a page, or opening a web page, look for this site by its domain name.
     * Whether the same site has already been found is logged by the caller. [ok] indicates whether the call was successful or not.
     */
    fun knowledgeAfter(verb: Verb?, place: Place?, ok: Boolean): List<KnowledgeLookup> = when {
        place == null -> emptyList()
        // Look at the interface, column elements, or open a App: and get to that App to find its information. If it is not in the opening top 3 when it is opened, add it here (the same copy will not be injected repeatedly).
        place.kind == PlaceKind.App && (verb == Verb.Observe || verb == Verb.ListElements || verb == Verb.LaunchApp) -> listOf(KnowledgeLookup.App(place.name))
        place.kind == PlaceKind.Site && verb in SITE_RESULT_VERBS && ok -> listOf(KnowledgeLookup.Site(place.name.lowercase().removePrefix("www.")))
        else -> emptyList()
    }
}
