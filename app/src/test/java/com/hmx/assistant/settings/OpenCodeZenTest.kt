package com.hmx.assistant.settings

import com.hmx.assistant.core.model.Capabilities
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.model.ListedModel
import com.hmx.assistant.core.model.ModelReply
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.StopReason
import com.hmx.assistant.core.model.Usage
import com.hmx.assistant.core.model.OpenAiCompatModel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.KeyGenerator

class OpenCodeZenTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val caps = Capabilities(toolCalls = true, vision = false, contextTokens = 200_000, reasoning = true)

    @Test fun recognizesOnlyTheZenGateway() {
        assertTrue(OpenCodeZen.isZenEndpoint(OpenCodeZen.BASE_URL))
        assertTrue(OpenCodeZen.isZenEndpoint("https://opencode.ai/inference/openai/v1/"))
        assertFalse(OpenCodeZen.isZenEndpoint("https://opencode.ai/zen/go/v1"))
        assertFalse(OpenCodeZen.isZenEndpoint("https://example.test/inference/openai/v1"))
        assertFalse(OpenCodeZen.isZenEndpoint("http://opencode.ai/inference/openai/v1"))
        assertFalse(OpenCodeZen.isZenEndpoint(null))
    }

    @Test fun recognizesFreeModelsFromPriceOrName() {
        assertTrue(OpenCodeZen.isFreeModelId("big-pickle"))
        assertTrue(OpenCodeZen.isFreeModelId("deepseek-v4.1-flash-free"))
        assertFalse(OpenCodeZen.isFreeModelId("gpt-live-1"))
        val cfg = cfg("big-pickle")
        assertTrue(OpenCodeZen.isBridgeModel(cfg, null, null))
        assertTrue(OpenCodeZen.isBridgeModel(cfg.copy(model = "deepseek-v4.1-flash-free"), null, ListedModel("x")))
        // The catalog price is authoritative: a model with a paid price never goes through the free bridge.
        assertFalse(OpenCodeZen.isBridgeModel(cfg.copy(model = "gpt-5"), null, ListedModel("gpt-5", free = false)))
        assertTrue(OpenCodeZen.isBridgeModel(cfg.copy(model = "gpt-live-1"), null, ListedModel("gpt-live-1", free = true)))
        // OpenCode Go is a separate subscription endpoint and keeps its normal adapter.
        assertFalse(OpenCodeZen.isBridgeModel(cfg.copy(baseUrl = "https://opencode.ai/zen/go/v1"), null, null))
        assertFalse(OpenCodeZen.isBridgeModel(cfg.copy(baseUrl = "https://example.test/v1"), null, null))
        // A listed per-model endpoint on the Zen gateway (for example Responses) is still the same free bridge.
        assertTrue(
            OpenCodeZen.isBridgeModel(
                cfg.copy(model = "muse-ember-1.1-free"),
                com.hmx.assistant.core.model.ModelEndpoint(
                    com.hmx.assistant.core.model.ModelProtocol.Responses,
                    OpenCodeZen.BASE_URL,
                ),
                null,
            ),
        )
    }

    @Test fun providerStoreRoutesOnlyFreeZenConfigurationsThroughTheBridge() = runTest {
        val bridged = mutableListOf<String>()
        val store = ProviderStore(
            tmp.root,
            AesGcmKeyCipher { key },
            openCodeChatFactory = { cfg, _, _ ->
                bridged += cfg.model
                object : ChatModel {
                    override val capabilities: Capabilities get() = cfg.capabilities
                    override suspend fun complete(system: String, messages: List<com.hmx.assistant.core.model.Message>, tools: List<com.hmx.assistant.core.model.ToolSpec>): ModelReply =
                        ModelReply(listOf(Part.Text("bridge")), StopReason.EndTurn, Usage(0, 0))
                }
            },
        )
        val free = store.buildModel(cfg("big-pickle"), "key", null, ClientSetup())
        assertFalse(free is OpenAiCompatModel)
        assertEquals(listOf("big-pickle"), bridged)

        val paid = store.buildModel(cfg("gpt-5"), "key", null, ClientSetup())
        assertTrue(paid is OpenAiCompatModel)
        val go = store.buildModel(
            cfg("big-pickle").copy(baseUrl = "https://opencode.ai/zen/go/v1"),
            "key",
            null,
            ClientSetup(),
        )
        assertTrue(go is OpenAiCompatModel)
        assertEquals(listOf("big-pickle"), bridged)
    }

    @Test fun probeUsesTheBridgeAndAcceptsAToolCall() = runTest {
        val store = ProviderStore(
            tmp.root,
            AesGcmKeyCipher { key },
            openCodeChatFactory = { _, _, _ ->
                object : ChatModel {
                    override val capabilities: Capabilities get() = caps
                    override suspend fun complete(
                        system: String,
                        messages: List<com.hmx.assistant.core.model.Message>,
                        tools: List<com.hmx.assistant.core.model.ToolSpec>,
                    ): ModelReply = ModelReply(
                        listOf(Part.ToolCall("c1", tools.single().name, "{}")),
                        StopReason.ToolUse,
                        Usage(1, 1),
                    )
                }
            },
        )
        val result = store.probe(
            kind = ProviderConfig.Kind.OpenAiCompat,
            baseUrl = OpenCodeZen.BASE_URL,
            apiKey = null,
            sessionHeader = null,
            model = "big-pickle",
            endpoint = null,
            caps = caps,
        )
        assertEquals(ProbeResult.ToolCalled, result)
    }

    private fun cfg(model: String) = ProviderConfig(
        id = "cfg-$model",
        kind = ProviderConfig.Kind.OpenAiCompat,
        baseUrl = OpenCodeZen.BASE_URL,
        model = model,
        capabilities = caps,
        name = "OpenCode Zen",
    )
}
