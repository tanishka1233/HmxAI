package com.hmx.assistant.core.screen.uistate

import kotlin.math.hypot
import kotlin.math.min

/**
 * A screen for the model: [elements] in [ref has been replaced by the model number, [snapshotId] is the prefix plus serial number of this screen ("p1", "w2"...);
 * [port] is a snapshot of the port as it is, [toPort] is the model number → port number.
 */
data class ModelSnapshot(
    val snapshotId: String,
    val port: ScreenSnapshot,
    val elements: List<UiElement>,
    val toPort: Map<String, String>,
) {
    /** Replace it with a snapshot of the model number; use it for irreversible determination and coordinate conversion. */
    val screen: ScreenSnapshot by lazy {
        val refs = toPort.entries.associate { (model, original) -> original to model }
        port.copy(
            snapshotId = snapshotId,
            elements = elements,
            windows = port.windows.map { window -> window.copy(nodes = window.nodes.map { it.withRefs(refs) }) },
        )
    }
}

/** The reason why the number cannot be parsed; [wire] is written into `cause` in the tool result. */
enum class StaleCause(val wire: String) {
    /** snapshotId This screen was not posted before, or it is too old and I don’t remember. */
    SnapshotUnknown("snapshot_unknown"),
    /** The number is only available after the given screen: the new number is paired with the old snapshotId. */
    RefNotInSnapshot("ref_not_in_snapshot"),
    /** The number is not in the latest screen: the element is missing, or the number is wrong. */
    RefRetired("ref_retired"),
    /** The number is still there, but the elements have moved farther away from the screen the model sees. */
    ElementMoved("element_moved"),
}

sealed interface Resolved {
    /** [relocated]: The model gives snapshotId of the old screen, and the number still refers to the same element in the latest screen. */
    data class Current(val portRef: String, val portSnapshotId: String, val relocated: Boolean) : Resolved
    data class Stale(val cause: StaleCause) : Resolved
}

/** The maximum center displacement allowed by the old numbering is inherited: this ratio of the short side of the screen (consistent with the upper limit of port retrieval). */
const val STABLE_REF_MAX_SHIFT = RELOCATE_MAX_SHIFT

/** Old snapshotId can be translated up to a few screens ago; older ones are treated as expired. */
private const val KEEP_CENTERS = 20

/**
 * Stable element numbers across reading screens. The port number is only valid within one screen read; here, the unchanged elements in two adjacent screens are kept with the same model number.
 * The port number is translated back during operation, and the port is still responsible for expiration judgment and retrieval.
 *
 * The conditions for inheriting the old number are no wider than the port retrieval ([relocate]): the key (role + name + resource ID) is unique in both the old and new screens,
 * The frontend App has not changed, the previous named element (context) in the traversal order is the same, or the page as a whole has not moved and it is still in place,
 * The center displacement does not exceed [STABLE_REF_MAX_SHIFT] on the short side; the elements in the list (falling in a scrollable container) must not be scrolled or moved.
 * Repeated elements with the same name in the list (a row of "Follow") always get new numbers: after scrolling, the same position is already in another row.
 * The element ID, which has no name and no resources, cannot be recognized as the same one, so it will be given a new number. The numbered tasks increase monotonically, and retired ones are no longer reused.
 *
 * snapshotId is [prefix] Add serial number: Each screen has a prefix. You can know which screen it is by looking at the number.
 */
class RefStabilizer(private val prefix: String = "s") {
    private var nextRef = 1
    private var count = 0
    var latest: ModelSnapshot? = null
        private set
    /** The screen on which each number in the latest screen appears for the first time; once the number disappears from a certain screen, it will not appear again, so it exists continuously in [born, the latest screen]. */
    private var born = mapOf<String, Int>()
    /** Recent [KEEP_CENTERS] center of each model number in the screen; old snapshotId limit cumulative displacement when translating. */
    private val centers = LinkedHashMap<Int, Map<String, Pair<Int, Int>>>()

