package com.hmx.assistant.opencode

import com.hmx.assistant.core.model.Author
import com.hmx.assistant.core.model.Capabilities
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.ModelError
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.Role
import com.hmx.assistant.core.model.StopReason
import com.hmx.assistant.core.model.ToolSpec
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OpenCodeChatTest {
    private lateinit var server: MockWebServer
    private lateinit var client: OpenCodeClient

    @Before fun setUp() {
        server = MockWebServer().also { it.start() }
        client = OpenCodeClient(
            server = null,
            http = OkHttpClient(),
            fixed = OpenCodeEndpoint(server.url("/").toString().trimEnd('/'), "secret"),
        )
    }

    @After fun tearDown() { server.shutdown() }

    private val caps = Capabilities(toolCalls = true, vision = false, contextTokens = 200_000, reasoning = true)

    @Test fun renderPutsHistoryAndToolsInInstructionsAndLastUserInPrompt() {
        val tools = listOf(ToolSpec("get_time", "Returns the time.", """{"type":"object","properties":{}}"""))
        val messages = listOf(
            Message(Role.User, listOf(Part.Text("old question")), Author.User),
            Message(Role.Assistant, listOf(Part.Text("old answer")), Author.MAX),
            Message(Role.User, listOf(Part.Text("new question")), Author.User),
        )
        val (instruction, prompt) = OpenCodeChatProtocol.render("SYSTEM PROMPT", messages, tools)
        assertEquals("new question", prompt)
        assertTrue(instruction.contains("SYSTEM PROMPT"))
        assertTrue(instruction.contains("old question"))
        assertTrue(instruction.contains("old answer"))
        assertTrue(instruction.contains("get_time"))
        assertFalse(instruction.contains("new question"))
    }

    @Test fun renderKeepsToolResultsInHistoryWithContinuationPrompt() {
        val messages = listOf(
            Message(Role.User, listOf(Part.Text("run it")), Author.User),
            Message(Role.Assistant, listOf(Part.ToolCall("c1", "get_time", "{}")), Author.MAX),
            Message(Role.User, listOf(Part.ToolResult("c1", "12:00", false)), Author.User),
        )
        val (instruction, prompt) = OpenCodeChatProtocol.render("SYS", messages, emptyList())
        assertTrue(instruction.contains("Tool result for c1"))
        assertTrue(instruction.contains("12:00"))
        assertTrue(instruction.contains("<current_request>"))
        assertTrue(prompt.isNotBlank())
    }

    @Test fun parsesFencedToolCallsAndText() {
        val tools = listOf(ToolSpec("get_time", "Returns the time.", "{}"))
        val reply = OpenCodeChatProtocol.parse(
            OpenCodeGenerateResult(
                text = "Let me check.\n```tool_call\n{\"name\":\"get_time\",\"arguments\":{\"zone\":\"UTC\"}}\n```",
                inputTokens = 12,
                outputTokens = 5,
                cachedInputTokens = 3,
                reasoningTokens = 1,
                cacheReported = true,
            ),
            tools,
        )
        assertEquals(StopReason.ToolUse, reply.stopReason)
        assertEquals(Part.Text("Let me check."), reply.parts.filterIsInstance<Part.Text>().single())
        val call = reply.parts.filterIsInstance<Part.ToolCall>().single()
        assertEquals("get_time", call.name)
        assertEquals("""{"zone":"UTC"}""", call.argsJson)
        assertEquals(12, reply.usage?.inputTokens)
        assertEquals(5, reply.usage?.outputTokens)
        assertEquals(3, reply.usage?.cachedInputTokens)
        assertEquals(1, reply.usage?.reasoningTokens)
        assertTrue(reply.usage?.cacheReported == true)
    }

    @Test fun parsesOpenAiStyleAndArrayToolCalls() {
        val tools = listOf(ToolSpec("a", "", "{}"), ToolSpec("b", "", "{}"))
        val reply = OpenCodeChatProtocol.parse(
            OpenCodeGenerateResult(
                text = """{"tool_calls":[{"id":"call_1","function":{"name":"a","arguments":"{\"x\":1}"}},{"name":"b","arguments":{"y":2}}]}""",
            ),
            tools,
        )
        assertEquals(StopReason.ToolUse, reply.stopReason)
        val calls = reply.parts.filterIsInstance<Part.ToolCall>()
        assertEquals(listOf("a", "b"), calls.map { it.name })
        assertEquals("""{"x":1}""", calls[0].argsJson)
        assertEquals("""{"y":2}""", calls[1].argsJson)
        assertEquals("call_1", calls[0].id)
    }

    @Test fun doesNotTreatCodeBlocksAsToolCallsWithoutTools() {
        val reply = OpenCodeChatProtocol.parse(
            OpenCodeGenerateResult(text = "Example:\n```json\n{\"name\":\"anything\"}\n```"),
            emptyList(),
        )
        assertEquals(StopReason.EndTurn, reply.stopReason)
        assertTrue(reply.parts.filterIsInstance<Part.ToolCall>().isEmpty())
        assertTrue(reply.parts.filterIsInstance<Part.Text>().single().text.contains("anything"))
    }

    @Test fun chunksStayUnderTheLimitAndReassembleExactly() {
        val text = buildString { repeat(120) { append("line $it: ").append("你好").append('\n') } }
        val chunks = OpenCodeChatProtocol.chunks(text, maxBytes = 100)
        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.toByteArray(Charsets.UTF_8).size <= 100 })
        assertEquals(text, chunks.joinToString(""))
    }

    @Test fun choosesFreeDefaultsAndSkipsRetiredModels() {
        val stale = model("tidepool-alpha-free", free = true)
        val paid = model("paid", free = false)
        val pickle = model("big-pickle", free = true)
        val anotherFree = model("other-free", free = true)
        val models = listOf(stale, paid, anotherFree, pickle)
        assertEquals(pickle, OpenCodeModelChoice.choose(null, models))
        assertEquals(anotherFree, OpenCodeModelChoice.choose(anotherFree, models))
        // A retired current model is not kept.
        assertEquals(pickle, OpenCodeModelChoice.choose(stale, models))
        assertEquals(anotherFree, OpenCodeModelChoice.nextFree(pickle, models))
        assertEquals(null, OpenCodeModelChoice.nextFree(pickle, models, exclude = setOf("other-free")))
        assertTrue(OpenCodeModelChoice.isStale("tidepool-alpha-free"))
        assertFalse(OpenCodeModelChoice.isStale("big-pickle"))
    }

    @Test fun fallsBackToAnotherFreeModelWhenTheConfiguredOneIsUnavailable() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"data":[
                    {"id":"stale-free","modelID":"stale-free","providerID":"opencode","name":"Stale","cost":[{"input":0,"output":0}],"limit":{"context":1000}},
                    {"id":"fresh-free","modelID":"fresh-free","providerID":"opencode","name":"Fresh","cost":[{"input":0,"output":0}],"limit":{"context":1000}}
                ]}""",
            ),
        )
        // First attempt with the configured stale model fails upstream.
        server.enqueue(MockResponse().setBody("""{"data":{"id":"ses_1","title":"MAX chat","time":{"created":1,"updated":1}}}"""))
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(
            MockResponse().setResponseCode(503)
                .setBody("""{"_tag":"ServiceUnavailableError","message":"Upstream request failed: Model is unavailable.","service":"session generation"}"""),
        )
        server.enqueue(MockResponse().setResponseCode(204))
        // Retry with the next free model succeeds.
        server.enqueue(MockResponse().setBody("""{"data":{"id":"ses_2","title":"MAX chat","time":{"created":1,"updated":1}}}"""))
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(
            MockResponse().setBody(
                """{"data":{"text":"Hello from Zen","tokens":{"input":10,"output":4,"reasoning":2,"cache":{"read":3,"write":1}},"cost":0}}""",
            ),
        )
        server.enqueue(MockResponse().setResponseCode(204))

        val model = OpenCodeChatModel(client, "stale-free", caps)
        val reply = model.complete(
            "SYS",
            listOf(Message(Role.User, listOf(Part.Text("Hi")), Author.User)),
            emptyList(),
        )
        assertEquals("Hello from Zen", reply.parts.filterIsInstance<Part.Text>().single().text)
        assertEquals(14, reply.usage?.inputTokens)
        assertEquals(6, reply.usage?.outputTokens)

        val list = server.takeRequest()
        assertEquals("/api/model", list.path)
        val create1 = server.takeRequest()
        assertEquals("/api/session", create1.path)
        val create1Body = create1.body.readUtf8()
        assertTrue(create1Body.contains("\"agent\":\"max-chat\""))
        assertTrue(create1Body.contains("\"id\":\"stale-free\""))
        val put1 = server.takeRequest()
        assertEquals("PUT", put1.method)
        assertEquals("/api/experimental/session/ses_1/instructions/entries/max-00", put1.path)
        assertTrue(put1.body.readUtf8().contains("SYS"))
        val gen1 = server.takeRequest()
        assertEquals("/api/session/ses_1/generate", gen1.path)
        assertEquals("""{"prompt":"Hi"}""", gen1.body.readUtf8())
        assertEquals("DELETE", server.takeRequest().method)
        val create2 = server.takeRequest()
        assertTrue(create2.body.readUtf8().contains("\"id\":\"fresh-free\""))
        val put2 = server.takeRequest()
        assertEquals("/api/experimental/session/ses_2/instructions/entries/max-00", put2.path)
        val gen2 = server.takeRequest()
        assertEquals("/api/session/ses_2/generate", gen2.path)
        assertEquals("DELETE", server.takeRequest().method)
    }

    @Test fun mapsUpstreamErrors() {
        assertTrue(
            OpenCodeChatProtocol.mapError(
                OpenCodeApiException(503, "Upstream request failed: Model is unavailable."),
            ) is ModelError.ModelNotAvailable,
        )
        assertTrue(
            OpenCodeChatProtocol.mapError(OpenCodeApiException(429, "FreeUsageLimitError"))
                is ModelError.FreeUsageLimit,
        )
        assertTrue(
            OpenCodeChatProtocol.mapError(OpenCodeApiException(401, "Unauthorized"))
                is ModelError.Auth,
        )
    }

    @Test fun separatesAnonymousFreeLimitFromGenuineQuotaAndAuth() {
        // The exact observed shape: OpenCode wraps the free-limit refusal as HTTP 503 with a human message.
        val observedRaw = OpenCodeChatProtocol.mapError(
            OpenCodeApiException(
                503,
                "Free usage limit reached. Connect a provider or subscribe to OpenCode Go to keep going, or switch models.",
            ),
        )
        assertTrue(observedRaw is ModelError.FreeUsageLimit)
        val observed = observedRaw as ModelError.FreeUsageLimit
        assertEquals(503, observed.status)
        assertTrue(observed.detail.contains("Free usage limit reached"))

        val shortRaw = OpenCodeChatProtocol.mapError(OpenCodeApiException(503, "Free usage limit reached."))
        assertTrue(shortRaw is ModelError.FreeUsageLimit)
        assertEquals(503, (shortRaw as ModelError.FreeUsageLimit).status)

        val compactRaw = OpenCodeChatProtocol.mapError(OpenCodeApiException(429, "FreeUsageLimitError"))
        assertTrue(compactRaw is ModelError.FreeUsageLimit)
        val compact = compactRaw as ModelError.FreeUsageLimit
        assertEquals(429, compact.status)
        assertEquals("FreeUsageLimitError", compact.detail)

        // Free-limit wording wins over the generic "usage limit" quota marker.
        val mixed = OpenCodeChatProtocol.mapError(OpenCodeApiException(503, "Free usage limit reached: usage limit"))
        assertTrue(mixed is ModelError.FreeUsageLimit)

        // Genuine account quota/billing errors stay QuotaExceeded and keep status/detail.
        val paymentRaw = OpenCodeChatProtocol.mapError(OpenCodeApiException(402, "Insufficient balance for this account."))
        assertTrue(paymentRaw is ModelError.QuotaExceeded)
        val payment = paymentRaw as ModelError.QuotaExceeded
        assertEquals(402, payment.status)
        assertTrue(payment.detail.contains("Insufficient balance"))

        val insufficient = OpenCodeChatProtocol.mapError(OpenCodeApiException(429, """{"error":{"type":"insufficient_quota"}}"""))
        assertTrue(insufficient is ModelError.QuotaExceeded)
        assertEquals(429, (insufficient as ModelError.QuotaExceeded).status)

        // Auth wins even if a proxy adds quota/free-limit text; 429 rate limit stays distinct.
        assertTrue(OpenCodeChatProtocol.mapError(OpenCodeApiException(401, "Unauthorized usage limit")) is ModelError.Auth)
        assertTrue(OpenCodeChatProtocol.mapError(OpenCodeApiException(403, "Forbidden Free usage limit reached")) is ModelError.Auth)
        val rate = OpenCodeChatProtocol.mapError(OpenCodeApiException(429, "Rate limit exceeded, too many requests"))
        assertTrue(rate is ModelError.RateLimited)

        val notFound = OpenCodeChatProtocol.mapError(OpenCodeApiException(404, "Model does not exist"), "sk-test-secret")
        assertTrue(notFound is ModelError.ModelNotFound)
        assertEquals("Model does not exist", (notFound as ModelError.ModelNotFound).detail)

        val server = OpenCodeChatProtocol.mapError(OpenCodeApiException(503, "Upstream service temporarily unavailable"))
        assertTrue(server is ModelError.Server)
        assertEquals(503, (server as ModelError.Server).status)
    }

    @Test fun redactsSecretEchoedInMappedErrorDetail() {
        val secret = "zen-secret-value-123456"
        val mapped = OpenCodeChatProtocol.mapError(
            OpenCodeApiException(503, "Provider rejected key $secret for usage limit"),
            secret,
        )
        assertTrue(mapped is ModelError.QuotaExceeded)
        val detail = (mapped as ModelError.QuotaExceeded).detail
        assertFalse(detail.contains(secret))
        assertTrue(detail.contains("***"))

        val free = OpenCodeChatProtocol.mapError(
            OpenCodeApiException(503, "Free usage limit reached for $secret"),
            secret,
        )
        assertTrue(free is ModelError.FreeUsageLimit)
        assertFalse((free as ModelError.FreeUsageLimit).detail.contains(secret))
    }

    @Test fun completeReportsFreeUsageLimitWithoutAccountQuotaMessage() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"data":[{"id":"big-pickle","modelID":"big-pickle","providerID":"opencode","name":"Big Pickle","cost":[{"input":0,"output":0}],"limit":{"context":1000}}]}""",
            ),
        )
        server.enqueue(MockResponse().setBody("""{"data":{"id":"ses_1","title":"MAX chat","time":{"created":1,"updated":1}}}"""))
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(
            MockResponse().setResponseCode(503).setBody(
                """{"_tag":"ServiceUnavailableError","message":"Free usage limit reached. Connect a provider or subscribe to OpenCode Go to keep going, or switch models.","service":"session generation"}""",
            ),
        )
        server.enqueue(MockResponse().setResponseCode(204))
        val reported = mutableListOf<ModelError>()
        val model = OpenCodeChatModel(client, "big-pickle", caps, onDiagnostic = { reported += it })
        val error = runCatching {
            model.complete("SYS", listOf(Message(Role.User, listOf(Part.Text("Hi")), Author.User)), emptyList())
        }.exceptionOrNull()
        assertTrue(error is ModelError.FreeUsageLimit)
        assertEquals(503, (error as ModelError.FreeUsageLimit).status)
        assertEquals(listOf(error), reported)
    }

    private fun model(id: String, free: Boolean) = OpenCodeModel(
        id = id,
        modelID = id,
        providerID = "opencode",
        name = id,
        free = free,
        context = 1000,
    )
}
