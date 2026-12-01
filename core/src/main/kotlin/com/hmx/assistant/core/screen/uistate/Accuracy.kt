package com.hmx.assistant.core.screen.uistate

import kotlin.math.hypot

/**
 * Characteristics used to recognize the "same element" in the new interface. [context] is the nearest named element before it in the traversal order,
 * Prevent buttons with the same name elsewhere from being mistakenly recognized after scrolling. [hint]: The name is the prompt/preset word of the input box (will rotate);
 * [inList]: The element is in the list container (list items will be reused, and the same position may be replaced by other items).
 */
data class ElementLocator(
    val role: String,
    val name: String,
    val resourceId: String?,
    val centerX: Int,
    val centerY: Int,
    val context: String?,
    val hint: Boolean = false,
    val inList: Boolean = false,
)

sealed interface Relocation {
    /** [index] is the subscript in the new list. */
    data class Found(val index: Int) : Relocation
    /** Still there, but the context has changed or moved too far. */
    data object Moved : Relocation
    /** There is no name and no resources ID, or there are several of the same one. */
    data object Ambiguous : Relocation
    /** It is no longer available in the new interface. */
    data object Gone : Relocation
}

/** Maximum allowed center offset when retrieving: This ratio of the short side of the screen. */
const val RELOCATE_MAX_SHIFT = 0.15

/** The upper limit of "still in place" offset: the ratio of the short side of the screen. */
const val SAME_SPOT_SHIFT = 0.02

/**
 * After the number expires, find the unique corresponding to [previous] in [after]. It is found only if all of them are satisfied at the same time: type, name, resource ID are the same,
 * And there is only this one in both the old list [before] and the new list; the context is the same; the center does not move beyond [RELOCATE_MAX_SHIFT] on the short side.
 *
 * When the entire page is not moving (see [stationary], relax two points to deal with pages such as carousels and countdowns that only partially change:
 * - If the context changes but the element is still in place and is not in the list container (the list items will be reused), it will still be found;
 * - The name has changed, but the old and new ones have the same resource ID, the same type, it is still in the same place and it is the only one in the place, and the only difference between the name and the name is numbers and spaces.
 * ("Skip 3" → "Skip 2"), or the old name is a preset word for input box rotation (hint), it is also found.
 * "Follow" → "Already followed", "Next step" → "Confirm payment" and other things that have changed meanings are not counted.
 */
fun relocate(previous: ElementLocator, before: List<ElementLocator>, after: List<ElementLocator>, shortSide: Int): Relocation {
    if (previous.name.isBlank() && previous.resourceId.isNullOrBlank()) return Relocation.Ambiguous
    val spot = shortSide * SAME_SPOT_SHIFT
    val still by lazy { stationary(before, after, spot) }
    fun same(e: ElementLocator) = e.role == previous.role && e.name == previous.name && e.resourceId == previous.resourceId
    val candidates = after.withIndex().filter { same(it.value) }
    if (candidates.isEmpty()) {
        if (previous.resourceId.isNullOrBlank() || !still) return Relocation.Gone
        val inPlace = after.withIndex().filter { (_, e) ->
            e.role == previous.role && e.resourceId == previous.resourceId && shift(e, previous) <= spot
        }
        val found = inPlace.singleOrNull() ?: return Relocation.Gone
        val renamedAlike = previous.hint || stripDigits(found.value.name) == stripDigits(previous.name)
        return if (renamedAlike) Relocation.Found(found.index) else Relocation.Gone
    }
    if (candidates.size > 1 || before.count(::same) > 1) return Relocation.Ambiguous
    val (index, found) = candidates.single()
    val moved = shift(found, previous)
    if (moved > shortSide * RELOCATE_MAX_SHIFT) return Relocation.Moved
    if (found.context != previous.context && !(still && moved <= spot && !previous.inList)) return Relocation.Moved
    return Relocation.Found(index)
}

private fun stripDigits(s: String) = s.filterNot { it.isDigit() || it.isWhitespace() }

private fun shift(a: ElementLocator, b: ElementLocator) =
    hypot((a.centerX - b.centerX).toDouble(), (a.centerY - b.centerY).toDouble())

/**
 * The page as a whole has not moved: there are at least two famous elements that appear before and after (there are very few page elements such as open-screen pages), and more than 80% of them are still in place.
 * When scrolling the list or changing pages, most of the elements are moved or disappeared, which is not satisfactory.
 */
