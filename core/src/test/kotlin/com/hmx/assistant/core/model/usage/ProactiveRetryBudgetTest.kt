package com.hmx.assistant.core.model.usage

import com.hmx.assistant.core.model.Author
import com.hmx.assistant.core.model.BearerToken
import com.hmx.assistant.core.model.Capabilities
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.ModelError
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.ResponsesModel
import com.hmx.assistant.core.model.Role
import com.hmx.assistant.core.model.Usage
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The upper limit of requests for active abilities is calculated based on the actual HTTP requests issued. The adapter will send it again by itself in a call (here we use a service that does not recognize the include parameter:
 * The first request is 400, remove the parameters and send another one), these will not be recorded in the ledger until the call is completed - you must add them and check the upper limit again before sending again.
 */
class ProactiveRetryBudgetTest {
    private val limit = ProactiveBudget.DEFAULT_DAILY_LIMIT
    private val cap = ProactiveBudget.callLimit(limit)
    private val ok = "data: " + """{"type":"response.output_text.delta","delta":"ok"}""" + "\n\n" +
        "data: " + """{"type":"response.completed","response":{"status":"completed","usage":{"input_tokens":1,"output_tokens":1}}}""" + "\n\n"
    private val rejectsInclude = """{"error":{"param":"include","message":"reasoning.encrypted_content unsupported"}}"""

    private class Run(val server: MockWebServer, var calls: Long, limit: Long) {
        var checks = 0
        var retryChecks = 0
        private val sink = object : UsageSink {
            override fun record(source: UsageSource, usage: Usage?) = Unit
            override fun record(source: UsageSource, usage: Usage?, httpAttempts: Int) { calls += httpAttempts }
        }
        val model = ResponsesModel(
            server.url("/v1").toString().trimEnd('/'), BearerToken.fixed("local-test-key"), "test-model",
            Capabilities(toolCalls = true, vision = false, contextTokens = 32_000, reasoning = false), OkHttpClient(),
        ).metered(
            UsageSource("p", "local test", "test-model", UsagePurpose.Proactive), sink,
            beforeCall = { checks++; ProactiveBudget.check(0, limit, calls) },
            beforeRetry = { _, started -> retryChecks++; ProactiveBudget.check(0, limit, calls + started) },
        )
        suspend fun ask() = model.complete("s", listOf(Message(Role.User, listOf(Part.Text("hi")), Author.MAX)), emptyList())
    }

    // Only the last quota is left: the first request has been sent, but the service does not recognize the parameters and needs to send another one - it will not be sent, and the number of times stops at the upper limit.
    @Test fun aRetryInsideOneCallDoesNotGoPastTheLastRemainingRequest() = runTest {
        val server = MockWebServer().apply { start() }
        try {
            server.enqueue(MockResponse().setResponseCode(400).setBody(rejectsInclude))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(ok))
            val run = Run(server, cap - 1, limit)
            try {
                run.ask()
                fail("should have stopped at the cap")
            } catch (e: ModelError.ProactiveBudgetExceeded) {
                assertTrue(e.byCalls)
            }
            assertEquals(1, server.requestCount)
            assertEquals("发出去的那一个照实记账", cap, run.calls)
            assertEquals(1, run.checks)
            assertEquals(1, run.retryChecks)
        } finally {
            server.shutdown()
        }
    }

    // When the quota is sufficient, it will be reissued as usual, and both requests will be accounted for.
    @Test fun aRetryStillGoesOutWhileThereIsRoom() = runTest {
        val server = MockWebServer().apply { start() }
        try {
            server.enqueue(MockResponse().setResponseCode(400).setBody(rejectsInclude))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(ok))
            val run = Run(server, cap - 2, limit)
            run.ask()
            assertEquals(2, server.requestCount)
            assertEquals(cap, run.calls)
            assertEquals(1, run.retryChecks)
        } finally {
            server.shutdown()
        }
    }
}
