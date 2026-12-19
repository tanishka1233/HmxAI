package com.hmx.assistant.core.agent

import com.hmx.assistant.core.net.ProxyFailure
import com.hmx.assistant.core.safety.guard.GuardVerdict
import com.hmx.assistant.core.model.ModelError
import com.hmx.assistant.core.tool.Outcome
import kotlinx.serialization.json.JsonPrimitive

/**
 * Stopping rules: when the task ends and with what outcome (give-up, guard stop, model error, no answer, step limit).
 * The ending text shown to the user is not sent to the model.
 */
internal object StopRules {
    /** After an action: a give-up outcome ends the task; otherwise stop when the guard ([stop], screen guard or a non-moving tool guard) asks to stop. Null means continue. */
    fun afterAction(outcome: Outcome?, stop: GuardVerdict?): TaskState? = when (outcome) {
        is Outcome.Failure -> TaskState.Failed(outcome.message, FailKind.GaveUp)
        else -> stop?.let(::guard)
    }

    /** After the last allowed step, the tool set is reduced to end_not_done only: a give-up ends the task, otherwise it is a step limit. */
    fun afterFinalTurn(outcome: Outcome?, maxSteps: Int): TaskState = when (outcome) {
        is Outcome.Failure -> TaskState.Failed(outcome.message, FailKind.GaveUp)
        else -> stepLimit(maxSteps)
    }

    fun stepLimit(maxSteps: Int) = TaskState.Failed("Reached the $maxSteps step limit; the task did not finish.", FailKind.StepLimit)

    /** The same call ran [repeats] times with identical arguments on the same screen and the screen did not move (R23). */
    fun repeatLoop(tool: String, repeats: Int) = TaskState.Failed(
        "Stopped safely (repeating_action): \"$tool\" ran $repeats times with the same arguments on the same screen and nothing changed. " +
            "Trying a different action or telling MAX what is blocking you will get further.",
        FailKind.Guard,
    )

    /** The closing request itself failed, so the ending uses the reason that triggered closing instead of falsely reporting a step limit. */
    fun closeoutFailed(reason: Closeout, maxSteps: Int): TaskState.Failed = when (reason) {
        Closeout.StepLimit -> stepLimit(maxSteps)
        Closeout.Completed -> TaskState.Failed("Task progress was complete, but the model did not give a result.", FailKind.Model)
        Closeout.NoNewData -> TaskState.Failed("Stopped after ${NewDataTracker.LIMIT} reads in a row with no new data.", FailKind.Guard)
    }

    /** After one reminder, the model still replied with nothing (or the reply was cut off by the output limit). */
    fun noAnswer() = TaskState.Failed("The model stopped acting without giving an answer.", FailKind.Model)

    /** After one retry, the model's tool call came back as text (see [LeakedToolCall]): never hand the raw markup to the user as an answer. */
    fun toolCallAsText() = TaskState.Failed("The server did not recognize the model's tool call and returned it as text, so it could not run.", FailKind.Model)

    /** The model call failed (still failing after retrying). */
    fun modelFailed(e: Throwable): TaskState.Failed = when (e) {
        is ModelError.TaskBudgetExceeded -> TaskState.Failed(userReason(e), FailKind.TokenLimit)
        is ModelError.DailyBudgetExceeded -> TaskState.Failed(userReason(e), FailKind.TokenLimit)
        is ModelError.ProactiveBudgetExceeded -> TaskState.Failed(userReason(e), FailKind.TokenLimit)
        is ModelError.RateLimited -> TaskState.Failed(userReason(e), FailKind.Model, FailureCode.ModelRateLimited)
        is ModelError.FreeUsageLimit -> TaskState.Failed(userReason(e), FailKind.Model)
        is ModelError -> TaskState.Failed(userReason(e), FailKind.Model)
        else -> TaskState.Failed("Model call failed: ${e.message ?: e::class.simpleName}", FailKind.Model)
    }

