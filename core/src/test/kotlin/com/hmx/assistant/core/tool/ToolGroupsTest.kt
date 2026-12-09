package com.hmx.assistant.core.tool

import com.hmx.assistant.core.agent.AgentLoop
import com.hmx.assistant.core.agent.SystemPrompt
import com.hmx.assistant.core.agent.Turn
import com.hmx.assistant.core.assembly.toolDispatcher
import com.hmx.assistant.core.cap.sandbox.FakeSandbox
import com.hmx.assistant.core.cap.sandbox.SandboxStatus
import com.hmx.assistant.core.cap.web.FakeWebPort
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.ToolSpec
import com.hmx.assistant.core.prompt.Prompts
import com.hmx.assistant.core.run.Attendance
import com.hmx.assistant.core.run.RunId
import com.hmx.assistant.core.run.RunOrigin
import com.hmx.assistant.core.run.RunProvenance
import com.hmx.assistant.core.run.RunSpec
import com.hmx.assistant.core.testing.fakeModel
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The tools are divided into two layers: common tools that are always there plus the entrance of each group (short description). When a group is used for the first time, the entire group (full text) is expanded and left until the end of the task;
 * The order is fixed, and the expansion only changes the part starting from that group; at the beginning, the groups used in the previous round and the workspace files brought are pre-expanded.
 */
class ToolGroupsTest {
    private companion object { const val ENTRY_SUMMARY_TOKENS = 24 }

    private var seq = 0
    private fun call(name: String, args: String = "{}") = Part.ToolCall("g${++seq}", name, args)
    private fun all() = toolDispatcher(FakeScreen(), web = FakeWebPort(), sandbox = FakeSandbox(), workspace = { "w" })
    /** Entry summary for a tool, or null when the tool is described only by its full prompt. */
    private fun entryOrNull(name: String): String? =
        if (ToolGroupsTest::class.java.getResource("/prompts/entries/$name.md") != null) Prompts.entry(name) else null
    private fun names(specs: List<ToolSpec>) = specs.map { it.name }
    private fun schemaShape(schema: String): JsonObject {
        val root = Json.parseToJsonElement(schema) as JsonObject
        val properties = root.getValue("properties") as JsonObject
        return JsonObject(root + ("properties" to JsonObject(properties.mapValues { (_, value) ->
            val property = value as? JsonObject ?: return@mapValues value
            JsonObject(property - "description")
        })))
    }

    /** Only sent to the model during chat: general tools (excluding taking over, reporting obstacles, and reviewing the screen) plus entrances to each ability. */
    private val chatOnly = listOf(
        "tool_help", "wait", "ask_user", "request_confirmation", "end_not_done",
        "phone_list_apps", "phone_launch_app", "phone_set_alarm", "phone_set_timer", "phone_add_calendar_event",
        "phone_calendar_bulk_insert", "web_navigate", "web_read_page", "run_command",
    )

    @Test fun chatOnlyGetsBaseAndEntries() {
        val d = all()
        assertEquals(chatOnly, names(d.offeredNow()))
        assertEquals(emptySet<String>(), d.expanded)
        // Use a short description when closing the entry, and the parameters are the same as the full text.
        val now = d.offeredNow().associateBy { it.name }
        val full = d.definitions().associateBy { it.name }
        for (e in listOf("phone_launch_app", "phone_list_apps", "phone_set_alarm", "phone_set_timer", "phone_add_calendar_event", "phone_calendar_bulk_insert", "web_navigate", "web_read_page", "run_command")) {
            assertEquals(Prompts.entry(e), now.getValue(e).description)
            assertEquals(schemaShape(full.getValue(e).parametersJsonSchema), schemaShape(now.getValue(e).parametersJsonSchema))
            assertTrue(e, now.getValue(e).description.length < full.getValue(e).description.length)
        }
        // All tools (expand each group) one at a time
        assertTrue(names(d.definitions()).containsAll(listOf("phone_tap", "web_tap", "read_file", "hand_to_user", "handle_obstacle", "view_past_screens")))
    }

