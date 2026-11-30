package com.hmx.assistant.core.frontdesk

/**
 * The verification of the user's original words (words) in the front-end tool is provided by the entrance (chat page, call). The paragraph given by the front desk is only used to check: which sentence it falls in the user's own words,
 * What is left to the backend is the entire sentence - excerpting the fragment cannot change the user's meaning ("Don't delete those photos" is still the entire sentence if it is translated into "Delete those photos").
 * One sentence can do several things: each item has a complete sentence, and which part to do is explained by the title and remarks at the front desk.
 */
interface DeskWords {
    /** [fragment] falls in which sentence the user said (this round or the previous one), return the entire sentence; if it does not match, it is null. Used for dispatching orders, adding words, and answering questions. */
    fun said(fragment: String): String?

    /** Only recognize what the user said in this round: [fragment] If it falls within the words in this round, return the entire sentence, otherwise it will be null. Cancel: The user must stop a task at the moment. */
    fun saidNow(fragment: String): String?

    companion object {
        /** This round is not the user's mouth (the front desk said the report): nothing is acknowledged, and the user's old words cannot be used to dispatch orders, add words, answer or cancel. */
        val None: DeskWords = object : DeskWords {
            override fun said(fragment: String): String? = null
            override fun saidNow(fragment: String): String? = null
        }
    }
}
