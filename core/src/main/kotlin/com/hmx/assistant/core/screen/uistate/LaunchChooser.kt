package com.hmx.assistant.core.screen.uistate

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One of the items listed when the system asks "Which one to open?" [clone]: Is it the one in another user (clone, work profile); it cannot be seen as null. */
data class ChoiceOption(val label: String, val clone: Boolean?)

/** After opening App, the system pops up "Which one to open?": [packageName] is the package where the window in question is located, [options] is the option mentioned for this App. */
data class LaunchChoice(val packageName: String, val options: List<ChoiceOption>) {
    fun toJson(): JsonObject = buildJsonObject {
        put("package", packageName)
        put("options", buildJsonArray {
            for (o in options) add(buildJsonObject { put("label", o.label); o.clone?.let { put("clone", it) } })
        })
    }
}

/**
 * Determine "which one to open": After opening App, the top window is replaced by another system package window, and the options in the window mention the name of this App.
 * When the same App is installed in two users (clone, work profile), some systems ask which one to use first; if not, it will be treated as not open, and the model will be reopened and asked again and again.
 */
object LaunchChooser {
    /**
     * The window elements mention App as clickable options named [appLabel]; none are null (not asking which one to open). Only recognized points:
     * Description text such as permission boxes will also mention the App name, but its buttons will not have the App name.
     * [profiles] are the names of several other users of this phone: the one with it in the options is another one, and the one with the name App is the original one.
     */
    fun options(appLabel: String, elements: List<UiElement>, profiles: List<String>): List<ChoiceOption>? {
        val label = key(appLabel)
        val picked = optionIndices(appLabel, elements)?.map { elements[it] } ?: return null
        val others = profiles.map(::key).filter { it.isNotEmpty() }
        val counts = picked.groupingBy { key(it.name) }.eachCount()
        return picked.map { e ->
            val name = key(e.name)
            val clone = when {
                others.any { name.contains(it) } -> true
                // The two names are exactly the same (differentiated only by corner marks): you can’t tell which one is the original one just by looking at the characters.
                counts.getValue(name) > 1 -> null
                name == label -> false
                else -> null
            }
            ChoiceOption(e.name.replace('\n', ' ').trim(), clone)
        }
    }

    /** [options] The subscripts of the recognized options in [elements] (the order remains unchanged); it is not asking which one to open as null. Used when clicking options. */
    fun optionIndices(appLabel: String, elements: List<UiElement>): List<Int>? {
        val label = key(appLabel)
        if (label.isEmpty()) return null
        return elements.indices.filter { elements[it].let { e -> e.clickable && e.name.isNotBlank() && key(e.name).contains(label) } }.ifEmpty { null }
    }

    private fun key(s: String) = s.filterNot(Char::isWhitespace).lowercase()
}

/** A user of this mobile phone (a row of `pm list users`): [id] user number, [name] name (such as clone, work information), [running] is running. */
data class UserProfile(val id: Int, val name: String, val running: Boolean)

/** Read the output of `pm list users`, `pm list packages`. */
object AppProfiles {
    private val USER = Regex("""UserInfo\{(\d+):(.*):[0-9a-fA-F]+\}(\s+running)?""")
    private val PACKAGE = Regex("""^package:([A-Za-z0-9_.]+)\s*$""")

    fun parseUsers(output: String): List<UserProfile> = output.lineSequence().mapNotNull { line ->
        val m = USER.find(line) ?: return@mapNotNull null
        UserProfile(m.groupValues[1].toInt(), m.groupValues[2].trim(), m.groupValues[3].isNotEmpty())
    }.toList()

    fun parsePackages(output: String): Set<String> =
        output.lineSequence().mapNotNull { PACKAGE.find(it.trim())?.groupValues?.get(1) }.toSet()

    /** Each package is also installed in several different users: [others] is the user → the package installed by that user. */
    fun alsoIn(others: Map<UserProfile, Set<String>>): Map<String, List<String>> {
        val out = linkedMapOf<String, MutableList<String>>()
        for ((user, packages) in others) for (p in packages) out.getOrPut(p) { mutableListOf() } += user.name.ifEmpty { "user ${user.id}" }
        return out
    }
}
