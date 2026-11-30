package com.hmx.assistant.browser

import com.hmx.assistant.chat.ConversationSummary
import com.hmx.assistant.chat.PageOrigin
import com.hmx.assistant.core.cap.web.WebUrlPolicy

/**
 * When asking MAX on a browser page, which conversation should follow (pure logic). Rules:
 * 1. Asked on the same page (same URL, excluding `#` after `#`), continue the most recent conversation, no matter how long it takes;
 * 2. Otherwise, ask within [SAME_SITE_MS] on the same website (same host name), then the most recent one - click all the way through a website (search results → product page → shopping cart)
 * Still the same thing;
 * 3. If there are none, start a new conversation. Users can select "New Conversation" at any time.
 * Coming back to another page of the same website after a long time is probably about another matter, so Article 2 has a time limit; there is no time limit for the same page. Returning to this page is just the continuation of this page.
 */
object PageConversations {
    /** The time limit for "continue asking" on the same website: the latest change is within this. */
    const val SAME_SITE_MS = 2 * 60 * 60 * 1000L

    /** [all] is the conversation list (most recently modified first, see [com.hmx.assistant.chat.ConversationStore.list]); [url] is the page you are looking at at the moment. */
    fun pick(all: List<ConversationSummary>, url: String, now: Long): ConversationSummary? {
        val page = pageKey(url)
        val host = WebUrlPolicy.host(url)
        val fromPages = all.filter { it.page != null }.sortedByDescending { it.updatedAt }
        return fromPages.firstOrNull { pageKey(it.page!!.url) == page }
            ?: fromPages.firstOrNull { host != null && it.page!!.host == host && now - it.updatedAt in 0..SAME_SITE_MS }
    }

    /** This page is recorded as the source of the conversation: URL, host name, title; not the web address is null. */
    fun origin(url: String, title: String): PageOrigin? {
        val host = WebUrlPolicy.host(url)?.takeIf { url.startsWith("http", ignoreCase = true) } ?: return null
        return PageOrigin(url, host, title.trim())
    }

    /** To identify the URL used for "same page": remove the trailing and trailing slashes after `#`. */
    fun pageKey(url: String): String = url.substringBefore('#').trimEnd('/')
}
