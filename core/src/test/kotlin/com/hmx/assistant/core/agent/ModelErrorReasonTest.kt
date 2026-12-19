package com.hmx.assistant.core.agent

import com.hmx.assistant.core.model.ModelError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelErrorReasonTest {
    @Test fun rateLimitHasStableFailureCode() {
        val failure = StopRules.modelFailed(ModelError.RateLimited(null))
        assertEquals(FailKind.Model, failure.kind)
        assertEquals(FailureCode.ModelRateLimited, failure.code)
        assertEquals(null, StopRules.modelFailed(ModelError.Network()).code)
    }

    /** Can't find the model: If you know the model name, state which one it is, where to change it, and what the model name probably looks like; if you don't know, fall back to the general explanation. */
    @Test fun modelNotFoundNamesTheModel() {
        assertEquals(
            "Model \"gemini\" does not exist on this provider. Go to Settings › Model and check the model name " +
                "(use the full model ID; for example Gemini models look like gemini-flash-latest) or switch to the matching preset.",
            StopRules.modelFailed(ModelError.ModelNotFound("gemini")).reason,
        )
        assertEquals("Model not found. Check the model name and Base URL in Settings › Model.", StopRules.modelFailed(ModelError.ModelNotFound()).reason)
        assertEquals("Model \"gemini\" not found", ModelError.ModelNotFound("gemini").message)
    }

    /** 404 may also mean that the gateway or relay service is saying something else: when there are original words, the original words are used, it is not determined that the model does not exist, and the point at the end of the sentence is not repeated; when there are no original words, it is the same as above. */
    @Test fun modelNotFoundCarriesWhatTheServerSaid() {
        assertEquals(
            "When calling model \"group/rpa\", the server replied: none of group/rpa's models is ready. " +
                "The model name may be wrong, or the service may be temporarily unavailable. " +
                "Go to Settings › Model and check the model name (use the full model ID; " +
                "for example Gemini models look like gemini-flash-latest) or switch to the matching preset.",
            StopRules.modelFailed(ModelError.ModelNotFound("group/rpa", "none of group/rpa's models is ready")).reason,
        )
        assertEquals(
            "The server replied: The model `x` does not exist. The model name may be wrong, or the service may be temporarily unavailable. " +
                "Check the model name and Base URL in Settings › Model.",
            StopRules.modelFailed(ModelError.ModelNotFound("", "The model `x` does not exist.")).reason,
        )
        val said = StopRules.modelFailed(ModelError.ModelNotFound("m", "gone")).reason
        assertFalse(said.contains("does not exist on this provider"))
    }

    /** When quoting the original words of the server in the sentence, the three types of failures with the original words only remove the period at the end; the truncated ellipsis remains unchanged. */
    @Test fun quotedServerTextDropsOneTrailingPeriod() {
        fun reasons(detail: String) = listOf(
            StopRules.modelFailed(ModelError.ModelNotFound("m", detail)).reason,
            StopRules.modelFailed(ModelError.ChatGptNotEligible(detail)).reason,
            StopRules.modelFailed(ModelError.AccountPlanNotAllowed("ChatGPT", detail)).reason,
        )
        reasons("Not allowed.").forEach { assertTrue(it, it.contains("Not allowed.") && !it.contains("Not allowed..")) }
        reasons("不允许。").forEach { assertTrue(it, it.contains("不允许.") && !it.contains("不允许..")) }
        reasons("Not allowed").forEach { assertTrue(it, it.contains("Not allowed.")) }
        reasons("Too long…").forEach { assertTrue(it, it.contains("Too long….")) }
        reasons("Wait...").forEach { assertTrue(it, it.contains("Wait...") && !it.contains("Wait....")) }
    }

    /** This account cannot be used for models or models that do not support tools: state which one it is, where to change it, or go to the service provider's backend to activate it. */
    @Test fun modelNotAvailableNamesTheModel() {
        assertEquals(
            "Model \"qwen-max\" is not activated or not permitted for this account. " +
                "Go to Settings › Model and switch models, or activate it in the provider's dashboard.",
            StopRules.modelFailed(ModelError.ModelNotAvailable("qwen-max", "not activated")).reason,
        )
        assertEquals(
            "Model \"gemma\" does not support tool calls, and MAX needs tools to get work done. " +
                "Go to Settings › Model and switch to a model that supports tools.",
            StopRules.modelFailed(ModelError.ToolsUnsupported("gemma")).reason,
        )
    }

    /** When the thinking intensity is rejected by the server, the parameter error will be retained and pointed to the gear setting, and there will no longer be false positives of Base URL or interface type. */
    @Test fun rejectedReasoningEffortPointsToTheActualSetting() {
        val detail = "Invalid value: 'ultra'. Supported values are: 'none', 'minimal', 'low', 'medium', 'high', 'xhigh', and 'max'."
        val reason = StopRules.modelFailed(ModelError.ReasoningEffortRejected(detail)).reason
        assertTrue(reason.contains(detail.dropLast(1)))
        assertTrue(reason.contains("reasoning effort to default"))
        assertFalse(reason.contains("Base URL"))
        assertFalse(reason.contains("API type"))
    }

    /** The entire chain failed: the main message is the error of the main model, followed by the status code and one-line summary of each model (MK-1 Batch 2). */
    @Test fun chainFailedLeadsWithPrimaryAndListsTrail() {
        val primary = ModelError.RateLimited(null)
        val e = ModelError.ChainFailed(primary, listOf("inferx-main" to primary, "gemini-backup" to ModelError.Server(400)))
        val reason = StopRules.modelFailed(e).reason
        assertTrue(reason.startsWith(userReason(primary)))
        assertTrue(reason.contains("\"inferx-main\" HTTP 429"))
        assertTrue(reason.contains("\"gemini-backup\" HTTP 400"))
    }

    /** Disconnection has its own explanation, not mentioning Base URL; if it really cannot be parsed (the format does not match), it will prompt to check Base URL and the interface type. */
    @Test fun serverErrorIncludesQuotedDetailWhenPresentAndOmitsWhenBlank() {
        val withDetail = userReason(ModelError.Server(400, "Invalid schema: Pointer '/\$defs/Filter' does not exist."))
        assertTrue(withDetail.contains("HTTP 400: Invalid schema: Pointer '/\$defs/Filter' does not exist"))
        assertFalse(withDetail.contains("does not exist.)"))

        assertEquals("Model service error (HTTP 500). Try again later.", userReason(ModelError.Server(500, null)))
        assertEquals("Model service error (HTTP 502). Try again later.", userReason(ModelError.Server(502, "   ")))
        assertEquals("Model service error (HTTP 502). Try again later.", userReason(ModelError.Server(502, "<html><body>502 Bad Gateway</body></html>")))

        val redacted = userReason(ModelError.Server(400, "Invalid key sk-1234567890abcdef123456 or Bearer secretToken123456"))
        assertFalse(redacted.contains("sk-1234567890abcdef123456"))
        assertFalse(redacted.contains("secretToken123456"))
        assertTrue(redacted.contains("***"))
    }

    @Test fun streamCutIsNotBlamedOnConfiguration() {
        val cut = StopRules.modelFailed(ModelError.StreamCut()).reason
        assertTrue(cut.contains("cut off upstream"))
        assertTrue(cut.contains("retrying gives the same result"))
        assertFalse(cut.contains("Base URL"))
        assertFalse(cut.contains("API type"))
        assertTrue(StopRules.modelFailed(ModelError.BadResponse("流式响应不是合法 JSON")).reason.contains("Check that the Base URL and API type match"))
    }

    @Test fun freeUsageLimitIsNotReportedAsAccountQuota() {
        assertEquals(
            "The model account quota is used up. Check the provider account balance or plan.",
            userReason(ModelError.QuotaExceeded()),
        )
        val reason = StopRules.modelFailed(ModelError.FreeUsageLimit(503, "Free usage limit reached.")).reason
        assertTrue(reason.contains("anonymous free usage limit"))
        assertTrue(reason.contains("OpenCode Zen API key"))
        assertFalse(reason.equals("The model account quota is used up. Check the provider account balance or plan."))
        assertFalse(reason.contains("account quota is used up"))
    }

    @Test fun openCodeCredentialAndLocalServerFailuresAreDistinctAndRedacted() {
        val endpoint = userReason(ModelError.OpenCodeCredentialFailed("invalid_endpoint", "HTTP 404"))
        assertTrue(endpoint.contains("does not support the credential endpoint"))
        assertEquals(
            "The local OpenCode server rejected its loopback authentication while preparing the OpenCode Zen key. " +
                "Restart the server in Settings › Advanced › OpenCode agent, then try again.",
            userReason(ModelError.OpenCodeCredentialFailed("invalid_auth", "HTTP 401")),
        )
        val registration = userReason(
            ModelError.OpenCodeCredentialFailed("registration_failed", "Could not forward key=sk-1234567890abcdef123456"),
        )
        assertTrue(registration, registration.contains("could not pass the stored OpenCode Zen API key"))
        assertFalse(registration, registration.contains("sk-1234567890abcdef123456"))
        assertTrue(registration, registration.contains("***"))

        val local = userReason(ModelError.OpenCodeServerFailed("Could not reach the local server."))
        assertTrue(local, local.contains("local OpenCode server could not start or was lost"))
        assertTrue(local, local.contains("Could not reach the local server"))
        assertTrue(
            userReason(ModelError.OpenCodeServerFailed("<html><body>500</body></html>"))
                .contains("local OpenCode server could not start or was lost."),
        )
    }

    @Test fun chainFailureLabelsFreeLimitAndQuotaStatus() {
        val quota = ModelError.QuotaExceeded(402, "Insufficient balance")
        val free = ModelError.FreeUsageLimit(503, "Free usage limit reached.")
        val failed = StopRules.modelFailed(ModelError.ChainFailed(free, listOf("zen" to free, "paid" to quota))).reason
        assertTrue(failed.contains("\"zen\" HTTP 503"))
        assertTrue(failed.contains("\"paid\" HTTP 402"))
        assertTrue(failed.startsWith(userReason(free)))
    }
}
