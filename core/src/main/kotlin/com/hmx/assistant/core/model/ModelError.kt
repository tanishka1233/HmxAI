package com.hmx.assistant.core.model

import com.hmx.assistant.core.net.ProxyFailure

sealed class ModelError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class Auth : ModelError("API key is invalid or lacks permission")
    /**
     * The value of the request header contains OkHttp characters that are rejected (newlines, other control characters, non-ASCII). Thrown before calling `header()`,
     * Avoid destroying the process when constructing Request [IllegalArgumentException]. The original text without a header in the message avoids entering Key into the log.
     * [header] is just the name of the header.
     */
    class IllegalHeader(val header: String) : ModelError("The request header contains characters that cannot be used")
    class QuotaExceeded(val status: Int? = null, val detail: String = "") : ModelError("Quota used up")
    /** Anonymous OpenCode Zen free tier limit: no account credential is in use, so this is not the account balance/plan quota. */
    class FreeUsageLimit(val status: Int, val detail: String = "") : ModelError(
        "OpenCode anonymous free usage limit reached (HTTP $status)" +
            (if (detail.isBlank()) "" else ": ${detail.take(200)}"),
    )
    /** MAX could not hand the stored OpenCode Zen key to the local OpenCode server; [category] is a safe diagnostics category. */
    class OpenCodeCredentialFailed(val category: String, val detail: String = "") : ModelError(
        "Could not prepare the local OpenCode credential" + (detail.takeIf { it.isNotBlank() }?.let { ": ${it.take(200)}" } ?: ""),
    )
    /** The local OpenCode CLI server could not be started or was lost; this is not a remote provider failure. */
    class OpenCodeServerFailed(val detail: String = "") : ModelError(
        "The local OpenCode server is unavailable" + (detail.takeIf { it.isNotBlank() }?.let { ": ${it.take(200)}" } ?: ""),
    )
    /** The reported usage for this task has reached budget; no wrap-up or retry requests will be initiated. */
    class TaskBudgetExceeded(val limit: Long, val used: Long) : ModelError("This task's token budget is used up")
    /** The local usage reported by this service provider today has reached the budget; [providerName] is only used to indicate to users which service provider it is. */
    class DailyBudgetExceeded(
        val providerName: String, val limit: Long, val used: Long, val providerId: String? = null,
    ) : ModelError("This provider's token budget for today is used up")
    /**
     * The active capacity's reported usage today (local calendar day, total across service providers) reaches its own budget; no request is issued.
     * When [byCalls] is true, it reaches the upper limit of the number of requests, [limit] and [used] are the times; otherwise, it is Token.
     * It will only appear in the background call of active capabilities. The caller should stop quietly and not prompt the user as a failure of the task. See [com.hmx.assistant.core.model.usage.ProactiveBudget].
     */
    class ProactiveBudgetExceeded(val limit: Long, val used: Long, val byCalls: Boolean = false) : ModelError("The proactive capability's budget for today is used up")
    class RateLimited(val retryAfterMs: Long?) : ModelError("Too many requests, try again later")
    class ContextTooLong : ModelError("The conversation exceeds the model's context length")
    /**
     * The service provider does not have this model (or the address is wrong and the requested interface does not exist); [model] is the requested model name, and is empty if it is not known.
     * [detail] is the original message (truncated) in the error report of the server JSON, if not empty: the gateway and transit service will also use 404 to indicate other situations (for example, its upstream model is not available at the moment),
     * You can tell which one it is by reading the original words.
     */
    class ModelNotFound(val model: String = "", val detail: String = "") :
        ModelError(if (model.isEmpty()) "Model not found" else "Model \"$model\" not found")
    /**
     * The service provider has this model, but this account cannot be used (no activation, no permissions, no purchase); [detail] is the original words of the server (truncated), and is empty if not.
     * Just change a model or go to the service provider's backend to activate it. Trying again is useless. See [ModelAccessErrors].
     */
    class ModelNotAvailable(val model: String = "", val detail: String = "") :
        ModelError(if (model.isEmpty()) "This account cannot use this model (not activated or no permission)" else "This account cannot use model \"$model\" (not activated or no permission)")
    /** The server clearly stated that this model does not support calling tools (requests with tools were rejected). MAX Work depends on tools, it cannot be used as the main model. */
    class ToolsUnsupported(val model: String = "") :
        ModelError(if (model.isEmpty()) "This model does not support tool calls" else "Model \"$model\" does not support tool calls")
    class Network(cause: Throwable? = null) : ModelError("Network connection failed", cause)
    /**
     * When using an online proxy, an error occurs on the proxy side (cannot connect to the proxy, or the proxy rejects the account and password), which is not a problem with the service provider. See [com.hmx.assistant.core.net.NetProxy].
     */
    class Proxy(val failure: ProxyFailure, cause: Throwable? = null) : ModelError(
        when (failure) {
            ProxyFailure.Unreachable -> "Cannot reach the network proxy"
            ProxyFailure.AuthFailed -> "The network proxy rejected the account or password"
        },
        cause,
    )
    /**
     * The connection is closed before the streaming reply ends (there is no end mark and no end reason): most likely the gateway, proxy idle timeout or network switching on the way cuts off the connection.
     * If the reply is incomplete and cannot be used, it is usually enough to resend the same request; it has nothing to do with the interface configuration.
     */
    class StreamCut : ModelError("The reply was cut off before it finished")
    /** [detail] Keep the original error message from the service provider: the classification is classified into Server and switch, and the original message is used for diagnosis scenarios such as connection detection (MK-1 Batch 2). */
    class Server(val status: Int, val detail: String? = null) : ModelError(
        "Model service error (HTTP $status)" + (detail?.takeIf { it.isNotBlank() }?.let { ": " + it.take(200) } ?: ""),
    )
    class ContentRefused : ModelError("The model refused to process this content")
    /** The server clearly refuses to think about the strength parameter: keep the original words of the server, guide the change of gears, and cannot mistakenly report it as an address or interface error. */
    class ReasoningEffortRejected(val detail: String) : ModelError("The model does not accept the selected reasoning effort")
    class ServiceTierRejected(val detail: String) : ModelError("OpenAI does not accept the selected response speed")
    /** ChatGPT The quota of the package for other App has reached the upper limit: do not try again, wait for the quota to be restored or change the model. */
    class ChatGptLimitReached : ModelError("ChatGPT quota used up")
    /** This ChatGPT account cannot use package quota in other App (package does not match, region or account policy does not allow): No retry. */
    class ChatGptNotEligible(val detail: String = "") :
        ModelError(if (detail.isEmpty()) "This account cannot use ChatGPT quota in other apps" else "This account cannot use ChatGPT quota in other apps: $detail")
    /** The login has expired (the new token was refused, or the user disconnected this App in the account), and you need to log in again. [account] Which company you are logged in to (name on the interface). */
    class SignInExpired(val account: String = "ChatGPT") : ModelError("Sign-in expired, please sign in again")
    /**
     * The interface that is used to log in with an account (such as xAI) returns HTTP 403: The login is successful, but this subscription level cannot be adjusted. Do not retry;
     * Just use API Key from this company instead. Which company does [account] belong to? [detail] is the original message from the server (truncated), if not empty.
     */
    class AccountPlanNotAllowed(val account: String, val detail: String = "") :
        ModelError("Your ${account} plan cannot use this interface")
    class BadResponse(detail: String = "", cause: Throwable? = null) :
        ModelError(if (detail.isEmpty()) "The model returned content that could not be parsed" else "The model returned content that could not be parsed: $detail", cause)
    /**
     * The entire main model chain has been tried and all failed (MK-1 Batch 2): [primary] is the initial error of the main model, and the failure statement is based on it;
     * [entries] Remember each model (name, errors it made) in order of attempts, with the main model itself being the first. Task/daily budget errors do not include this layer and are handed over as is.
     */
    class ChainFailed(val primary: ModelError, val entries: List<Pair<String, ModelError>>) :
        ModelError(primary.message.orEmpty())

    /** There are no available members in the model group: all disabled, ability incompatible, cooldown or quota. [detail] Indicate which category it is, without content. */
    class GroupUnavailable(val group: String = "", val detail: String = "") :
        ModelError(if (detail.isEmpty()) "Model group \"$group\" has no available models" else "Model group \"$group\" has no available models: $detail")

    /** The number of members in the model group has reached the limit. */
    class GroupExhausted(val group: String = "", val detail: String = "") :
        ModelError(if (detail.isEmpty()) "All models in group \"$group\" have reached their limit" else "All models in group \"$group\" have reached their limit: $detail")
}

/** Common judgment of error classification: Which errors are temporary, and it may be better to send the same request later. */
object ModelErrors {
    fun transient(e: Throwable): Boolean = when (e) {
        is ModelError.RateLimited, is ModelError.Network, is ModelError.StreamCut -> true
        is ModelError.Server -> e.status in 500..599
        is ModelError.Proxy -> e.failure == ProxyFailure.Unreachable
        else -> false
    }
}
