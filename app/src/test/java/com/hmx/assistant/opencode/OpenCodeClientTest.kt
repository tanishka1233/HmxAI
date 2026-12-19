package com.hmx.assistant.opencode

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OpenCodeClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: OpenCodeClient

    @Before fun setUp() {
        server = MockWebServer().also { it.start() }
        val endpoint = OpenCodeEndpoint(server.url("/").toString().trimEnd('/'), "secret")
        client = OpenCodeClient(server = null, http = OkHttpClient(), fixed = endpoint)
    }

    @After fun tearDown() { server.shutdown() }

    @Test
    fun sendsBasicAuthAndParsesSessions() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"data":[{"id":"ses_1","title":"Fix bug","cost":0.12,"tokens":{"input":10,"output":20,"reasoning":0,"cache":{"read":0,"write":0}},"time":{"created":1,"updated":9}}]}""",
            ),
        )
        val sessions = client.sessions()
        assertEquals(1, sessions.size)
        assertEquals("Fix bug", sessions[0].title)
        assertEquals(10L, sessions[0].tokensIn)
        assertEquals(20L, sessions[0].tokensOut)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/session", request.path)
        assertEquals(Credentials.basic("opencode", "secret"), request.getHeader("Authorization"))
    }

    @Test
    fun listsFreeModelsFirstAndSkipsIncompleteModels() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"location":"x","data":[
                    {"id":"paid","modelID":"paid","providerID":"opencode","name":"Paid","cost":[{"input":1.0,"output":2.0,"cache":{"read":0,"write":0}}],"limit":{"context":1000}},
                    {"id":"free","modelID":"free","providerID":"opencode","name":"Free","cost":[{"input":0,"output":0,"cache":{"read":0,"write":0}}],"limit":{"context":2000}},
                    {"id":"broken","providerID":"opencode","name":"No modelID"}
                ]}""",
            ),
        )
        val models = client.models()
        assertEquals(listOf("free", "paid"), models.map { it.id })
        assertTrue(models[0].free)
        assertTrue(!models[1].free)
        assertEquals(2000L, models[0].context)
    }

    @Test
    fun parsesMessagesToolsAndErrors() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"data":[
                    {"id":"m1","time":{"created":1},"text":"hello","type":"user"},
                    {"id":"m2","time":{"created":2},"type":"assistant","agent":"build","model":{"id":"free","providerID":"opencode"},
                     "content":[
                        {"type":"reasoning","text":"thinking"},
                        {"type":"text","text":"answer"},
                        {"type":"tool","id":"t1","name":"bash","time":{"created":3},"state":{"status":"completed","input":{"command":"ls"},"content":[{"type":"text","text":"ok"}]}}
                     ]}
                ]}""",
            ),
        )
        val messages = client.messages("ses_1")
        assertEquals(2, messages.size)
        assertEquals("hello", messages[0].text)
        assertEquals("answer", messages[1].text)
        assertEquals("thinking", messages[1].reasoning)
        assertEquals(1, messages[1].tools.size)
        assertEquals("bash", messages[1].tools[0].name)
        assertEquals("completed", messages[1].tools[0].status)
    }

    @Test
    fun sendsPromptWithQueueAndPermissionDecision() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"data":{"id":"m1"}}"""))
        client.prompt("ses_1", "change the file", queue = true)
        val prompt = server.takeRequest()
        assertEquals("POST", prompt.method)
        assertEquals("/api/session/ses_1/prompt", prompt.path)
        assertTrue(prompt.body.readUtf8().contains("\"delivery\":\"queue\""))

        server.enqueue(MockResponse().setResponseCode(204))
        client.replyPermission("ses_1", "per_1", "once")
        val reply = server.takeRequest()
        assertEquals("/api/session/ses_1/permission/per_1/reply", reply.path)
        assertTrue(reply.body.readUtf8().contains("\"decision\":\"once\""))
    }

    @Test
    fun createsAgentSessionWithModelAndGeneratesWithInstructionEntry() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"data":{"id":"ses_1","title":"MAX chat","time":{"created":1,"updated":1}}}"""))
        val session = client.createSession(
            title = "MAX chat",
            agent = OpenCodeServer.CHAT_AGENT,
            model = OpenCodeModel("id-1", "upstream-1", "opencode", "Free", free = true, context = 1000),
        )
        assertEquals("ses_1", session.id)
        val create = server.takeRequest()
        assertEquals("POST", create.method)
        assertEquals("/api/session", create.path)
        val createBody = create.body.readUtf8()
        assertTrue(createBody.contains("\"agent\":\"max-chat\""))
        assertTrue(createBody.contains("\"model\":{\"id\":\"id-1\",\"providerID\":\"opencode\"}"))

        server.enqueue(MockResponse().setResponseCode(204))
        client.putInstructionEntry("ses_1", "max-00", "instructions")
        val put = server.takeRequest()
        assertEquals("PUT", put.method)
        assertEquals("/api/experimental/session/ses_1/instructions/entries/max-00", put.path)
        assertTrue(put.body.readUtf8().contains("\"value\":\"instructions\""))

        server.enqueue(
            MockResponse().setBody(
                """{"data":{"text":"Hi","tokens":{"input":5,"output":2,"reasoning":1,"cache":{"read":3,"write":4}},"cost":0}}""",
            ),
        )
        val generated = client.generate("ses_1", "Hello")
        assertEquals("Hi", generated.text)
        assertEquals(12, generated.inputTokens)
        assertEquals(3, generated.outputTokens)
        assertEquals(3, generated.cachedInputTokens)
        assertEquals(1, generated.reasoningTokens)
        assertTrue(generated.cacheReported)
        val generate = server.takeRequest()
        assertEquals("POST", generate.method)
        assertEquals("/api/session/ses_1/generate", generate.path)
        assertEquals("""{"prompt":"Hello"}""", generate.body.readUtf8())
    }

    @Test
    fun exposesApiErrorsWithTheirMessage() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(429).setBody("""{"message":"FreeUsageLimitError"}"""))
        val error = runCatching { client.sessions() }.exceptionOrNull()
        assertNotNull(error)
        assertTrue(error is OpenCodeApiException)
        assertEquals(429, (error as OpenCodeApiException).status)
        assertEquals("FreeUsageLimitError", error.message)
    }

    @Test
    fun streamsServerSentEvents() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                "data: {\"id\":\"e1\",\"type\":\"session.text.delta\",\"data\":{\"sessionID\":\"ses_1\",\"assistantMessageID\":\"m2\",\"ordinal\":0,\"delta\":\"Hi\"}}\n\n" +
                    "data: {\"id\":\"e2\",\"type\":\"session.idle\",\"data\":{\"sessionID\":\"ses_1\"}}\n\n",
            ),
        )
        val event = client.events().first()
        assertEquals("session.text.delta", event.type)
        assertEquals("ses_1", event.sessionID)
        assertEquals("m2", event.assistantMessageID)
        assertEquals("Hi", event.delta)
        assertEquals("/api/event", server.takeRequest().path)
    }
}