internal fun stationary(before: List<ElementLocator>, after: List<ElementLocator>, spot: Double): Boolean {
    fun key(e: ElementLocator) = Triple(e.role, e.name, e.resourceId)
    val afterByKey = after.filter { it.name.isNotBlank() }.groupBy(::key)
    var shared = 0
    var inPlace = 0
    for ((k, list) in before.filter { it.name.isNotBlank() }.groupBy(::key)) {
        val a = afterByKey[k]?.singleOrNull() ?: continue
        if (list.size != 1) continue
        shared++
        if (shift(list[0], a) <= spot) inPlace++
    }
    return shared >= 2 && inPlace >= shared * 0.8
}

/** Input box reading and writing. [read] Returns the actual text visible to the user (an empty string when displaying prompts), which cannot be read (the password box and node are no longer there) is null. */
interface TextField {
    fun read(): String?
    fun write(text: String): Boolean
    /** If the readback is inconsistent after the first write, try again by changing channels; fields that do not have another channel will be written again in the original way by default. */
    fun retry(text: String): Boolean = write(text)
}

/** Remove all spaces before comparison: The input box may automatically add spaces to the number groups. */
private fun normText(s: String) = s.filterNot { it.isWhitespace() }

/**
 * Read back whether it is in the ambiguous form of "original prompt + blank + target text".
 * It may be that the control puts the label and the text together, or the user's text begins with a label; the prefix cannot be deleted or a match is determined, the caller should stop retrying and report UNKNOWN.
 */
fun ambiguousFieldReadback(shown: String, placeholder: String?, typing: String?): Boolean {
    val label = placeholder?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    val wanted = typing?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    val value = shown.trim()
    if (!value.startsWith(label) || !value.endsWith(wanted)) return false
    val separatorLength = value.length - label.length - wanted.length
    if (separatorLength <= 0) return false
    return value.substring(label.length, label.length + separatorLength).all { it.isWhitespace() }
}

/**
 * Write [text] and read it back for verification. If there is any inconsistency, try again, up to [attempts] times; [settle] waits for the input box to be updated after each write.
 * It only recognizes "the text read after writing happens to be the target"; if it is already the target before writing, clear it first. If it cannot be cleared, it will be impossible to distinguish whether it has been written or not, and it will return UNKNOWN.
 * An empty string means clearing, and it will be read back as empty, which is MATCH.
 * Some input boxes always report the same text (such as prompts) for accessibility, and the reading back never matches: every time it is read back, it is the same as before writing.
 * When at least one write is successful and [reacted] says that new text (associative words, etc.) containing the entered text appears on the interface after input,
 * App actually receives input and returns UNKNOWN instead of MISMATCH.
 * [secret](password field)Write only once, do not retry, do not read back: the password box cannot read back the original text, and retrying will only write the same paragraph into the box again.
 */
suspend fun typeAndVerify(
    field: TextField,
    text: String,
    attempts: Int = 2,
    settle: suspend () -> Unit = {},
    reacted: () -> Boolean = { false },
    secret: Boolean = false,
): Verification {
    if (secret) {
        return if (field.write(text)) Verification.UNKNOWN else Verification.MISMATCH
    }
    val want = normText(text)
    var baseline = field.read() ?: run {
        // If it cannot be read, it can still be written once, but it cannot be checked; the write itself is rejected and cannot be said to be unknown.
        return if (field.write(text)) Verification.UNKNOWN else Verification.MISMATCH
    }
    if (want.isNotEmpty() && normText(baseline) == want) {
        val cleared = field.write("")
        settle()
        baseline = field.read() ?: return if (cleared) Verification.UNKNOWN else Verification.MISMATCH
        if (normText(baseline) == want) {
            return if (field.write(text)) Verification.UNKNOWN else Verification.MISMATCH
        }
    }
    var stuck = true
    var wrote = false
    repeat(attempts) { attempt ->
        val accepted = if (attempt == 0) field.write(text) else field.retry(text)
        if (!accepted) return@repeat
        wrote = true
        settle()
        val actual = field.read() ?: return Verification.UNKNOWN
        if (normText(actual) == want) return Verification.MATCH
        if (actual != baseline) stuck = false
    }
    return if (wrote && stuck && reacted()) Verification.UNKNOWN else Verification.MISMATCH
}