    fun next(port: ScreenSnapshot): ModelSnapshot {
        val n = ++count
        val prev = latest?.takeIf { it.port.packageName == port.packageName }
        val shortSide = min(port.width, port.height)
        val before = prev?.let { locators(it.screen) }.orEmpty()
        val after = locators(port)
        val still by lazy { stationary(before, after, shortSide * SAME_SPOT_SHIFT) }
        val prevByKey = prev?.elements?.withIndex()?.groupBy { key(it.value) }.orEmpty()
        val newCount = port.elements.groupingBy(::key).eachCount()
        val toPort = LinkedHashMap<String, String>()
        val bornNow = HashMap<String, Int>()
        val elements = port.elements.mapIndexed { i, e ->
            val k = key(e)
            val old = prevByKey[k]?.singleOrNull()?.takeIf { (j, _) ->
                identifiable(e) && newCount[k] == 1 && relocate(before[j], before, after, shortSide) == Relocation.Found(i) &&
                    // List items will be reused: only if the page is not scrolled and it is still in place is it considered the same
                    (!(before[j].inList || after[i].inList) || (still && shift(before[j], after[i]) <= shortSide * SAME_SPOT_SHIFT))
            }?.value
            val ref = old?.ref ?: "@e${nextRef++}"
            bornNow[ref] = born[ref] ?: n
            toPort[ref] = e.ref
            e.copy(ref = ref)
        }
        born = bornNow
        centers[n] = elements.associate { it.ref to (it.centerX to it.centerY) }
        while (centers.size > KEEP_CENTERS) centers.remove(centers.keys.first())
        return ModelSnapshot("$prefix$n", port, elements, toPort).also { latest = it }
    }

    fun resolve(ref: String, snapshotId: String): Resolved {
        val cur = latest ?: return Resolved.Stale(StaleCause.SnapshotUnknown)
        val n = snapshotId.removePrefix(prefix).takeIf { snapshotId.startsWith(prefix) }?.toIntOrNull()
            ?: return Resolved.Stale(StaleCause.SnapshotUnknown)
        if (n < 1 || n > count) return Resolved.Stale(StaleCause.SnapshotUnknown)
        // A screen that is too old does not even retain the numbers at that time: report snapshot_unknown first, and cannot mistakenly report unknown/retired numbers as ref_retired.
        if (n != count && n !in centers) return Resolved.Stale(StaleCause.SnapshotUnknown)
        // The numbers are exactly as they appear on that screen, and the wrong combinations of models will not be missed.
        val from = born[ref] ?: return Resolved.Stale(StaleCause.RefRetired)
        if (from > n) return Resolved.Stale(StaleCause.RefNotInSnapshot)
        val portRef = cur.toPort[ref] ?: return Resolved.Stale(StaleCause.RefRetired)
        if (n != count) {
            // Each screen has not moved far, and it may have moved far cumulatively: starting from the screen seen by the model
            val then = centers[n]?.get(ref) ?: return Resolved.Stale(StaleCause.SnapshotUnknown)
            val now = centers[count]?.get(ref) ?: return Resolved.Stale(StaleCause.SnapshotUnknown)
            val limit = min(cur.port.width, cur.port.height) * STABLE_REF_MAX_SHIFT
            if (hypot((then.first - now.first).toDouble(), (then.second - now.second).toDouble()) > limit) return Resolved.Stale(StaleCause.ElementMoved)
        }
        return Resolved.Current(portRef, cur.port.snapshotId, relocated = n != count)
    }

    private fun identifiable(e: UiElement) = e.name.isNotBlank() || !e.resourceId.isNullOrBlank()

    private fun key(e: UiElement) = e.role + "\u0000" + e.name + "\u0000" + (e.resourceId ?: "")

    private fun shift(a: ElementLocator, b: ElementLocator) =
        hypot((a.centerX - b.centerX).toDouble(), (a.centerY - b.centerY).toDouble())

    /**
     * The same characteristics as port reading: the context is the previous named element in the traversal order;
     * Those whose center falls within the range of other scrollable elements are counted in the list (there is no parent-child relationship in the port snapshot, so it is inferred based on the range).
     */
    private fun locators(s: ScreenSnapshot): List<ElementLocator> {
        val panes = s.elements.filter { it.scrollable && it.bounds.size == 4 }
        var last: String? = null
        return s.elements.map { e ->
            val x = normalize(e.centerX, s.width); val y = normalize(e.centerY, s.height)
            val inList = panes.any { p -> p !== e && x in p.bounds[0]..p.bounds[2] && y in p.bounds[1]..p.bounds[3] }
            ElementLocator(e.role, e.name, e.resourceId, e.centerX, e.centerY, last, e.hint, inList)
                .also { if (e.name.isNotBlank()) last = e.name }
        }
    }
}
