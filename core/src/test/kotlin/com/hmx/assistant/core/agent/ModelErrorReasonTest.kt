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
            "模型「gemini」在这个服务商那里不存在。去设置 › 模型,检查模型名(要填完整的模型 ID,比如 Gemini 的模型名类似 gemini-flash-latest)或改用对应的预设。",
            StopRules.modelFailed(ModelError.ModelNotFound("gemini")).reason,
        )
        assertEquals("找不到该模型,请到设置 › 模型检查模型名和 Base URL 是否正确。", StopRules.modelFailed(ModelError.ModelNotFound()).reason)
        assertEquals("找不到模型「gemini」", ModelError.ModelNotFound("gemini").message)
    }

    /** 404 may also mean that the gateway or relay service is saying something else: when there are original words, the original words are used, it is not determined that the model does not exist, and the point at the end of the sentence is not repeated; when there are no original words, it is the same as above. */
    @Test fun modelNotFoundCarriesWhatTheServerSaid() {
        assertEquals(
            "调用模型「group/rpa」时服务端回复：none of group/rpa's models is ready。可能是模型名不对，或者服务那边暂时不可用。" +
                "去设置 › 模型,检查模型名(要填完整的模型 ID,比如 Gemini 的模型名类似 gemini-flash-latest)或改用对应的预设。",
            StopRules.modelFailed(ModelError.ModelNotFound("group/rpa", "none of group/rpa's models is ready")).reason,
        )
        assertEquals(
            "服务端回复：The model `x` does not exist。可能是模型名不对，或者服务那边暂时不可用。请到设置 › 模型检查模型名和 Base URL 是否正确。",
            StopRules.modelFailed(ModelError.ModelNotFound("", "The model `x` does not exist.")).reason,
        )
        val said = StopRules.modelFailed(ModelError.ModelNotFound("m", "gone")).reason
        assertFalse(said.contains("不存在"))
    }

    /** When quoting the original words of the server in the sentence, the three types of failures with the original words only remove the period at the end; the truncated ellipsis remains unchanged. */
    @Test fun quotedServerTextDropsOneTrailingPeriod() {
        fun reasons(detail: String) = listOf(
            StopRules.modelFailed(ModelError.ModelNotFound("m", detail)).reason,
            StopRules.modelFailed(ModelError.ChatGptNotEligible(detail)).reason,
            StopRules.modelFailed(ModelError.AccountPlanNotAllowed("ChatGPT", detail)).reason,
        )
        reasons("Not allowed.").forEach { assertTrue(it, it.contains("Not allowed。") && !it.contains("Not allowed.")) }
        reasons("不允许。").forEach { assertTrue(it, it.contains("不允许。") && !it.contains("不允许。。")) }
        reasons("Not allowed").forEach { assertTrue(it, it.contains("Not allowed。")) }
        reasons("Too long…").forEach { assertTrue(it, it.contains("Too long…。")) }
        reasons("Wait...").forEach { assertTrue(it, it.contains("Wait...。")) }
    }

    /** This account cannot be used for models or models that do not support tools: state which one it is, where to change it, or go to the service provider's backend to activate it. */
    @Test fun modelNotAvailableNamesTheModel() {
        assertEquals(
            "模型「qwen-max」这个账号没开通或没权限用。去设置 › 模型换一个模型，或到服务商后台开通。",
            StopRules.modelFailed(ModelError.ModelNotAvailable("qwen-max", "not activated")).reason,
        )
        assertEquals(
            "模型「gemma」不支持调用工具,Mika 干活要靠工具。去设置 › 模型换一个会调用工具的模型。",
            StopRules.modelFailed(ModelError.ToolsUnsupported("gemma")).reason,
        )
    }

    /** When the thinking intensity is rejected by the server, the parameter error will be retained and pointed to the gear setting, and there will no longer be false positives of Base URL or interface type. */
    @Test fun rejectedReasoningEffortPointsToTheActualSetting() {
        val detail = "Invalid value: 'ultra'. Supported values are: 'none', 'minimal', 'low', 'medium', 'high', 'xhigh', and 'max'."
        val reason = StopRules.modelFailed(ModelError.ReasoningEffortRejected(detail)).reason
        assertTrue(reason.contains(detail.dropLast(1)))
        assertTrue(reason.contains("思考强度改为默认"))
        assertFalse(reason.contains("Base URL"))
        assertFalse(reason.contains("接口类型"))
    }

    /** The entire chain failed: the main message is the error of the main model, followed by the status code and one-line summary of each model (MK-1 Batch 2). */
    @Test fun chainFailedLeadsWithPrimaryAndListsTrail() {
        val primary = ModelError.RateLimited(null)
        val e = ModelError.ChainFailed(primary, listOf("inferx-main" to primary, "gemini-backup" to ModelError.Server(400)))
        val reason = StopRules.modelFailed(e).reason
        assertTrue(reason.startsWith(userReason(primary)))
        assertTrue(reason.contains("「inferx-main」 HTTP 429"))
        assertTrue(reason.contains("「gemini-backup」 HTTP 400"))
    }

    /** Disconnection has its own explanation, not mentioning Base URL; if it really cannot be parsed (the format does not match), it will prompt to check Base URL and the interface type. */
    @Test fun serverErrorIncludesQuotedDetailWhenPresentAndOmitsWhenBlank() {
        val withDetail = userReason(ModelError.Server(400, "Invalid schema: Pointer '/\$defs/Filter' does not exist."))
        assertTrue(withDetail.contains("HTTP 400: Invalid schema: Pointer '/\$defs/Filter' does not exist"))
        assertFalse(withDetail.contains("does not exist.)"))

        assertEquals("模型服务出错(HTTP 500),请稍后再试。", userReason(ModelError.Server(500, null)))
        assertEquals("模型服务出错(HTTP 502),请稍后再试。", userReason(ModelError.Server(502, "   ")))
        assertEquals("模型服务出错(HTTP 502),请稍后再试。", userReason(ModelError.Server(502, "<html><body>502 Bad Gateway</body></html>")))

        val redacted = userReason(ModelError.Server(400, "Invalid key sk-1234567890abcdef123456 or Bearer secretToken123456"))
        assertFalse(redacted.contains("sk-1234567890abcdef123456"))
        assertFalse(redacted.contains("secretToken123456"))
        assertTrue(redacted.contains("***"))
    }

    @Test fun streamCutIsNotBlamedOnConfiguration() {
        val cut = StopRules.modelFailed(ModelError.StreamCut()).reason
        assertTrue(cut.contains("连接就在上游被断开了"))
        assertTrue(cut.contains("重试后"))
        assertFalse(cut.contains("Base URL"))
        assertFalse(cut.contains("接口类型"))
        assertTrue(StopRules.modelFailed(ModelError.BadResponse("流式响应不是合法 JSON")).reason.contains("请检查 Base URL 和接口类型是否匹配"))
    }
}
