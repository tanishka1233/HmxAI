package com.hmx.assistant.core.proactive

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Read the model reply of active ability (judgment, induction): only the last JSON value in the reply is recognized, that is the conclusion of the model.
 * Even if there is an object like the answer in the previous (thinking process, retelling the notice), it does not count: the notice is written by a third party, and the retelling "answer" may be an injection.
 * Pure function; only recognized standard JSON: without quotation marks can only be numbers, true, false, null (kotlinx do not check this when reading the tree, check here separately),
 * A paragraph ending with `[n1, n2]` is not an array.
 */
internal object ReplyJson {
    /** Replies that are longer than this will not be read (the entire batch will fail). */
    const val MAX_CHARS = 32_000
    /** When looking for the value at the end, you can try at most so many starting points. If you try more, you won't be able to read it out. */
    const val MAX_STARTS = 200

    private val strict = Json

    sealed interface Ending {
        /** The reply ends with this JSON object or array (the outermost one). */
        data class Value(val element: JsonElement) : Ending
        /** The reply does not end with the JSON value (the last character is not `}` / `]`, or the ending paragraph cannot be read as a value). */
        data object None : Ending
        /** There are too many starting points and I haven’t tried it all: I pretend I can’t read it. */
        data object GaveUp : Ending
    }

    /** Remove the leading and trailing whitespace, the first line of code block mark (``` or ```json) and the ending ```, and remove the whitespace again. Look at both ends (think of a paragraph first and then give the code block when there is no mark at the beginning). */
    fun normalise(raw: String): String {
        var s = raw.trim()
        if (s.startsWith(FENCE)) {
            val nl = s.indexOf('\n')
            val tag = (if (nl < 0) s else s.substring(0, nl)).substring(FENCE.length).trim()
            if (tag.isEmpty() || tag.equals("json", ignoreCase = true)) s = if (nl < 0) "" else s.substring(nl + 1)
        }
        s = s.trimEnd()
        if (s.endsWith(FENCE)) s = s.substring(0, s.length - FENCE.length)
        return s.trim()
    }

    /**
     * The JSON value that ends with [text](already [normalise]d): When it ends with `}`, it looks for the outermost object that ends right at the end. When it ends with `]`, it looks for the outermost array.
     * Try every `{` / `[` from left to right, the first one that "has exactly this value from it to the end" is; try at most [MAX_STARTS].
     */
    fun ending(text: String): Ending {
        val open = when (text.lastOrNull()) {
            '}' -> '{'
            ']' -> '['
            else -> return Ending.None
        }
        var tried = 0
        var from = text.indexOf(open)
        while (from >= 0) {
            if (++tried > MAX_STARTS) return Ending.GaveUp
            val e = try { strict.parseToJsonElement(text.substring(from)) } catch (e: Exception) { null }
            if (e != null && (if (open == '{') e is JsonObject else e is JsonArray) && standard(e)) return Ending.Value(e)
            from = text.indexOf(open, from + 1)
        }
        return Ending.None
    }

    private const val FENCE = "```"

    private val NUMBER = Regex("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?")

    /** Values ​​without quotes are numbers, true, false, null. No recursion (the stack will not explode even if the nesting is deep). */
    private fun standard(root: JsonElement): Boolean {
        val stack = ArrayDeque<JsonElement>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            when (val e = stack.removeLast()) {
                is JsonObject -> e.values.forEach(stack::addLast)
                is JsonArray -> e.forEach(stack::addLast)
                is JsonPrimitive -> if (!e.isString && e.content != "true" && e.content != "false" && e.content != "null" &&
                    !NUMBER.matches(e.content)) return false
            }
        }
        return true
    }
}
