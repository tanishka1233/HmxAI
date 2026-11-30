package com.hmx.assistant.core.agent

import com.hmx.assistant.core.net.ProxyFailure
import com.hmx.assistant.core.safety.guard.GuardVerdict
import com.hmx.assistant.core.model.ModelError
import com.hmx.assistant.core.tool.Outcome
import kotlinx.serialization.json.JsonPrimitive

/**
 * Stopping rules: When does the task end and with what outcome (abandonment, guard calls to stop, model error, no answer given, run out of steps). Don’t be here after it’s done:
 * The reply without tool call is the answer, which is checked by the loop and handed over. Pure function; the instructions shown to the user in the ending are not sent to the model.
 */
internal object StopRules {
    /** After an action is executed: if you give up, press it to end; otherwise, stop when the guard ([stop], screen guard or guard of a tool that does not move the screen) calls to stop. None for null, continue to do it. */
    fun afterAction(outcome: Outcome?, stop: GuardVerdict?): TaskState? = when (outcome) {
        is Outcome.Failure -> TaskState.Failed(outcome.message, FailKind.GaveUp)
        else -> stop?.let(::guard)
    }

    /** After the number of steps is used up, the tool is adjusted in the last round (only end_not_done is given): give up and press it to end, otherwise the number of steps is used up. */
    fun afterFinalTurn(outcome: Outcome?, maxSteps: Int): TaskState = when (outcome) {
        is Outcome.Failure -> TaskState.Failed(outcome.message, FailKind.GaveUp)
        else -> stepLimit(maxSteps)
    }

    fun stepLimit(maxSteps: Int) = TaskState.Failed("已达到 $maxSteps 步上限,任务没有完成。", FailKind.StepLimit)

    /** When the closing request itself fails or the result is still not handed over, the ending will be based on the reason that triggered the closing, and the number of steps will not be falsely reported. */
    fun closeoutFailed(reason: Closeout, maxSteps: Int): TaskState.Failed = when (reason) {
        Closeout.StepLimit -> stepLimit(maxSteps)
        Closeout.Completed -> TaskState.Failed("任务进度已经完成,但模型没有给出结果。", FailKind.Model)
        Closeout.NoNewData -> TaskState.Failed("连续 ${NewDataTracker.LIMIT} 次没有读到新数据,任务已停止。", FailKind.Guard)
    }

    /** After being reminded once, the model still responded with empty words (or was truncated by the output upper limit). */
    fun noAnswer() = TaskState.Failed("模型停止了操作,没有给出回答。", FailKind.Model)

    /** After being returned once, the model's tool call comes back as text (see [LeakedToolCall]): Do not hand over the original markup as an answer. */
    fun toolCallAsText() = TaskState.Failed("模型的工具调用没有被服务端识别,原样作为文字返回了,没能执行。", FailKind.Model)

    /** The model call failed (it still doesn't work after trying again, or it doesn't work even if you try again). */
    fun modelFailed(e: Throwable): TaskState.Failed = when (e) {
        is ModelError.TaskBudgetExceeded -> TaskState.Failed(userReason(e), FailKind.TokenLimit)
        is ModelError.DailyBudgetExceeded -> TaskState.Failed(userReason(e), FailKind.TokenLimit)
        is ModelError.ProactiveBudgetExceeded -> TaskState.Failed(userReason(e), FailKind.TokenLimit)
        is ModelError.RateLimited -> TaskState.Failed(userReason(e), FailKind.Model, FailureCode.ModelRateLimited)
        is ModelError -> TaskState.Failed(userReason(e), FailKind.Model)
        else -> TaskState.Failed("模型调用异常:${e.message ?: e::class.simpleName}", FailKind.Model)
    }

    fun guard(v: GuardVerdict): TaskState.Failed {
        val treeBlind = v.evidence["treeBlind"] == JsonPrimitive(true)
        val why = when (v.code) {
            "repeating_action" -> "同一个操作反复执行仍没有效果"
            "no_progress" -> if (treeBlind) "读不到这个界面的控件,点击和滑动画面也没有反应,该应用可能不响应 MAX 的自动化操作"
                else "操作多次后画面一直没有变化"
            "read_loop" -> "页面没有变化,反复读也读不出要找的内容"
            "too_many_failures" -> "操作连续失败"
            "sandbox_loop" -> "同一条命令原样重复仍然失败"
            else -> "触发了操作保护"
        }
        return TaskState.Failed("已安全停止(${v.code}):$why。", FailKind.Guard)
    }
}

