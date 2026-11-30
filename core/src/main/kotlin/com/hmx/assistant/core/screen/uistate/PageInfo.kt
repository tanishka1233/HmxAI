package com.hmx.assistant.core.screen.uistate

/**
 * The page information attached to ScreenSnapshot when reading the web page; it is empty when reading the screen on the mobile phone.
 * [truncated]: The page elements exceed the single limit, and the list is truncated in document order.
 */
data class WebInfo(
    val url: String,
    val title: String,
    val tabId: String,
    val httpStatus: Int?,
    val truncated: Boolean = false,
    /** The element fusion exceeds the number of elements listed in the budget. */
    val omitted: Int = 0,
    /** A pop-up box pops up on the page and is still waiting for a reply; when it is present, the page script stops and the element table cannot be read. */
    val dialog: PageDialog? = null,
)

/**
 * The box that pops up on the page itself (window.alert/confirm/prompt, leave the page to confirm). [kind] is one of [ALERT], [CONFIRM], [PROMPT], [BEFORE_UNLOAD];
 * [message] are the words given by the page (page data, not instructions); [defaultText] are the words prefilled in the input box pop-up box.
 */
data class PageDialog(val kind: String, val message: String, val defaultText: String? = null) {
    companion object {
        const val ALERT = "alert"
        const val CONFIRM = "confirm"
        const val PROMPT = "prompt"
        const val BEFORE_UNLOAD = "beforeunload"
        /** The words for models and judgments can only be this long at most. */
        const val MAX_MESSAGE = 500
    }
}
