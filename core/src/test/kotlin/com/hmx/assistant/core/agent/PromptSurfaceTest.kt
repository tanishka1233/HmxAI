package com.hmx.assistant.core.agent

import com.hmx.assistant.core.model.TokenEstimate
import com.hmx.assistant.core.cap.root.RootPort
import com.hmx.assistant.core.cap.root.RootRun
import com.hmx.assistant.core.learn.knowledge.GuideCatalog
import com.hmx.assistant.core.learn.memory.MemoryItem
import com.hmx.assistant.core.learn.memory.MemoryPersistence
import com.hmx.assistant.core.learn.memory.MemoryStore
import com.hmx.assistant.core.learn.memory.UserUtterances
import com.hmx.assistant.core.model.ModelReply
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.StopReason
import com.hmx.assistant.core.cap.sandbox.FakeSandbox
import com.hmx.assistant.core.cap.sandbox.SandboxStatus
import com.hmx.assistant.core.testing.PromptSurface
import com.hmx.assistant.core.tool.FakeScreen
import com.hmx.assistant.core.tool.ToolDispatcher
import com.hmx.assistant.core.screen.vision.JvmTestImageOps
import com.hmx.assistant.core.screen.vision.VisionService
import com.hmx.assistant.core.screen.vision.says
import com.hmx.assistant.core.cap.web.FakeWebPort
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import com.hmx.assistant.core.assembly.toolDispatcher
import com.hmx.assistant.core.learn.knowledge.KnowledgeStore

/**
 * All prompt words visible to the model: complete system prompts for each ability combination, definition of each tool (name, description, parameters schema),
 * Cue words for internal roles. The gold sample must be word for word before and after reconstruction in core/src/test/resources/prompt-surface/;.
 * Regenerate: ./gradlew :core:test --tests '*PromptSurface*' -PupdateSnapshots
 */
class PromptSurfaceTest {
    private class Mem : MemoryPersistence {
        override fun load(): List<MemoryItem> = emptyList()
        override fun save(items: List<MemoryItem>) {}
    }

    private class Combo(val tools: () -> ToolDispatcher, val flags: SpeedFlags = SpeedFlags.OFF, val memory: MemoryStore? = null)

    private val bundled = KnowledgeStore(KnowledgeStore.loadBundled())
    private val LAYERS = linkedMapOf("chat" to emptyList(), "phone" to listOf("phone"), "web" to listOf("web"), "all" to listOf("phone", "web", "sandbox"))
    private val combos: Map<String, Combo> = linkedMapOf(
        "phone" to Combo({ toolDispatcher(FakeScreen()) }),
        "phone-inline-batch" to Combo({ toolDispatcher(FakeScreen(), inlineScreen = true) }, SpeedFlags(inlineScreen = true, batchSteps = true)),
        "phone-web" to Combo({ toolDispatcher(FakeScreen(), web = FakeWebPort()) }),
        "phone-sandbox-offline" to Combo({ toolDispatcher(FakeScreen(), sandbox = FakeSandbox(), workspace = { "w" }) }),
        "phone-web-sandbox-online" to Combo({
            toolDispatcher(FakeScreen(), web = FakeWebPort(), sandbox = FakeSandbox(SandboxStatus.Ready(network = true)), workspace = { "w" })
        }),
        "phone-sandbox-preparing" to Combo({ toolDispatcher(FakeScreen(), sandbox = FakeSandbox(SandboxStatus.NotInstalled), workspace = { "w" }) }),
        // The user has opened the root command on root phone
        "phone-root" to Combo({ toolDispatcher(FakeScreen(), root = object : RootPort {
            override suspend fun run(command: String, timeoutMs: Long): RootRun = RootRun.Unavailable
        }) }),
        "everything" to MemoryStore(Mem(), clock = { 1L }, ids = { "m" }).let { mem ->
            Combo({
                toolDispatcher(
                    FakeScreen(), visionEnabled = true, skills = GuideCatalog.loadBundled(), vision = VisionService(says(), JvmTestImageOps),
                    web = FakeWebPort(), inlineScreen = true, deepLinks = true,
                    memory = mem, utterances = UserUtterances(), sandbox = FakeSandbox(SandboxStatus.Ready(network = false)), workspace = { "w" },
                    personalSkills = com.hmx.assistant.core.learn.skills.InMemoryPersonalSkills(),
                    // Records of subtasks and previous rounds: history_read is only available if there is a previous round of running.
                    runSpec = com.hmx.assistant.core.run.RunSpec(com.hmx.assistant.core.run.RunId("t"), "t", "thread",
                        priorTurns = listOf(Turn("之前", "好", "succeeded", runId = "r1"))),
                    childHost = com.hmx.assistant.core.run.ChildRunHost { spec, _ ->
                        com.hmx.assistant.core.run.ChildResult(spec.id, com.hmx.assistant.core.run.ChildPhase.Completed, "") },
                    runRecords = NoRecords,
                )
            }, SpeedFlags(inlineScreen = true, batchSteps = true, deepLinks = true), mem)
        },
    )

