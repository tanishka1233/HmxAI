package com.hmx.assistant.core.screen.map

import com.hmx.assistant.core.run.record.RunEvent

/**
 * merge gate Self-test (design D7): Two levels that must be 0, used as self-test/test for `screen-map`, not running indicators.
 * The "wrong" direction is blocked (two different pages are treated as one, or the screen is returned to the wrong page App); there is no threshold for the "split" direction (D9).
 */
object ScreenMapMergeGate {
    /**
     * Two screens with different semantic names but recognized by [ScreenRecognizer.identify] as the same screen → are suspected of being wrong.
     * Returns the correct value of (the screen that was recognized by mistake id, who it was recognized as); [labeled] will not be judged when the name is missing (empty/unlabeled) (this version of the screen does not have a name, so it is naturally empty).
     */
    fun wrongMerge(nodes: List<ScreenNode>, labeled: Map<String, String>): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        for (a in nodes) {
            val labelA = labeled[a.id] ?: continue
            val rec = ScreenRecognizer.identify(a.anchors.keys.toSet(), nodes) ?: continue
            if (rec.id == a.id) continue
            val labelB = labeled[rec.id] ?: continue
            if (labelA != labelB) out += a.id to rec.id
        }
        return out
    }

    /**
     * The screen in the event was recorded under the wrong App: the same screen signature appears under two different non-empty package names (and both package names have images).
     * Package names that belong to system / unknown (package name null) or package names without images are not counted (D7 "allowed, just not remembered"). Returns screen signatures that have been misplaced as App.
     */
    fun wrongOwner(events: List<RunEvent>, graphs: Map<String, ScreenGraph>): List<String> {
        val owners = mutableMapOf<String, MutableSet<String>>()
        for (e in events) {
            val at = e as? RunEvent.ActionTarget ?: continue
            if (at.incomplete) continue
            for (a in listOf(at.before, at.after)) {
                val pkg = a.packageName ?: continue
                if (pkg !in graphs) continue
                val sig = ScreenId.signature(a.texts)
                owners.getOrPut(sig) { mutableSetOf() }.add(pkg)
            }
        }
        return owners.filterValues { it.size > 1 }.keys.sorted()
    }
}