internal fun userReason(e: ModelError): String = when (e) {
    is ModelError.Auth -> "模型服务拒绝了请求:API Key 无效或没有权限。请在设置里检查 API Key 是否填写正确、是否有权使用该模型。"
    is ModelError.IllegalHeader -> "API Key 含有无法使用的字符。请在设置 › 模型里只粘贴密钥本身，不要带说明文字、换行或表情。"
    is ModelError.QuotaExceeded -> "模型账户额度已用完,请检查服务商账户的余额或套餐。"
    is ModelError.TaskBudgetExceeded -> "已达到本任务 ${e.limit} Token 的预算上限,任务没有完成。"
    is ModelError.DailyBudgetExceeded ->
        "服务商「${e.providerName}」已达到今天 ${e.limit} Token 的预算上限,任务没有完成。本地日期变更后会自动恢复。"
    // The active ability is not called in the task, and it will not reach this point normally; if it does, it will only be explained truthfully and the user will not be prompted to change anything.
    is ModelError.ProactiveBudgetExceeded -> "主动能力已达到今天的预算上限。本地日期变更后会自动恢复。"
    is ModelError.ModelNotFound -> {
        // 404 does not necessarily mean that the model name is wrong (the address is wrong, or the gateway or transfer service says otherwise): if there are original words, follow the original words, and it is not determined that the model does not exist.
        val check = if (e.model.isEmpty()) "请到设置 › 模型检查模型名和 Base URL 是否正确。"
            else "去设置 › 模型,检查模型名(要填完整的模型 ID,比如 Gemini 的模型名类似 gemini-flash-latest)或改用对应的预设。"
        when {
            e.detail.isNotEmpty() ->
                (if (e.model.isEmpty()) "" else "调用模型「${e.model}」时") +
                    "服务端回复：${quoted(e.detail)}。可能是模型名不对，或者服务那边暂时不可用。$check"
            e.model.isEmpty() -> "找不到该模型,$check"
            else -> "模型「${e.model}」在这个服务商那里不存在。$check"
        }
    }
    is ModelError.ModelNotAvailable ->
        "模型「${e.model.ifEmpty { "当前模型" }}」这个账号没开通或没权限用。去设置 › 模型换一个模型，或到服务商后台开通。"
    is ModelError.ToolsUnsupported ->
        "模型「${e.model.ifEmpty { "当前模型" }}」不支持调用工具,MAX 干活要靠工具。去设置 › 模型换一个会调用工具的模型。"
    is ModelError.ContextTooLong -> "对话内容超出了模型的上下文长度,请换用上下文更长的模型,或把任务拆小一些。"
    is ModelError.ContentRefused -> "模型拒绝处理该内容,请调整任务描述或换一个模型。"
    is ModelError.ReasoningEffortRejected ->
        "模型不接受所选的思考强度。服务端回复：${quoted(e.detail)}。请到设置 › 模型,把思考强度改为默认或服务端支持的档位。"
    is ModelError.ServiceTierRejected ->
        "OpenAI 不接受所选的响应速度。" +
            (if (e.detail.isBlank()) "" else "服务端回复：${quoted(e.detail)}。") +
            "请到设置 › 模型 › 服务商，打开该模型，将响应速度改为默认或其他可用档位。"
    is ModelError.RateLimited -> "模型服务限流,重试后仍然请求太频繁。请稍后再试,或检查账户的调用频率限制。"
    is ModelError.Network -> "连接模型服务失败,重试后仍然不通。请检查网络和 Base URL。"
    is ModelError.Proxy -> when (e.failure) {
        ProxyFailure.Unreachable ->
            "连不上网络代理,或代理没有转发这个请求,重试后仍然不通。请检查代理是否开着、设置 › 网络代理 里的地址和端口是否正确;不需要代理时把它清空。"
        ProxyFailure.AuthFailed -> "网络代理拒绝了账号或密码(HTTP 407)。请在设置 › 网络代理 里检查代理地址中的用户名和密码。"
    }
    is ModelError.Server -> {
        val detail = safeServerDetail(e.detail)
        if (detail != null) "模型服务出错(HTTP ${e.status}: $detail),请稍后再试。"
        else "模型服务出错(HTTP ${e.status}),请稍后再试。"
    }
    is ModelError.StreamCut ->
        "模型的回复还没传完,连接就在上游被断开了,重试后仍然如此。常见原因是网络不稳,或中转服务、网关的空闲超时太短(模型长时间思考时容易碰上)。请稍后再试。"
    is ModelError.BadResponse -> "${e.message}。请检查 Base URL 和接口类型是否匹配。"
    is ModelError.ChatGptLimitReached ->
        "ChatGPT 额度用完了,稍后再试。用量可以在 ChatGPT 设置 › 用量(chatgpt.com/settings/usage)查看;Plus 每 5 小时的额度和其他用 ChatGPT 登录的 App 共用。也可以先换一个模型。"
    is ModelError.ChatGptNotEligible ->
        "这个账号不能在其他 App 里用 ChatGPT 额度(需要 Plus 或 Pro,并且所在地区和账号设置允许)。${if (e.detail.isEmpty()) "" else "服务端说明:${quoted(e.detail)}。"}可以换一个模型。"
    is ModelError.SignInExpired -> "${e.account} 登录已失效,请在设置 › 模型里重新用 ${e.account} 登录。"
    is ModelError.AccountPlanNotAllowed ->
        "你的 ${e.account} 订阅档位不能用这个接口(HTTP 403)。${if (e.detail.isEmpty()) "" else "服务端说明:${quoted(e.detail)}。"}可以改用 ${e.account} 的 API Key,或在设置 › 模型里换一个模型。"
    is ModelError.ChainFailed -> {
        // The main message is the initial error of the main model (generated according to its type above), followed by the status code and one-line summary of each model in the entire chain (MK-1 Batch 2)
        val trail = e.entries.joinToString("；") { (name, err) ->
            "「$name」${chainErrorTag(err)}：${err.message.orEmpty().lineSequence().firstOrNull().orEmpty().take(80)}"
        }
        userReason(e.primary) + "本任务把整条备援链都试过了，全部失败：$trail。"
    }
    is ModelError.GroupUnavailable ->
        "模型组「${e.group}」没有可用的模型${if (e.detail.isEmpty()) "" else "(${e.detail})"}。请到设置 › 模型检查组成员是否启用、能力是否符合,或稍后再试。"
    is ModelError.GroupExhausted ->
        "模型组「${e.group}」的模型都达到限额了${if (e.detail.isEmpty()) "" else "(${e.detail})"}。请稍后再试或调整组设置。"
}

