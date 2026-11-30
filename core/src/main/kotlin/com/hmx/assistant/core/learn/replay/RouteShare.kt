package com.hmx.assistant.core.learn.replay

import com.hmx.assistant.core.tool.ToolIndex
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.security.MessageDigest

/**
 * A route shared: the local route as it is ([route]), plus a name and description for others to see.
 * The route format itself does not contain personal data (see [RouteAnchors]: the input box only stores prompts, and the variable parts in the original words are parameterized into slots.
 * Anchor points exclude numerical amounts), the entire content will be displayed to the user for confirmation by the interface before sharing; first pass [RouteShareLint] when importing,
 * Things that can be rejected at the time of import (unknown or unplayable tools, fingerprints that do not match, or exceed the limit) will not wait until runtime.
 */
@Serializable
data class RouteShare(
    /** Versions in shared formats; import only the versions you know. */
    val schema: Int = SCHEMA,
    val route: Route,
    val title: String,
    val summary: String = "",
    /** [RouteFingerprint] Calculated path fingerprint: The publishing side clicks it to check for duplication (if someone has already shared it, there is no need to upload it again), and the importing side checks that the content has not been changed. */
    val fingerprint: String,
) {
    init {
        require(schema == SCHEMA) { "unsupported route share schema: $schema" }
    }

    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        const val SCHEMA = 1
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun of(route: Route, title: String, summary: String = "") =
            RouteShare(route = route, title = title, summary = summary, fingerprint = RouteFingerprint.of(route))

        fun decode(s: String): RouteShare = json.decodeFromString(serializer(), s)
    }
}

/**
 * Path fingerprint: [samePath] A hash of the semantics—the tools, parameters, and goals of each step, plus the template, number of slots, and involved App.
 * The anchor point does not enter the fingerprint (the screen reading is slightly different each time, but it is not different; it is consistent with the choice of [samePath]), so different devices and different systems
 * The same path recorded has the same fingerprint, and the publishing end removes duplicates accordingly. The encoding is hard-coded field by field and does not rely on data class and toString,
 * Ensure cross-version stability.
 */
object RouteFingerprint {
    fun of(r: Route): String {
        val d = MessageDigest.getInstance("SHA-256")
        fun line(vararg parts: String) {
            d.update(parts.joinToString("\u0000").toByteArray())
            d.update(LINE)
        }
        line(*r.packages.sorted().toTypedArray())
        line(r.template, r.slots.toString())
        r.steps.forEach { s -> line(s.tool, s.argsJson, s.target?.encoded().orEmpty()) }
        return d.digest().joinToString("") { "%02x".format(it) }
    }

    private fun Selector.encoded(): String =
        listOf(role, name, resourceId.orEmpty(), bounds.joinToString(","), ordinal.toString(), uniqueAtRecord.toString())
            .joinToString("\u0000")

    private val LINE = byteArrayOf(0x0a)
}

/**
 * Import verification: Structural hard constraints are rejected here; soft ones (interface revision causes anchor points to misalign) are rolled back by runtime mismatches
 * The version evolution process of "update if someone runs through it" is not stopped here. If the returned question list is empty, it means it can be accepted.
 */
object RouteShareLint {
    fun check(share: RouteShare, tools: ToolIndex): List<String> {
        val problems = mutableListOf<String>()
        val r = share.route
        if (share.title.isBlank()) problems += "title is blank"
        if (r.template.isBlank()) problems += "template is blank"
        if (r.slots < 0) problems += "negative slot count"
        if (r.disabled) problems += "route is disabled"
        if (r.steps.size > MAX_ROUTE_STEPS) problems += "too many steps: ${r.steps.size} > $MAX_ROUTE_STEPS"
        if (share.encode().toByteArray(Charsets.UTF_8).size > MAX_ROUTE_BYTES) problems += "share exceeds $MAX_ROUTE_BYTES bytes"
        if (RouteFingerprint.of(r) != share.fingerprint) problems += "fingerprint does not match content"
        r.steps.forEachIndexed { i, s ->
            val info = tools[s.tool]
            when {
                info == null -> problems += "step ${i + 1}: unknown tool ${s.tool}"
                !info.routable -> problems += "step ${i + 1}: ${s.tool} is not a replayable action"
            }
            if (jsonObject(s.argsJson) == null) problems += "step ${i + 1}: args are not a JSON object"
        }
        return problems
    }

    /**
     * The route will actually encounter App (the package name recorded in the anchor point): When reviewing "whether it is the declared task",
     * The App written in the statement must be covered, and the step should be stopped when the step reaches App outside the statement. The package names on the two screens before and after each step are counted (and when recording the route
     * [Route.packages] is the same as the part of the anchor package name): When you jump to another App after clicking one step, the App only appears in after of this step (there is no before of the next step after the last step).
     */
    fun touchedPackages(share: RouteShare): Set<String> =
        share.route.steps.flatMap { listOfNotNull(it.before.packageName, it.after.packageName) }.toSet()

    private val json = Json { ignoreUnknownKeys = true }

    private fun jsonObject(s: String): JsonObject? = try {
        Json.parseToJsonElement(s.ifBlank { "{}" }) as? JsonObject
    } catch (e: SerializationException) {
        null
    }
}
