package com.hmx.assistant.settings

import com.hmx.assistant.core.model.Capabilities
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.model.ListedModel
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.ModelError
import com.hmx.assistant.core.model.ModelReply
import com.hmx.assistant.core.model.ModelRole
import com.hmx.assistant.core.model.ModelSession
import com.hmx.assistant.core.model.StopReason
import com.hmx.assistant.core.model.ToolSpec
import com.hmx.assistant.core.model.Usage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.KeyGenerator

class ModelRouteTraceTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @After fun clearTrace() = ModelRouteTrace.clear()

    private fun store() = ProviderStore(tmp.newFolder("providers"), AesGcmKeyCipher { key }) { cfg, _, _, _ ->
        object : ChatModel {
            override val name = cfg.model
            override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 64_000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
                ModelReply(emptyList(), StopReason.EndTurn, Usage(1, 1))
        }
    }

    private fun ProviderStore.connectOne(name: String, vararg models: String): Provider =
        connect(name, ProviderConfig.Kind.OpenAiCompat, "https://${name.lowercase()}.test/v1", "k", models.map { ListedModel(it) })

    private fun ProviderStore.member(p: Provider, model: String): String = ensureConfig(p.id, model,
        Capabilities(toolCalls = true, vision = false, contextTokens = 64_000, reasoning = false))!!

    @Test fun hostKeepsOnlyTheHost() {
        assertEquals("generativelanguage.googleapis.com",
            ModelRouteTrace.host("https://generativelanguage.googleapis.com/v1beta/models?key=secret"))
        assertNull(ModelRouteTrace.host(null))
        assertNull(ModelRouteTrace.host("  "))
        assertNull(ModelRouteTrace.host("not a url"))
    }

    @Test fun categoryIsNormalizedAndNeverCarriesServerText() {
        assertEquals("chatgpt_limit", ModelRouteTrace.category(ModelError.ChatGptLimitReached()))
        assertEquals("rate_limited", ModelRouteTrace.category(ModelError.RateLimited(null)))
        assertEquals("server", ModelRouteTrace.category(ModelError.Server(503, "internal detail")))
        assertEquals("network", ModelRouteTrace.category(ModelError.Network()))
        assertEquals("other", ModelRouteTrace.category(ModelError.ContentRefused()))
        assertEquals(503, ModelRouteTrace.httpStatus(ModelError.Server(503)))
        assertNull(ModelRouteTrace.httpStatus(ModelError.RateLimited(null)))
    }

    @Test fun selectionRecordsProviderModelHostAndOverrideSource() {
        ModelRouteTrace.clear()
        val s = store()
        val gem = s.connectOne("Gemini", "gemini-2.5-flash")
        val gemId = s.member(gem, "gemini-2.5-flash")
        assertTrue(s.choose(ModelRole.Main, RoleChoice.Model(gemId)))

        val global = ModelRouteTrace.selection(s, RouteEntry.InternalChat, ModelRole.Main, null)
        assertEquals(RouteEntry.InternalChat, global.entry)
        assertEquals("Gemini", global.provider)
        assertEquals("gemini-2.5-flash", global.model)
        assertEquals("gemini.test", global.host)
        assertEquals("global", global.selection)
        assertEquals("entry=internal_chat stage=select role=main provider_id=${gem.id} provider=Gemini model=gemini-2.5-flash host=gemini.test selection=global fallbacks=0", global.line())

        val override = ModelRouteTrace.selection(s, RouteEntry.InternalChat, ModelRole.Main, ModelChoice.Model(gemId))
        assertEquals("conversation", override.selection)
        assertEquals(listOf(global, override), ModelRouteTrace.recent())
    }

    @Test fun chainFailureOutcomeIsMarkedAsFallback() {
        val primary = ModelError.Server(503)
        val chain = ModelError.ChainFailed(primary, listOf("gemini" to primary, "chatgpt" to ModelError.ChatGptLimitReached()))
        val record = ModelRouteTrace.outcome(RouteEntry.InternalChat, chain)
        assertEquals("failed", record.outcome)
        assertEquals("chain_failed", record.category)
        assertEquals("server", record.fallbackReason)
        assertEquals("chatgpt:chatgpt_limit", record.fallbackMembers)
        assertEquals(503, record.http)
        assertTrue(record.fallbackUsed)
        assertTrue(record.line().contains("fallback=used"))
    }

    @Test fun successOutcomeCarriesNoErrorCategory() {
        val record = ModelRouteTrace.success(RouteEntry.InternalChat)
        assertEquals("ok", record.outcome)
        assertNull(record.category)
        assertNull(record.http)
        assertTrue(!record.fallbackUsed)
    }
}