/** The short label of each error in the chain failure record: write the HTTP status code if you can recognize it, and write the fault name for the rest. */
private fun chainErrorTag(e: ModelError): String = when (e) {
    is ModelError.Server -> " HTTP ${e.status}"
    is ModelError.RateLimited -> " HTTP 429"
    is ModelError.Auth -> " " + RetryPolicy.label(e)
    else -> " ${RetryPolicy.label(e)}"
}

private fun safeServerDetail(raw: String?): String? {
    val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (trimmed.startsWith("<!", ignoreCase = true) ||
        trimmed.startsWith("<html", ignoreCase = true) ||
        trimmed.startsWith("<head", ignoreCase = true) ||
        trimmed.startsWith("<body", ignoreCase = true)
    ) return null
    val normalized = trimmed.replace(Regex("""\s+"""), " ")
    val masked = com.hmx.assistant.core.run.record.Redactor.text(normalized).trim()
    return masked.takeIf { it.isNotEmpty() }?.let(::quoted)
}

/** Quoting the original words of the server in the sentence: remove the period at the end (which comes with the original words), and add its own "." from the sentence that quoted it; the ellipsis (truncated "...", "...") does not change. */
private fun quoted(detail: String): String =
    when {
        detail.endsWith("..") -> detail
        detail.endsWith(".") || detail.endsWith("。") -> detail.dropLast(1)
        else -> detail
    }