    /** [open] Three groups were used in the previous round: they were all expanded at the beginning (provided by this task); otherwise, they were all closed, with only the entrance. */
    private fun offered(c: Combo, open: Boolean = true): FakeRequestCapture = runBlocking {
        val m = FakeRequestCapture()
        AgentLoop(m, c.tools(), SystemPrompt.identity(), flags = c.flags, memory = c.memory)
            .run("t", if (open) listOf(Turn("之前", "好", "succeeded", groups = listOf("phone", "web", "sandbox"))) else emptyList())
        m
    }

    /** The system prompt words when each group of each combination is unfolded (see layeredSurfaces for the closed appearance). */
    @Test fun systemPromptPerCombination() {
        for ((name, c) in combos) {
            val m = offered(c)
            PromptSurface.check("system/$name", PromptSurface.system(m.system!!, m.tools))
        }
    }

    @Test fun toolDefinitions() {
        // The tool with the same name may have several screens according to this task and may have several definitions (one more surface parameter). There is a short description when the entry tool is closed: each type is listed
        val all = combos.values.flatMap { offered(it).tools + offered(it, open = false).tools }
            .distinctBy { it.name + it.description + it.parametersJsonSchema }.sortedBy { it.name }
        PromptSurface.check("tools", PromptSurface.tools(all))
    }

    /**
     * The full picture of the first request in each situation after layering (system prompt word + the full text of the definition of each tool), the combination is the same as everything, and the tool is not confirmed according to the product path:
     * chat Only chat (keep them all), phone / web The group used in the previous round (expanded at the beginning), all Expand all three groups. The size is written separately in layers/sizes.
     */
    @Test fun layeredSurfaces() {
        val c = combos.getValue("everything")
        val sizes = StringBuilder()
        for ((name, groups) in LAYERS) {
            val m = FakeRequestCapture()
            val prior = if (groups.isEmpty()) emptyList() else listOf(Turn("之前", "好", "succeeded", groups = groups))
            runBlocking { AgentLoop(m, c.tools(), SystemPrompt.identity(), flags = c.flags, memory = c.memory, confirmations = null).run("t", prior) }
            PromptSurface.check("layers/$name", PromptSurface.layer(m.system!!, m.tools))
            val system = m.system!!.toByteArray().size
            val tools = m.tools.sumOf { (it.name + it.description + it.parametersJsonSchema).toByteArray().size }
            val tokens = TokenEstimate.of(listOf(com.hmx.assistant.core.model.Message(com.hmx.assistant.core.model.Role.User,
                listOf(Part.Text(m.system!! + m.tools.joinToString("") { it.name + it.description + it.parametersJsonSchema })), com.hmx.assistant.core.model.Author.MAX)))
            if (name in LAYERS) PromptBudgetGate.check(name, tokens)
            sizes.appendLine("$name: system $system bytes, ${m.tools.size} tools $tools bytes, total ${system + tools} bytes, ~$tokens tokens")
        }
        print(sizes)
        PromptSurface.check("layers/sizes", sizes.toString())
    }

