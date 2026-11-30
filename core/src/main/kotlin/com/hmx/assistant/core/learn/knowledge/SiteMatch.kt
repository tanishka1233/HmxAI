package com.hmx.assistant.core.learn.knowledge

/**
 * Which site knowledge the host name belongs to: According to the domains of the entry, the host name is equal to a certain domain name or its subdomain name;
 * When several copies match, the one with the longest matching domain name will be selected (the most specific one, such as shop.example.com is better than example.com).
 * It is used for both injecting site knowledge (KnowledgeStore.byDomain) and finding site commands (GuideCatalog.siteCommands), and both sides recognize the same copy.
 */
object SiteMatch {
    /** [host] corresponds to the length of the longest domain name in [domains]; does not correspond to null. */
    fun score(host: String, domains: List<String>): Int? {
        val h = host.lowercase().removePrefix("www.")
        return domains.map { it.lowercase() }.filter { h == it || h.endsWith(".$it") }.maxOfOrNull { it.length }
    }

    /** [items] matches the above [host] The most specific ones (the ones that are parallel are kept, the order remains unchanged); if they do not match, it is empty. */
    fun <T> best(host: String, items: List<T>, domains: (T) -> List<String>): List<T> {
        val scored = items.mapNotNull { i -> score(host, domains(i))?.let { i to it } }
        val top = scored.maxOfOrNull { it.second } ?: return emptyList()
        return scored.filter { it.second == top }.map { it.first }
    }
}