    fun guard(v: GuardVerdict): TaskState.Failed {
        val treeBlind = v.evidence["treeBlind"] == JsonPrimitive(true)
        val why = when (v.code) {
            "repeating_action" -> "the same action repeated with no effect"
            "no_progress" -> if (treeBlind) "the controls on this screen cannot be read, and taps and swipes do nothing; this app may not respond to MAX's automation"
                else "the screen did not change after several actions"
            "read_loop" -> "the page did not change, and repeated reads did not find what was needed"
            "too_many_failures" -> "actions failed repeatedly"
            "sandbox_loop" -> "the same command failed again unchanged"
            else -> "an action guard was triggered"
        }
        return TaskState.Failed("Stopped safely (${v.code}): $why.", FailKind.Guard)
    }
}

internal fun userReason(e: ModelError): String = when (e) {
    is ModelError.Auth -> "The model service rejected the request: the API key is invalid or lacks permission. Check in Settings that the API key is correct and allowed to use this model."
    is ModelError.IllegalHeader -> "The API key contains characters that cannot be used. In Settings › Model, paste only the key itself, without notes, line breaks or emoji."
    is ModelError.QuotaExceeded -> "The model account quota is used up. Check the provider account balance or plan."
    is ModelError.FreeUsageLimit ->
        "The OpenCode Zen anonymous free usage limit is used up. Add your OpenCode Zen API key in Settings › Model, or try again later. This is not your account balance or plan quota."
    is ModelError.OpenCodeCredentialFailed -> when (e.category) {
        "invalid_endpoint" ->
            "The installed OpenCode CLI does not support the credential endpoint needed to pass your OpenCode Zen API key. Update OpenCode in Settings › Advanced › OpenCode agent, then try again."
        "invalid_auth" ->
            "The local OpenCode server rejected its loopback authentication while preparing the OpenCode Zen key. Restart the server in Settings › Advanced › OpenCode agent, then try again."
        else -> {
            val detail = safeServerDetail(e.detail)
            "MAX could not pass the stored OpenCode Zen API key to the local OpenCode server. Check the key and update OpenCode in Settings › Advanced › OpenCode agent, then try again." +
                (detail?.let { " Details: $it." } ?: "")
        }
    }
    is ModelError.OpenCodeServerFailed -> {
        val detail = safeServerDetail(e.detail)
        if (detail != null) "The local OpenCode server could not start or was lost: $detail. Open Settings › Advanced › OpenCode agent to check the installation, then try again."
        else "The local OpenCode server could not start or was lost. Open Settings › Advanced › OpenCode agent to check the installation, then try again."
    }
    is ModelError.TaskBudgetExceeded -> "This task has reached its ${e.limit} token budget; the task did not finish."
    is ModelError.DailyBudgetExceeded ->
        "Provider \"${e.providerName}\" has reached today's ${e.limit} token budget; the task did not finish. It resets when the local date changes."
    // The proactive capability is not called in a task, so this normally never happens; if it does, only explain it truthfully.
    is ModelError.ProactiveBudgetExceeded -> "The proactive capability has reached today's budget. It resets when the local date changes."
    is ModelError.ModelNotFound -> {
        // A 404 does not necessarily mean the model name is wrong (the address may be wrong, or the gateway may be saying something else): when there is original text, follow it.
        val check = if (e.model.isEmpty()) "Check the model name and Base URL in Settings › Model."
            else "Go to Settings › Model and check the model name (use the full model ID; for example Gemini models look like gemini-flash-latest) or switch to the matching preset."
        when {
            e.detail.isNotEmpty() ->
                (if (e.model.isEmpty()) "The server replied: " else "When calling model \"${e.model}\", the server replied: ") +
                    "${quoted(e.detail)}. The model name may be wrong, or the service may be temporarily unavailable. $check"
            e.model.isEmpty() -> "Model not found. $check"
            else -> "Model \"${e.model}\" does not exist on this provider. $check"
        }
    }
    is ModelError.ModelNotAvailable ->
        "Model \"${e.model.ifEmpty { "the current model" }}\" is not activated or not permitted for this account. Go to Settings › Model and switch models, or activate it in the provider's dashboard."
    is ModelError.ToolsUnsupported ->
        "Model \"${e.model.ifEmpty { "the current model" }}\" does not support tool calls, and MAX needs tools to get work done. Go to Settings › Model and switch to a model that supports tools."
    is ModelError.ContextTooLong -> "The conversation exceeds the model's context length. Switch to a model with a longer context or split the task into smaller parts."
    is ModelError.ContentRefused -> "The model refused to process this content. Adjust the task description or switch models."
    is ModelError.ReasoningEffortRejected ->
        "The model does not accept the selected reasoning effort. Server reply: ${quoted(e.detail)}. In Settings › Model, set reasoning effort to default or a level the server supports."
    is ModelError.ServiceTierRejected ->
        "OpenAI does not accept the selected response speed." +
            (if (e.detail.isBlank()) "" else " Server reply: ${quoted(e.detail)}.") +
            " In Settings › Model › Provider, open this model and set response speed to default or another available level."
    is ModelError.RateLimited -> "The model service is rate limiting; requests are still too frequent after retrying. Try again later, or check the account's rate limits."
    is ModelError.Network -> "Could not connect to the model service; it is still unreachable after retrying. Check the network and Base URL."
    is ModelError.Proxy -> when (e.failure) {
        ProxyFailure.Unreachable ->
            "Cannot reach the network proxy, or the proxy did not forward this request; it is still unreachable after retrying. Check that the proxy is running and that the address and port in Settings › Network proxy are correct; clear it if you do not need a proxy."
        ProxyFailure.AuthFailed -> "The network proxy rejected the account or password (HTTP 407). Check the user name and password in the proxy address under Settings › Network proxy."
    }
    is ModelError.Server -> {
        val detail = safeServerDetail(e.detail)
        if (detail != null) "Model service error (HTTP ${e.status}: $detail). Try again later."
        else "Model service error (HTTP ${e.status}). Try again later."
    }
    is ModelError.StreamCut ->
        "The reply was cut off upstream before it finished, and retrying gives the same result. This is usually an unstable network, or an idle timeout on a relay or gateway that is too short (common when the model thinks for a long time). Try again later."
    is ModelError.BadResponse -> "${e.message}. Check that the Base URL and API type match."
    is ModelError.ChatGptLimitReached ->
        "The ChatGPT quota is used up; try again later. Usage is shown in ChatGPT Settings › Usage (chatgpt.com/settings/usage); the Plus quota every 5 hours is shared with other apps that sign in with ChatGPT. You can also switch models for now."
    is ModelError.ChatGptNotEligible ->
        "This account cannot use ChatGPT quota in other apps (Plus or Pro is required, and the region and account settings must allow it). ${if (e.detail.isEmpty()) "" else "Server note: ${quoted(e.detail)}."} You can switch models."
    is ModelError.SignInExpired -> "${e.account} sign-in has expired. Sign in again with ${e.account} in Settings › Model."
    is ModelError.AccountPlanNotAllowed ->
        "Your ${e.account} plan cannot use this interface (HTTP 403). ${if (e.detail.isEmpty()) "" else "Server note: ${quoted(e.detail)}."} Use an API key from ${e.account} instead, or switch models in Settings › Model."
    is ModelError.ChainFailed -> {
        // The main message is the primary model's error (built above), followed by each model's status code and one-line summary.
        val trail = e.entries.joinToString("; ") { (name, err) ->
            "\"$name\"${chainErrorTag(err)}: ${err.message.orEmpty().lineSequence().firstOrNull().orEmpty().take(80)}"
        }
        userReason(e.primary) + " This task tried the whole fallback chain and all failed: $trail."
    }
    is ModelError.GroupUnavailable ->
        "Model group \"${e.group}\" has no available models${if (e.detail.isEmpty()) "" else " (${e.detail})"}. In Settings › Model, check that group members are enabled and capable, or try again later."
    is ModelError.GroupExhausted ->
        "All models in group \"${e.group}\" have reached their limit${if (e.detail.isEmpty()) "" else " (${e.detail})"}. Try again later or adjust the group settings."
}

/** Short label for each error in a chain failure: the HTTP status when it is known, otherwise the fault name. */
private fun chainErrorTag(e: ModelError): String = when (e) {
    is ModelError.Server -> " HTTP ${e.status}"
    is ModelError.RateLimited -> " HTTP 429"
    is ModelError.FreeUsageLimit -> " HTTP ${e.status}"
    is ModelError.QuotaExceeded -> e.status?.let { " HTTP $it" } ?: " " + RetryPolicy.label(e)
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

/** Quote the server's original words in a sentence: drop one trailing period because the sentence adds its own. */
private fun quoted(detail: String): String =
    when {
        detail.endsWith(".") || detail.endsWith("。") -> detail.dropLast(1)
        else -> detail
    }