    @Test fun expandedToolDescriptionsAreCompactWithoutChangingSchemas() {
        val d = all()
        d.expand("phone")
        d.expand("web")
        val full = d.definitions().associateBy { it.name }
        val sent = d.offeredNow().associateBy { it.name }
        for ((name, spec) in sent) {
            assertEquals(name, schemaShape(full.getValue(name).parametersJsonSchema), schemaShape(spec.parametersJsonSchema))
            assertTrue("$name description exceeds compact bound",
                com.hmx.assistant.core.model.TokenEstimate.of(spec.description) <= COMPACT_TOOL_TOKENS ||
                    spec.description == entryOrNull(name))
        }
        for (name in listOf("phone_tap", "web_script")) {
            fun descriptions(spec: ToolSpec) = (Json.parseToJsonElement(spec.parametersJsonSchema)
                .jsonObject.getValue("properties") as JsonObject).mapValues { (_, raw) ->
                (raw as? JsonObject)?.get("description")?.jsonPrimitive?.content
            }
            fun firstSentence(text: String) = text.replace(Regex("\\s+"), " ").trim().let { flat ->
                val end = (0 until flat.length - 1).firstOrNull { flat[it] in ".!?。！？" && flat[it + 1].isWhitespace() }
                if (end == null) flat else flat.substring(0, end + 1)
            }
            val original = descriptions(full.getValue(name))
            val compact = descriptions(sent.getValue(name))
            for ((parameter, description) in original) {
                if (description != null) assertEquals("$name.$parameter lost essential guidance",
                    firstSentence(description), compact[parameter])
            }
        }
    }

    /** Entry summaries are discovery hints only; keep them small so the chat profile can list every capability. */
    @Test fun entrySummariesStayConcise() {
        val d = all()
        for (spec in d.offeredNow()) {
            assertTrue("${spec.name} sent without a description", spec.description.isNotBlank())
            val limit = if (spec.description == entryOrNull(spec.name)) ENTRY_SUMMARY_TOKENS else COMPACT_TOOL_TOKENS
            assertTrue(
                "${spec.name} summary grew to ${com.hmx.assistant.core.model.TokenEstimate.of(spec.description)} tokens",
                com.hmx.assistant.core.model.TokenEstimate.of(spec.description) <= limit,
            )
        }
    }

    /** Representative common and specialised tools keep required fields, types and bounds in the compact schema. */
    @Test fun representativeCompactSchemasKeepCallingContract() {
        val d = all()
        d.expand("phone")
        d.expand("web")
        val full = d.definitions().associateBy { it.name }
        val sent = d.offeredNow().associateBy { it.name }
        for (name in listOf("phone_type_text", "phone_tap", "phone_observe", "web_navigate", "web_scroll", "run_command", "tool_help")) {
            val a = Json.parseToJsonElement(full.getValue(name).parametersJsonSchema).jsonObject
            val b = Json.parseToJsonElement(sent.getValue(name).parametersJsonSchema).jsonObject
            assertEquals("$name required fields changed", a["required"], b["required"])
            val ap = a.getValue("properties") as JsonObject
            val bp = b.getValue("properties") as JsonObject
            assertEquals("$name property set changed", ap.keys, bp.keys)
            for (key in ap.keys) {
                val x = ap.getValue(key) as JsonObject
                val y = bp.getValue(key) as JsonObject
                for (constraint in listOf("type", "enum", "minimum", "maximum", "minItems", "maxItems", "minLength", "maxLength")) {
                    assertEquals("$name.$key $constraint changed", x[constraint], y[constraint])
                }
            }
        }
    }

