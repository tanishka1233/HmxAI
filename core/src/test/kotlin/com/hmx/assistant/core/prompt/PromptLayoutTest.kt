package com.hmx.assistant.core.prompt

import com.hmx.assistant.core.agent.BatchRunner
import com.hmx.assistant.core.testing.PromptSurface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import com.hmx.assistant.core.testing.BATCHABLE
import com.hmx.assistant.core.assembly.allTools

/** prompts/'s layering rules (see prompts/README.md): senior management does not name tools, each tool has a description, no redundant files, and feedback is self-contained; each layer is capitalized. */
class PromptLayoutTest {
    private val root = File("src/main/resources/prompts")
    private fun files(layer: String) = File(root, layer).listFiles().orEmpty().filter { it.isFile }.map { it.name }.toSet()
    private fun size(layer: String) = File(root, layer).listFiles().orEmpty().filter { it.isFile }.sumOf { it.readBytes().size }

    private val toolNames = allTools().map { it.name } + BatchRunner.spec(BATCHABLE).name
    /** It is also the tool name of ordinary English words: system/ is used as a word as usual and does not count as a roll call. */
    private val plainWords = setOf("phone_screenshot", "phone_back", "wait", "phone_tap", "phone_scroll", "phone_swipe")

    @Test fun systemLayerNamesNoTools() {
        for (f in files("system")) {
            val text = File(root, "system/$f").readText()
            val named = toolNames.filter { it !in plainWords && Regex("(?<![A-Za-z_])${Regex.escape(it)}(?![A-Za-z_])").containsMatchIn(text) }
            assertTrue("system/$f names tools $named; tool rules belong in capabilities/ or tools/", named.isEmpty())
        }
    }

    /** The general rule for universal tools has always been to not name tools with any ability (it will still appear even if it doesn't have that ability). */
    @Test fun generalNamesNoCapabilityTool() {
        val text = File(root, "capabilities/general.md").readText()
        val named = allTools().filter { it.capability != null }.map { it.name }
            .filter { Regex("(?<![A-Za-z_])${Regex.escape(it)}(?![A-Za-z_])").containsMatchIn(text) }
        assertTrue("capabilities/general.md names capability tools $named; put them in that capability's section", named.isEmpty())
    }

    @Test fun everyToolHasExactlyOneDescriptionFile() {
        val used = allTools().associate { it.name to it.promptFile } + (BatchRunner.spec(BATCHABLE).name to "do_steps")
        val defs = allTools().associate { it.name to it.description } + (BatchRunner.spec(BATCHABLE).name to BatchRunner.spec(BATCHABLE).description)
        for ((tool, file) in used) {
            assertTrue("$tool: missing prompts/tools/$file.md", File(root, "tools/$file.md").isFile)
            // The description does come from this document: the placeholder in the template can be matched after being replaced with "any text"
            val template = File(root, "tools/$file.md").readText().trim()
            val pattern = template.split(Regex("\\{\\{[a-z0-9_]+}}")).joinToString(".+") { Regex.escape(it) }
            assertTrue("$tool does not load prompts/tools/$file.md", Regex(pattern).matches(defs.getValue(tool)))
        }
        assertEquals("orphan or missing files in prompts/tools", used.values.map { "$it.md" }.toSet(), files("tools"))
    }

    /**
     * The batched-step guidance is sent in every phone/web request, so it stays small; the wait conditions are documented
     * by the step fields, while these rules are not duplicated anywhere else.
     */
    @Test fun batchedStepGuidanceStaysConcise() {
        val text = File(root, "tools/do_steps.md").readText().trim()
        val bytes = text.toByteArray().size
        assertTrue("tools/do_steps.md grew to $bytes bytes; keep the per-request guidance near 1.1 KB", bytes <= 1_200)
        for (rule in listOf("same screen", "mixed_surface", "refs visible before the batch", "judge by looking", "timeout_s", "before claiming success")) {
            assertTrue("tools/do_steps.md must keep the rule: $rule", rule in text)
        }
    }

    /** Each entrance tool (also provided when the ability group is collected) has a short description, which is not redundant; the short description only names the tools registered for this task. */
    @Test fun everyEntryToolHasShortDescription() {
        val entries = allTools().filter { it.entry != null }.map { it.name }
        assertEquals(setOf("phone_launch_app", "phone_list_apps", "phone_set_alarm", "phone_set_timer", "phone_add_calendar_event", "phone_calendar_bulk_insert", "web_navigate", "web_read_page", "run_command", "list_folder_files", "audio_generate", "audio_transcribe", "speak", "image_generate", "video_frames", "video_generate"), entries.toSet())
        assertEquals(entries.map { "$it.md" }.toSet(), files("entries"))
        for (e in entries) {
            val text = File(root, "entries/$e.md").readText()
            val named = Regex("(?<![A-Za-z_])(?:phone|web)_[a-z_]+").findAll(text).map { it.value }.filter { it !in toolNames }.toList()
            assertTrue("entries/$e.md names unknown tools $named", named.isEmpty())
        }
    }

