package com.hmx.assistant.settings

import com.hmx.assistant.core.model.Capabilities
import com.hmx.assistant.core.model.PromptCaching
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Common service provider templates when adding models: only prefill the interface type, Base URL and initial check of capabilities,
 * The model name and Key are filled in by the user, and the capabilities can also be changed.
 * [sessionHeader] is the request header name required by the service provider to put the conversation session number (see [com.hmx.assistant.core.model.ModelSession]); the unnecessary one is null.
 * [selfHosted] is the service running on the user's own machine: [baseUrl] is just the default port of the machine. The form allows the user to change it to the address of that machine. Key does not need to be filled in.
 * [familyTokens] is a word (lower case) that is included in the name of this company's own model: Key When there are other models listed below, the default is to try the own model first (see [ModelOptions.candidates]);
 * Those who host multiple models and those who run them themselves will not be given.
 */
data class ProviderPreset(
    val label: String,
    val kind: ProviderConfig.Kind,
    val baseUrl: String,
    val capabilities: Capabilities,
    val sessionHeader: String? = null,
    val selfHosted: Boolean = false,
    val familyTokens: List<String> = emptyList(),
    /**
     * The official document of this company states that the thinking gear is: When the list interface does not return to the gear level (OpenAI compatible protocols are mostly like this), press it on the interface to select the gear.
     * Only fill in the values ​​confirmed by official documents, do not guess; follow the order specified by the service provider.
     */
    val reasoningLevels: List<String> = emptyList(),
    /** The address contains parameters that need to be replaced by the user (such as {account_id}) or the service provider requires filling in a personalized endpoint: Editing the address is allowed on the interface. */
    val urlEditable: Boolean = false,
)

object ProviderPresets {
    private fun caps(vision: Boolean = false, context: Int = 64_000, caching: PromptCaching = PromptCaching.Implicit) =
        Capabilities(toolCalls = true, vision = vision, contextTokens = context, reasoning = false, promptCaching = caching)

    /** Base URL A suitable template (if you select another template when adding, or when the address is given directly in the test, fill in the initial value of the ability based on the address); there is no null. */
    fun forBaseUrl(url: String): ProviderPreset? = all.firstOrNull { preset ->
        preset.baseUrl.isNotEmpty() && (
            url.trimEnd('/') == preset.baseUrl.trimEnd('/') ||
            (preset.baseUrl.contains('{') && matchesTemplate(preset.baseUrl, url))
        )
    }

    private fun matchesTemplate(template: String, url: String): Boolean {
        val parts = template.split("{account_id}")
        if (parts.size != 2) return false
        val prefix = parts[0]
        val suffix = parts[1].trimEnd('/')
        val trimmed = url.trim().trimEnd('/')
        if (!trimmed.startsWith(prefix) || !trimmed.endsWith(suffix)) return false
        val middle = trimmed.substring(prefix.length, trimmed.length - suffix.length)
        return middle.isNotEmpty() && !middle.contains('/')
    }

    /**
     * The host name is the same as the address of the service provider template (the path can be different): When customizing the official address of a certain company, it is recommended to use that template instead.
     * Services run by yourself (local address) do not count. The address that is not recognized or does not match is null.
     */
    fun forHost(url: String): ProviderPreset? {
        val host = url.trim().toHttpUrlOrNull()?.host ?: return null
        // Wisdom's standards API and Coding Plan are different paths for the same host; common paths are more specific presets.
        return all.filter { !it.selfHosted && it.baseUrl.isNotEmpty() && it.baseUrl.toHttpUrlOrNull()?.host == host }
            .maxByOrNull { pathOverlap(it.baseUrl, url) }
    }

