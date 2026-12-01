package com.hmx.assistant.core.learn.teach

import com.hmx.assistant.core.model.Capabilities
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.ModelReply
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.StopReason
import com.hmx.assistant.core.model.ToolSpec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TeachDraftTest {
    private val id = "b".repeat(32)

    private class FixedModel(private val reply: String) : ChatModel {
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 8_000, reasoning = false)
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
            ModelReply(listOf(Part.Text(reply)), StopReason.EndTurn, null)
    }

    private suspend fun drafted(reply: String) = TeachDraft.draft(
        session(), route(), FixedModel(reply), emptySet(), null, emptySet(), { false }, 1_000L,
    )

    private fun session() = TeachSession(
        id = id,
        goal = "在小红书搜索装修并收藏第一条",
        phase = TeachPhase.Reviewing,
        steps = listOf(
            TeachStep(
                id = 1, atMs = 1_000L, packageName = "com.xingin.xhs", window = "首页",
                kind = TeachKind.Click, nodeName = "搜索", viewId = null,
                insufficient = false, sensitiveOmitted = false, needsClarification = false,
            ),
        ),
    )

    private fun route() = TeachRoute(
        steps = listOf(
            RouteStep("com.xingin.xhs", "启动 com.xingin.xhs", null),
            RouteStep("com.xingin.xhs", "[观察到] 点了「搜索」（com.xingin.xhs · 首页）", TeachKind.Click),
        ),
        apps = listOf(RouteApp("com.xingin.xhs", "com.xingin.xhs", false)),
        folded = listOf("切到「桌面」", "点了「小红书」"),
    )

    @Test fun requestTellsTheModelToUseDirectLaunchesAndLinks() {
        val req = TeachDraft.request(session(), route())
        assertTrue(req.contains("启动 com.xingin.xhs"))
        assertTrue(req.contains("directly"))
        assertTrue(req.contains("do not write") && req.contains("desktop"))
    }

    @Test fun requestCarriesTheFoldedHumanSteps() {
        val req = TeachDraft.request(session(), route())
        assertTrue(req.contains("Omitted by MAX direct-access capabilities"))
        assertTrue(req.contains("点了「小红书」"))
        assertTrue(req.contains("Typed text is not saved"))
    }

    @Test fun localAssemblyNeverMentionsTheDesktop() {
        val md = TeachDraft.assemble(session(), route(), "xhs-search")
        assertFalse(md.contains("桌面"))
        assertTrue(md.contains("启动 com.xingin.xhs"))
    }

    @Test fun localAssemblyKeepsTheEvidenceCaveats() {
        val md = TeachDraft.assemble(session(), route(), "xhs-search")
        assertTrue(md.contains(TeachSkill.NOT_ABSENT))
        assertTrue(md.contains(TeachSkill.NOT_TRIAL_RUN))
        assertTrue(md.contains(TeachSkill.STOP_IF_UNMATCHED))
    }

    /** The model should be written in whatever language the target is; if the skill text does not include "observation" in Chinese, the model draft cannot be discarded. */
    @Test fun modelDraftInTheGoalLanguageIsKeptWithoutChineseEvidenceLabels() = runBlocking {
        val reply = """
            ---
            name: xhs-search-save
            display: Search Xiaohongshu and save the first note
            description: When the user wants to search Xiaohongshu and save a note.
            apps: [com.xingin.xhs]
            aliases: [save a xiaohongshu note]
            source: demonstrated
            ---
            ## entrance
            Open Xiaohongshu directly. The search icon is at the top of the home feed.
            ## steps
            1. Open Xiaohongshu.
            2. Search for the requested keyword and open the first note.
            3. Tap the star at the bottom right to save it.
            ## What's easy to make mistakes
            The star is the third icon in the bottom bar, not the heart.
            ## How to calculate it (verify evidence)
            The star turns yellow and a "Saved" toast appears.
            ## When to stop and hand it over to the user
            Stop if a login wall appears.
        """.trimIndent()
        val skill = drafted(reply)
        assertNotNull(skill)
        assertTrue(skill!!.skill.markdown.contains("The star is the third icon in the bottom bar"))
        assertFalse(skill.skill.markdown.contains("This document was organized by the device from the demonstrated route"))
        assertTrue("保留的模型稿要标成模型写的", skill.byModel)
    }

    /** When the model draft is not formed, it can still be returned to the machine for sorting, so the entire demonstration will not be lost. */
    @Test fun brokenModelDraftFallsBackToLocalAssembly() = runBlocking {
        val skill = drafted("Just a sentence, no sections at all.")
        assertNotNull(skill)
        assertTrue(skill!!.skill.markdown.contains("This document was organized by the device from the demonstrated route"))
        assertFalse("本机整理的稿不能被标成模型写的", skill.byModel)
    }

    /** The model will not accept its manuscript if it says "the test run was successful": the supplementary source reminder cannot whitewash this sentence. */ @Test fun modelClaimingATrialRunFallsBackToTheLocalAssembly() = runBlocking {
        val reply = """
            ---
            name: xhs-search-save
            display: 小红书搜装修并收藏
            description: 当我说「帮我找装修案例并收藏第一条」时用
            apps: [com.xingin.xhs]
            aliases: []
            source: demonstrated
            ---
            ## entrance
            直接打开小红书。
            ## steps
            1. 点搜索，输入关键词。
            ## What's easy to make mistakes
            收藏在右下角，不是小心心。
            ## How to calculate it (verify evidence)
            已经试跑成功，底部显示已收藏。
            ## When to stop and hand it over to the user
            遇到登录页就停。
        """.trimIndent()
        val skill = drafted(reply)
        assertNotNull(skill)
        assertFalse("声称试跑成功的模型稿不能收", skill!!.skill.markdown.contains("已经试跑成功"))
        assertTrue(skill.skill.markdown.contains("This document was organized by the device from the demonstrated route"))
    }

    /** The only route left is "activate App", which cannot produce skills: a demonstration without real operation should not become an empty shell. */
    @Test fun aRouteWithoutAnyRealActionProducesNoSkill() = runBlocking {
        val onlyLaunch = TeachRoute(
            steps = listOf(RouteStep("com.xingin.xhs", "启动 com.xingin.xhs", null)),
            apps = listOf(RouteApp("com.xingin.xhs", "com.xingin.xhs", false)),
            folded = emptyList(),
        )
        assertNull(TeachDraft.draft(session(), onlyLaunch, null, emptySet(), null, emptySet(), { false }, 1_000L))
    }
}
