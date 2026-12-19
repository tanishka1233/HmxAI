package com.hmx.assistant.core.agent

import com.hmx.assistant.core.model.ModelError

/**
 * Main model chain switching decision (project 3): After the main model step fails, whether to change to the next one on the chain and which one to change. Pure function, convenient for single testing.
 * Principle: The error is with this model or account (Key, quota, model name, not activated, unsupported tools, package qualifications) and it will be useless to try again, so change immediately;
 * Temporary failures (current limiting, 5xx, network, traffic interruption, agent failure) should be retried by [RetryPolicy] on the same model first.
 * [ModelCaller.complete] After giving up, come here and change to the next one as well. If the budget for this task is used up, it will be useless to anyone else, so I won’t replace it;
 * The daily budget of the service provider only blocks that one: it is only useful to switch to a different service provider, and skip the service provider. The content is rejected, the reply cannot be parsed, and the intensity of thinking is rejected and cannot be changed.
 * (It's mostly the same if you change the model; if the context is too long, it needs to be compressed). Hand it over as it is, and the failure statement will be the same as when there is no backup.
 */
internal object Failover {
    /**
     * [e] is the error caused by the failure of the [fromIndex]th model in the chain; [providerIds] is parallel to the chain and can be an empty list.
     * Provider identity and daily budget use the same ID. Returns the next subscript to be tried, without changing to null.
     */
    fun nextIndex(e: ModelError, fromIndex: Int, providerIds: List<String?>, chainSize: Int): Int? = when (e) {
        is ModelError.TaskBudgetExceeded -> null
        is ModelError.DailyBudgetExceeded -> e.providerId?.let { exhausted ->
            (fromIndex + 1 until chainSize).firstOrNull { index ->
                val candidate = providerIds.getOrNull(index)
                candidate != null && candidate != exhausted
            }
        }
        is ModelError.QuotaExceeded, is ModelError.Auth, is ModelError.IllegalHeader, is ModelError.ModelNotFound, is ModelError.ModelNotAvailable,
        is ModelError.ToolsUnsupported, is ModelError.SignInExpired, is ModelError.AccountPlanNotAllowed,
        is ModelError.ChatGptLimitReached, is ModelError.ChatGptNotEligible,
        is ModelError.RateLimited, is ModelError.Network, is ModelError.StreamCut,
        is ModelError.FreeUsageLimit, is ModelError.OpenCodeCredentialFailed, is ModelError.OpenCodeServerFailed,
        // The group is currently unavailable/exhausted: There is no way to change the group, let the chain go to the next one
        is ModelError.GroupUnavailable, is ModelError.GroupExhausted,
        is ModelError.Server, is ModelError.Proxy ->
            (fromIndex + 1).takeIf { it < chainSize }
        else -> null
    }
}