    val all: List<ProviderPreset> = listOf(
        // V4 The contexts of the two models (deepseek-flash / deepseek-v4-pro) are both 1M: when the window is still at the old default of 64k,
        // Compression will frequently rewrite the request prefix, and the service provider's prefix cache will become invalid in its entirety. The cost of the same task can vary several times.
        // Thinking about the gear according to the official documentation (create-chat-completion): reasoning_effort Possible values are none/low/high/max,
        // none turns off thinking and turns the rest on; when omitted, the server defaults to thinking. Leave it blank minimal/medium/xhigh:Officially, they are just aliases
        ProviderPreset("DeepSeek", ProviderConfig.Kind.OpenAiCompat, "https://api.deepseek.com", caps(context = 1_000_000),
            familyTokens = listOf("deepseek"), reasoningLevels = listOf("none", "low", "high", "max")),
        // On this company's OpenAI compatible interface, many models (such as the qwen3.5 series only have explicit caching: if they are not marked, they will never be reused.
        ProviderPreset("通义千问", ProviderConfig.Kind.OpenAiCompat, "https://dashscope.aliyuncs.com/compatible-mode/v1", caps(caching = PromptCaching.Explicit), familyTokens = listOf("qwen")),
        ProviderPreset("Kimi", ProviderConfig.Kind.OpenAiCompat, "https://api.moonshot.cn/v1", caps(), familyTokens = listOf("kimi", "moonshot")),
        ProviderPreset("智谱", ProviderConfig.Kind.OpenAiCompat, "https://open.bigmodel.cn/api/paas/v4", caps(), familyTokens = listOf("glm")),
        // Coding Plan's Key are separated from the standard API; OpenAI Chat Completion For private addresses, please refer to Wisdom's Coding Plan access guide.
        ProviderPreset("智谱 Coding Plan", ProviderConfig.Kind.OpenAiCompat, "https://open.bigmodel.cn/api/coding/paas/v4", caps(), familyTokens = listOf("glm")),
        // Hosting multiple open source models, can you look at the pictures and decide based on the model?
        ProviderPreset("硅基流动", ProviderConfig.Kind.OpenAiCompat, "https://api.siliconflow.cn/v1", caps()),
        // Doubao: For the model name, fill in the model ID or the inference access point ID(ep-...); this company may not provide a column model interface. If it cannot be listed, fill it in manually.
        ProviderPreset("火山方舟", ProviderConfig.Kind.OpenAiCompat, "https://ark.cn-beijing.volces.com/api/v3", caps(vision = true, context = 128_000), familyTokens = listOf("doubao")),
        // Domestic site; by default, reflections are written in <think> in the reply text and remain in history as they are.
        ProviderPreset("MiniMax", ProviderConfig.Kind.OpenAiCompat, "https://api.minimax.cn/v1", caps(vision = true, context = 200_000), familyTokens = listOf("minimax")),
        ProviderPreset("阶跃星辰", ProviderConfig.Kind.OpenAiCompat, "https://api.stepfun.com/v1", caps(), familyTokens = listOf("step")),
        // Hunyuan’s new model is on TokenHub (the old api.hunyuan.cloud.tencent.com is no longer on the new model)
        ProviderPreset("腾讯混元", ProviderConfig.Kind.OpenAiCompat, "https://tokenhub.tencentmaas.com/v1", caps(context = 256_000), familyTokens = listOf("hunyuan")),
        // Key is generated by the console bce-v3/… That string is sent as Bearer
        ProviderPreset("百度千帆", ProviderConfig.Kind.OpenAiCompat, "https://qianfan.baidubce.com/v2", caps(), familyTokens = listOf("ernie")),
        ProviderPreset("OpenRouter", ProviderConfig.Kind.OpenAiCompat, "https://openrouter.ai/api/v1", caps()),
        ProviderPreset("OpenDesign Go", ProviderConfig.Kind.OpenAiCompat, "https://amr-link.open-design.ai/v1", caps()),
        // Subscription system, one Key uses multiple models; which protocol each model uses and which address are specified one by one in the model list. The interface type here is just a fallback when it is not specified.
        // Each request must include the session number of the conversation, otherwise it will be rejected (HTTP 400)
        ProviderPreset("OpenCode Go", ProviderConfig.Kind.OpenAiCompat, "https://opencode.ai/zen/go/v1", caps(), sessionHeader = "x-opencode-session"),
        // OpenCode Zen public gateway: the model list is public and includes free and paid models with per-model protocols.
        // Free-tier chat models require the OpenCode client; MAX runs OpenCode locally for them (see the OpenCode agent page).
        ProviderPreset("OpenCode Zen", ProviderConfig.Kind.OpenAiCompat, "https://opencode.ai/inference/openai/v1", caps(context = 200_000)),
        ProviderPreset("Anthropic", ProviderConfig.Kind.Anthropic, "https://api.anthropic.com", caps(vision = true, context = 200_000), familyTokens = listOf("claude")),
        ProviderPreset("Gemini", ProviderConfig.Kind.Gemini, "https://generativelanguage.googleapis.com", caps(vision = true, context = 128_000), familyTokens = listOf("gemini")),
        // The official API Responses: new main model calling tool must use Responses, Chat Completions with the tool will be rejected. The column model is also GET /models
        ProviderPreset("OpenAI", ProviderConfig.Kind.OpenAiResponses, "https://api.openai.com/v1", caps(vision = true, context = 400_000), familyTokens = listOf("gpt")),
        ProviderPreset("xAI", ProviderConfig.Kind.OpenAiCompat, "https://api.x.ai/v1", caps(vision = true, context = 256_000), familyTokens = listOf("grok")),
        // The column model interface indicates whether each model can call tools, view images, and context length.
        ProviderPreset("Mistral", ProviderConfig.Kind.OpenAiCompat, "https://api.mistral.ai/v1", caps(vision = true, context = 128_000), familyTokens = listOf("mistral")),
        ProviderPreset("Groq", ProviderConfig.Kind.OpenAiCompat, "https://api.groq.com/openai/v1", caps(context = 128_000)),
        // Cloudflare Workers AI: OpenAI compatible endpoint, {account_id} in the address needs to be replaced with the user's Cloudflare account ID
        ProviderPreset("Cloudflare Workers AI", ProviderConfig.Kind.OpenAiCompat, "https://api.cloudflare.com/client/v4/accounts/{account_id}/ai/v1", caps(vision = true, context = 128_000), familyTokens = listOf("llama-3.3", "gpt-oss", "llama-4", "llama", "gemma", "mistral"), urlEditable = true),
        // When running on your own machine: the address is the default port of the machine. When running on a computer, change it to the computer's LAN address; do not Key
        ProviderPreset("Ollama", ProviderConfig.Kind.OpenAiCompat, "http://127.0.0.1:11434/v1", caps(), selfHosted = true),
        ProviderPreset("LM Studio", ProviderConfig.Kind.OpenAiCompat, "http://127.0.0.1:1234/v1", caps(), selfHosted = true),
        ProviderPreset("自定义", ProviderConfig.Kind.OpenAiCompat, "", caps()),
    )

    val custom: ProviderPreset get() = all.last()

    /** When there are multiple presets for the same host, choose the closer one based on the same length of the segment-by-segment path; maintain the preset order when the root addresses are parallel. */
    private fun pathOverlap(presetUrl: String, inputUrl: String): Int {
        val preset = presetUrl.trimEnd('/').toHttpUrlOrNull()?.pathSegments?.filter { it.isNotBlank() } ?: return 0
        val input = inputUrl.trim().toHttpUrlOrNull()?.pathSegments?.filter { it.isNotBlank() } ?: return 0
        return preset.indices.count { preset[it] == input.getOrNull(it) }
    }
}