    @Test fun capabilityGuidanceAppearsOnlyAfterGroupOpens() {
        val d = all()
        assertFalse(d.promptSections(d.offeredNow()).any { it.startsWith("## Phone") || it.startsWith("## Web") })
        d.expand("phone")
        val phone = d.promptSections(d.offeredNow())
        assertTrue(phone.any { it.startsWith("## Phone") })
        assertFalse(phone.any { it.startsWith("## Web") })
        assertFalse(phone.any { it.contains("web_run_site_command") })
        d.expand("web")
        val web = d.promptSections(d.offeredNow())
        assertTrue(web.any { it.startsWith("## Web") })
    }

    @Test fun toolHelpRetrievesFullInstructionsWithoutExecutingTheTool() = runTest {
        val d = all()
        val result = d.execute(call("tool_help", """{"name":"phone_tap"}""")).content
        assertEquals("true", result["ok"]?.jsonPrimitive?.content)
        val help = result["help"]?.jsonPrimitive?.content.orEmpty()
        assertTrue(help.contains("snapshotId"))
        assertTrue(help.contains("Parameters (JSON schema)"))
        assertTrue(help.contains("\"required\""))
        val unknown = d.execute(call("tool_help", """{"name":"not-in-this-task"}""")).content
        assertEquals("false", unknown["ok"]?.jsonPrimitive?.content)
        val web = d.execute(call("tool_help", """{"name":"web_script"}""")).content
        assertEquals("true", web["ok"]?.jsonPrimitive?.content)
        assertTrue(web["help"]?.jsonPrimitive?.content.orEmpty().contains("timeoutMs"))
    }

    @Test fun addingANewCapabilityGroupDoesNotReorderExistingGroups() {
        fun slot(name: String, group: String?) = ToolGroups.Slot(
            ToolSpec(name, name, "{}"), ToolSpec(name, name, "{}"), null, group,
        )
        val before = listOf(slot("base", null), slot("web_a", "web"), slot("phone_a", "phone"))
        val after = before + slot("audio_a", "audio")
        assertEquals(listOf(null, ToolGroups.SCREENS, "web", "phone"), ToolGroups.order(before))
        assertEquals(ToolGroups.order(before), ToolGroups.order(after).take(ToolGroups.order(before).size))
    }

    @Test fun entryCallExpandsItsGroup() = runTest {
        val d = all()
        val r = d.execute(call("phone_launch_app", """{"package":"com.x"}""")).content
        assertTrue("phone" in r["moreTools"]!!.jsonPrimitive.content)
        assertEquals(setOf("phone"), d.expanded)
        val now = d.offeredNow()
        // The entire set of common tools available only with a screen are here, and the entrance is changed back to the full text
        assertTrue(names(now).containsAll(listOf("phone_observe", "phone_tap", "hand_to_user", "handle_obstacle", "view_past_screens")))
        assertEquals(compactDescription(d.definitions().single { it.name == "phone_launch_app" }.description),
            now.single { it.name == "phone_launch_app" }.description)
        assertEquals(schemaShape(d.definitions().single { it.name == "phone_launch_app" }.parametersJsonSchema),
            schemaShape(now.single { it.name == "phone_launch_app" }.parametersJsonSchema))
        // The web page and sandbox are still stored
        assertFalse("web_tap" in names(now))
        assertEquals(Prompts.entry("web_navigate"), now.single { it.name == "web_navigate" }.description)
        // No more words for the second call
        assertNull(d.execute(call("phone_launch_app", """{"package":"com.x"}""")).content["moreTools"])
        assertEquals(setOf("phone"), d.used)
    }

    @Test fun readersAloneDoNotExpand() = runTest {
        val d = all()
        d.execute(call("phone_list_apps"))
        // Setting an alarm clock and timer alone is enough: do not unfold the mobile phone as a set
        d.execute(call("phone_set_alarm", """{"hour":9,"minute":40}"""))
        d.execute(call("phone_set_timer", """{"seconds":600}"""))
        d.execute(call("phone_calendar_bulk_insert", """{"events":[{"title":"t","start":"2026-11-02T14:30"}]}"""))
        d.execute(call("web_read_page", """{"url":"https://example.com"}"""))
        assertEquals(emptySet<String>(), d.expanded)
        assertEquals(emptySet<String>(), d.used)
        assertEquals(chatOnly, names(d.offeredNow()))
    }