    @Test fun proposedPromptTargetsAreTrackedWithoutMaskingCurrentBaseline() {
        assertEquals(
            mapOf("chat" to false, "phone" to false, "web" to false, "all" to false),
            PromptBudgetGate.targetCompatibility(),
        )
        assertEquals(
            mapOf("chat" to 8_000, "phone" to 18_000, "web" to 16_000, "all" to 28_000),
            PromptBudgetGate.targets(),
        )
    }

    @Test(expected = IllegalStateException::class)
    fun promptBudgetGateFailsAboveTheProposedTarget() {
        PromptBudgetGate.check("chat", 8_001)
    }

    @Test fun rolePrompts() {
        PromptSurface.check("roles", PromptSurface.roles())
    }

    /** Personality layer: fix the full text of the head, tail and body, and directly look at the differences when reviewing changes. When there is no personality, the other gold samples will not be affected. */
    @Test fun personaLayer() {
        PromptSurface.check("persona/layer", com.hmx.assistant.core.prompt.PersonaPrompt.layer("测试人格", "先给结论,再展开;少用感叹号。")!!)
    }

    /** After changing the name, the model can see more and different paragraphs: the identity paragraph, the description "MAX is the name of App", and the fixed head of the personality layer. */
    @Test fun personaRenamed() {
        val identity = SystemPrompt.identity("辉夜").substringBefore("\n\nPrinciples:")
        val layer = com.hmx.assistant.core.prompt.PersonaPrompt.layer("测试人格", "先给结论。", assistant = "辉夜")!!.substringBefore("\n\nWhat the persona may change")
        PromptSurface.check("persona/renamed", identity + "\n\n---\n\n" + layer)
    }

    /** Personality layer with options: fixed head and tail + sentence of options + written by the user. */
    @Test fun personaLayerWithOptions() {
        val style = com.hmx.assistant.core.prompt.PersonaStyle(
            base = com.hmx.assistant.core.prompt.PersonaStyle.Base.Crisp,
            emoji = com.hmx.assistant.core.prompt.PersonaStyle.Level.Less,
            length = com.hmx.assistant.core.prompt.PersonaStyle.Level.Less,
            progress = com.hmx.assistant.core.prompt.PersonaStyle.Level.Less,
        )
        PromptSurface.check("persona/layer-options", com.hmx.assistant.core.prompt.PersonaPrompt.layer("测试人格", "先给结论,再展开;少用感叹号。", style)!!)
    }

    @Test fun feedbackFromTools() {
        PromptSurface.check("feedback-tools", runBlocking { PromptSurfaceFeedback.tools() })
    }

    @Test fun feedbackFromLoop() {
        PromptSurface.check("feedback-loop", PromptSurfaceFeedback.loop())
    }

    private object NoRecords : com.hmx.assistant.core.run.record.RunRecords {
        override suspend fun summary(runId: String): com.hmx.assistant.core.run.record.RunSummary? = null
        override suspend fun events(runId: String) = emptyList<com.hmx.assistant.core.run.record.RunEvent>()
    }

    /** Only one reply is finish:. Write down the system prompts and tools for the request to start work. */
    private class FakeRequestCapture : com.hmx.assistant.core.model.ChatModel {
        override val capabilities = com.hmx.assistant.core.model.Capabilities(toolCalls = true, vision = false, contextTokens = 128_000, reasoning = false)
        var system: String? = null
        var tools: List<com.hmx.assistant.core.model.ToolSpec> = emptyList()
        override suspend fun complete(system: String, messages: List<com.hmx.assistant.core.model.Message>, tools: List<com.hmx.assistant.core.model.ToolSpec>): ModelReply {
            if (this.system == null) { this.system = system; this.tools = tools }
            return com.hmx.assistant.core.testing.answerReply("ok")
        }
    }
}
