package com.hmx.assistant.core.model.usage

import com.hmx.assistant.core.model.ModelError

/**
 * Daily Token budget of active capabilities (cheap calls issued by the background itself, such as sorting notifications): total of all service providers, calculated based on local calendar days,
 * It has nothing to do with the service provider's daily budget - the usage of active capabilities does not count towards the service provider's, and the service provider's does not block active capabilities.
 * There is no "no limit": if there is no setting or if the setting is incorrect, press [DEFAULT_DAILY_LIMIT]. The caller should stop quietly after use and not disturb the user.
 *
 * There is also an upper limit based on the number of requests ([callLimit], follow the upper limit of Token: some service providers do not report usage, and failed requests have no usage.
 * At that time, the Token number was always 0, and just pressing Token meant that there was no upper limit; no one was watching the background call, so there could be no upper limit.
 *
 * Judgment (sorting notifications) only uses [TRIAGE_SHARE_PERCENT]% of the upper limit of each item. Stop first ([triageExhausted]) and leave the rest to the active ability.
 * Other low-frequency applications; the hard upper limit that cannot be exceeded for each application is [check](the whole set).
 */
object ProactiveBudget {
    // On the real machine (local model without thinking), a batch of judgments including prompt words were measured 470–700 Token; the model with thinking will be several times more.
    // 20,000 would only be enough for thirty or forty batches.
    const val DEFAULT_DAILY_LIMIT = 200_000L

    /** The lower limit of the maximum number of requests per day: Token No matter how small the upper limit is, it must be at least this many times. */
    const val CALL_LIMIT_FLOOR = 200L

    /**
     * The upper limit of requests per day = Token upper limit / this number. According to the actual measurement, it is about 500 Token, and 250 is considered as twice the margin:
     * The service provider that reports the usage always reaches the Token upper limit first; this upper limit only covers the situation where the usage is not reported (the Token number is always 0).
     */
    const val TOKENS_PER_CALL_ALLOWANCE = 250L

    /** To determine the usable share (percentage), Token and the number of requests are calculated according to this proportion; the rest is reserved for other uses of the active ability. */
    const val TRIAGE_SHARE_PERCENT = 80L

    /** Which limit has been exhausted. */
    enum class Limit { Tokens, Calls }

    /** The maximum number of actual requests sent per day (including retries), totaled by each service provider: follow Token upper limit [tokenLimit], no less than [CALL_LIMIT_FLOOR]. */
    fun callLimit(tokenLimit: Long): Long = maxOf(CALL_LIMIT_FLOOR, tokenLimit / TOKENS_PER_CALL_ALLOWANCE)

    /** The portion determined to be usable within the upper limit [limit] of a certain item. */
    fun triageShare(limit: Long): Long = limit * TRIAGE_SHARE_PERCENT / 100

    /**
     * When you have used [tokensToday] Token and sent [callsToday] times today, the Token upper limit [tokenLimit] will be counted as a whole, whichever item is used up; if neither item is used up, it will be null.
     * For other purposes, use this in full; for judgment, use [triageExhausted].
     */
    fun exhausted(tokensToday: Long, callsToday: Long, tokenLimit: Long): Limit? = when {
        !allowed(tokensToday, tokenLimit) -> Limit.Tokens
        !allowed(callsToday, callLimit(tokenLimit)) -> Limit.Calls
        else -> null
    }

    /** Same as [exhausted], but only the judgment part is counted ([TRIAGE_SHARE_PERCENT]%): the judgment will stop here. */
    fun triageExhausted(tokensToday: Long, callsToday: Long, tokenLimit: Long): Limit? = when {
        !allowed(tokensToday, triageShare(tokenLimit)) -> Limit.Tokens
        !allowed(callsToday, triageShare(callLimit(tokenLimit))) -> Limit.Calls
        else -> null
    }

    /** The value stored in the setting; if it is not within the [TokenBudgetLimits] range (including no settings), the default value will be used. */
    fun limitOf(stored: Long?): Long = stored?.takeIf(TokenBudgetLimits::valid) ?: DEFAULT_DAILY_LIMIT

    /** Can I send it again when [usedToday] has been used today? It will stop when the upper limit is used, which is the same as the service provider's daily budget. */
    fun allowed(usedToday: Long, limit: Long): Boolean = usedToday < limit

    /**
     * [ModelError.ProactiveBudgetExceeded] cannot be thrown when sending again; called before each actual request - once at the beginning of a call, the adapter is in the same call
     * It is also adjusted before sending the request again (compatible with retry and resend after refreshing the token) (see [metered] of beforeRetry).
     * [callsToday] is the number of requests that have been sent today (including those that have been sent in this call but have not yet been recorded in the ledger), and it stops at [callLimit] (at this time [ModelError.ProactiveBudgetExceeded.byCalls] in the error is true).
     * This is the hard upper limit for the entire portion and is shared by all uses.
     */
    fun check(usedToday: Long, limit: Long, callsToday: Long = 0) {
        if (!allowed(usedToday, limit)) throw ModelError.ProactiveBudgetExceeded(limit, usedToday)
        val calls = callLimit(limit)
        if (!allowed(callsToday, calls)) throw ModelError.ProactiveBudgetExceeded(calls, callsToday, byCalls = true)
    }
}