    @Test fun collapsedToolCalledFromMemoryRunsAndExpands() = runTest {
        val d = all()
        // The model did not see phone_observe (one group of mobile phones was closed), so I adjusted it from memory: execute as usual, one group of mobile phones was expanded
        val r = d.execute(call("phone_observe")).content
        assertEquals("true", r["ok"]!!.jsonPrimitive.content)
        assertTrue(r["moreTools"] != null)
        assertEquals(setOf("phone"), d.expanded)
        // Expand if the parameters are incorrect: change it next time when you can see the full text
        val w = d.execute(call("web_tap", """{"bogus":1}""")).content
        assertEquals("false", w["ok"]!!.jsonPrimitive.content)
        assertTrue(w["moreTools"] != null)
        assertEquals(setOf("phone", "web"), d.expanded)
    }

    @Test fun orderIsFixedAndExpandingOnlyChangesFromItsGroup() = runTest {
        val d = all()
        val collapsed = d.offeredNow()
        d.execute(call("web_navigate", """{"url":"https://example.com"}"""))
        val web = d.offeredNow()
        d.execute(call("phone_launch_app", """{"package":"com.x"}"""))
        val both = d.offeredNow()
        d.execute(call("run_command", """{"command":"ls"}"""))
        val everything = d.offeredNow()
        // The ones who have always been there are always at the front and remain unchanged word for word.
        val base = collapsed.takeWhile { it.name !in setOf("phone_list_apps", "phone_launch_app") }
        for (l in listOf(web, both, everything)) assertEquals(base, l.take(base.size))
        // Open the web page first and then the mobile phone, it's the same as the other way around: the order only looks at the groups, not the order of expansion.
        assertEquals(both, toolDispatcher(FakeScreen(), web = FakeWebPort(), sandbox = FakeSandbox(), workspace = { "w" }).also {
            it.expand("phone"); it.expand("web")
        }.offeredNow())
        // Expand the sandbox (ranked last) and only change at the end: the first two groups of mobile phones and web pages remain unchanged word for word.
        val runCommandAt = both.indexOfFirst { it.name == "run_command" }
        assertEquals(both.take(runCommandAt), everything.take(runCommandAt))
        // Each group is expanded: all the tools (in order by group)
        assertEquals(d.definitions().map { it.name }.toSet(), names(everything).toSet())
        assertEquals(everything, d.offeredNow(all = true))
        // The group of general tools with screens is arranged behind the always-on, and the group of mobile phones is in front.
        val i = names(everything)
        assertTrue(i.indexOf("end_not_done") < i.indexOf("hand_to_user") && i.indexOf("view_past_screens") < i.indexOf("phone_observe"))
    }

    @Test fun batchSpecGoesWithScreenGroups() {
        val d = all()
        val batch = ToolSpec("do_steps", "d", "{}")
        assertFalse("do_steps" in names(d.offeredNow(listOf(batch))))
        d.expand("sandbox")
        assertFalse("do_steps" in names(d.offeredNow(listOf(batch))))
        d.expand("web")
        val now = names(d.offeredNow(listOf(batch)))
        // Ranked at the end of the group of general tools with screens, followed by the group of mobile phones (closed, only entrance)
        assertEquals(now.indexOf("handle_obstacle") + 1, now.indexOf("do_steps"))
        assertEquals("phone_list_apps", now[now.indexOf("do_steps") + 1])
    }

