package com.hmx.assistant.settings

import com.hmx.assistant.core.model.ListedModel
import com.hmx.assistant.core.model.ModelEndpoint
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Free OpenCode Zen models only work through the OpenCode client: calling the public gateway directly returns
 * `FreeUsageLimitError`. MAX routes exactly those models through the shared local `opencode serve` process, while
 * OpenCode Go, paid Zen models and every other provider keep using their normal adapters.
 */
object OpenCodeZen {
    const val BASE_URL = "https://opencode.ai/inference/openai/v1"
    const val BIG_PICKLE = "big-pickle"

    /** Whether [url] is the OpenCode Zen public gateway (not the separate `opencode.ai/zen/go/v1` subscription endpoint). */
    fun isZenEndpoint(url: String?): Boolean {
        val parsed = url?.trim()?.toHttpUrlOrNull() ?: return false
        if (!parsed.isHttps || parsed.host != "opencode.ai") return false
        return parsed.encodedPath.trimEnd('/') == "/inference/openai/v1"
    }

    /** Names that are free even when an older saved model list did not record a price. */
    fun isFreeModelId(id: String): Boolean {
        val clean = id.trim().lowercase()
        return clean == BIG_PICKLE || clean.endsWith("-free")
    }

    /**
     * True when [cfg] is a free OpenCode Zen chat model that must go through the local OpenCode server. When the model
     * list reported a price, that is authoritative; otherwise fall back to the known free model naming.
     */
    fun isBridgeModel(cfg: ProviderConfig, endpoint: ModelEndpoint?, listed: ListedModel?): Boolean {
        if (!isZenEndpoint(cfg.baseUrl) && !isZenEndpoint(endpoint?.adapterBaseUrl)) return false
        return listed?.free ?: isFreeModelId(cfg.model)
    }
}