    @Test fun noOrphanFiles() {
        assertEquals(setOf("identity.md", "principles.md"), files("system"))
        assertEquals((listOf("phone", "app-access", "batch", "web", "sandbox", "audio", "transcribe", "image", "video", "general", "inline-screen", "channels", "groups", "handover", "root", "device_files", "mcp-lookup")).map { "$it.md" }.toSet(), files("capabilities"))
        assertEquals(Feedback.FILES.map { "$it.md" }.toSet(), files("feedback"))
        val roles = setOf("app_classifier", "describe", "intent_gate", "task_stages", "intent_decision", "locate", "memory_extract", "route_match", "route_decision", "skill_draft", "app_knowledge", "app_knowledge_input", "verifier", "outcome_judge", "user_screen", "view_image", "stop_summary", "conversation_title", "teach_skill", "notice_triage", "notice_learn", "notice_notes", "notice_day", "notice_week", "notice_month", "front_desk", "front_desk_phone")
        assertEquals(roles.map { "$it.md" }.toSet(), files("roles"))
        roles.forEach { assertTrue(Prompts.role(it).isNotBlank()) }
        assertEquals(setOf("README.md"), root.listFiles().orEmpty().filter { it.isFile }.map { it.name }.toSet())
    }

    /** Things written for users (skills, App knowledge, memory) must follow the user's language: these role descriptions are in Chinese, they must be clearly stated, otherwise the model will just write them in Chinese. */
    @Test fun learnedTextFollowsTheUsersLanguage() {
        listOf("skill_draft", "teach_skill", "app_knowledge", "memory_extract").forEach {
            val p = Prompts.role(it)
            assertTrue("$it 没有写明用用户的语言", "language of the \"target\"" in p || "language the user speaks" in p)
        }
    }

    /** Each key in the feedback directory has a code in use (according to the error code description, the entire section is taken by prefix). */
    @Test fun noOrphanFeedbackKeys() {
        val code = File("src/main/kotlin").walk().filter { it.extension == "kt" }.joinToString("\n") { it.readText() }
        val unused = Feedback.keys.filter { k -> "\"$k\"" !in code && !(k.startsWith("failure.") && "\"failure.\"" in code) }
        assertTrue("feedback keys not used by any code: $unused", unused.isEmpty())
    }

    /**
     * Each piece of feedback is self-contained: no blanks at the beginning or end (the newlines at the beginning and end will be removed when reading, and spellings separated by them will quietly lose words),
     * Code also must not concatenate a piece of feedback with other text using + or string templates; to join them, write the separators in the template and fill them via {{placeholders}}.
     */
    @Test fun feedbackEntriesAreSelfContained() {
        for (f in Feedback.FILES) for ((k, v) in Feedback.parse(File(root, "feedback/$f.md").readText())) {
            assertTrue("feedback $k starts or ends with whitespace", v == v.trim())
        }
        val problems = mutableListOf<String>()
        for (file in File("src/main/kotlin").walk().filter { it.extension == "kt" }) {
            val s = file.readText()
            for (m in Regex("""Feedback(\[|\.format\()""").findAll(s)) {
                val end = closing(s, m.range.last)
                val before = s.substring(0, m.range.first).trimEnd()
                val after = s.substring(end + 1).trimStart()
                if (before.endsWith("+") || after.startsWith("+") || before.endsWith("\${")) problems += "${file.name}: ${s.substring(m.range.first, end + 1).take(60)}"
            }
            // The name of the feedback (val X get() = Feedback…, fun x(…) = Feedback.format…) cannot be used for spelling.
            val names = Regex("""val ([A-Z_0-9]+): String get\(\) = Feedback""").findAll(s).map { it.groupValues[1] } +
                Regex("""fun ([a-zA-Z0-9]+)\([^)]*\) = Feedback\.format""").findAll(s).map { it.groupValues[1] }
            for (n in names.toSet()) {
                val used = Regex("""(\+\s*$n\b)|(\b$n\s*\+)|(\$$n\b)|(\$\{$n\b)""")
                // Other files may also be used
                File("src/main/kotlin").walk().filter { it.extension == "kt" }.forEach { g ->
                    used.find(g.readText())?.let { problems += "${g.name}: ${it.value} concatenates feedback $n" }
                }
            }
        }
        assertTrue("feedback used as part of a concatenation: $problems", problems.isEmpty())
    }

    /** Find matching closing brackets starting from the opening bracket [open]; skip the string. */
    private fun closing(s: String, open: Int): Int {
        var depth = 0
        var i = open
        while (i < s.length) {
            when (s[i]) {
                '"' -> { i++; while (s[i] != '"') { if (s[i] == '\\') i++; i++ } }
                '(', '[' -> depth++
                ')', ']' -> if (--depth == 0) return i
            }
            i++
        }
        error("unbalanced at $open")
    }

    /**
     * The size of each layer (bytes, UTF-8) is written into the gold pattern on the surface of the prompt word (prompt-surface/sizes.txt): there is no hard upper limit,
     * The growth can be seen in the submitted differences, and you can judge whether it is appropriate or not during the review.
     */
    @Test fun layerSizesRendered() {
        val text = buildString {
            for (layer in listOf("system", "capabilities", "tools", "entries", "feedback", "roles")) {
                appendLine("$layer: ${size(layer)} bytes, ${files(layer).size} files")
            }
        }
        print(text)
        PromptSurface.check("sizes", text)
    }
}