    @Test fun preloadRules() {
        // Groups used in the previous round
        assertEquals(listOf("phone", "web"), all().preload("再看一下", listOf("web", "phone")))
        // Bring the files in the workspace (the attachment line says the path under /workspace/
        assertEquals(listOf("sandbox"), all().preload("总结一下\n附件:/workspace/inbox/a.pdf(12 KB)", emptyList()))
        // Asked from the browser page to a page: Which page is already the current tab?
        val page = com.hmx.assistant.core.agent.AttachedPage.compose(com.hmx.assistant.core.agent.AttachedPage.Page("https://shop.example.com/", "店"), "挑一个")
        assertEquals(listOf("web"), all().preload(page, emptyList()))
        // Device does not support sandbox: do not expand
        val none = toolDispatcher(FakeScreen(), sandbox = FakeSandbox(SandboxStatus.Unsupported("x86")), workspace = { "w" })
        assertEquals(emptyList<String>(), none.preload("附件:/workspace/inbox/a.pdf", listOf("sandbox")))
        // Groups that are not included in this task will not be expanded; if there is nothing, they will be collected.
        assertEquals(emptyList<String>(), toolDispatcher(FakeScreen()).preload("看看", listOf("web")))
        assertEquals(emptyList<String>(), all().preload("1+1 等于几", emptyList()))
    }

    @Test fun loopPreloadsFromPreviousTurnAndRecordsUsedGroups() = runTest {
        val m = fakeModel("main") { call("phone_launch_app", "package" to "com.x"); answer("好了") }
        val loop = AgentLoop(m, all(), SystemPrompt.identity())
        loop.run("打开看看")
        assertEquals(setOf("phone"), loop.usedGroups)
        // The next round will bring "Used mobile phone in the previous round": the first request at the beginning will have a whole set of mobile phone tools and a mobile phone section.
        val m2 = fakeModel("main") { answer("好") }
        AgentLoop(m2, all(), SystemPrompt.identity()).run("再看一下", listOf(Turn("打开看看", "好了", "succeeded", groups = loop.usedGroups.toList())))
        val first = m2.requests.first()
        assertTrue("phone_tap" in first.tools.map { it.name })
        assertFalse("web_tap" in first.tools.map { it.name })
        assertTrue(SystemPrompt.read("phone").lineSequence().first() in first.system)
    }

    @Test fun childAndScheduledRunsUseTheSameLayers() = runTest {
        // The subtasks only have web pages and (read-only) sandboxes: web pages only provide entrances and will be expanded when used; read-only sandboxes have no entrances (not given when running commands), and that group will be expanded at the beginning.
        val child = toolDispatcher(FakeScreen(), web = FakeWebPort(), sandbox = FakeSandbox(), workspace = { "w" },
            runSpec = RunSpec(RunId("c"), "查", "t", provenance = RunProvenance(RunOrigin.Child, Attendance.Unattended)))
        val start = names(child.offeredNow())
        assertEquals(listOf("web_navigate", "web_read_page"), start.filter { it.startsWith("web_") || it.startsWith("phone_") })
        assertTrue("read_file" in start && "search_files" in start && "run_command" !in start)
        assertEquals(setOf("sandbox"), child.expanded)
        child.execute(call("web_navigate", """{"url":"https://example.com"}"""))
        assertEquals(setOf("sandbox", "web"), child.expanded)
        assertTrue("web_observe" in names(child.offeredNow()))
        // Tasks that are triggered on a scheduled basis (no one is present): no one will be given to take over, and the rest will be layered in the same way
        val scheduled = toolDispatcher(FakeScreen(), web = FakeWebPort(), runSpec = RunSpec(RunId("s"), "查", "t",
            provenance = RunProvenance(RunOrigin.Trigger, Attendance.Unattended)))
        assertFalse("phone_observe" in names(scheduled.offeredNow()))
        scheduled.execute(call("phone_launch_app", """{"package":"com.x"}"""))
        val now = names(scheduled.offeredNow())
        assertTrue("phone_observe" in now && "handle_obstacle" in now && "hand_to_user" !in now)
    }
}
