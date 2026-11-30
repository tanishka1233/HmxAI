package com.hmx.assistant.settings

import com.hmx.assistant.core.proactive.ProactiveCall
import com.hmx.assistant.core.model.ListedModel

/**
 * Think gears. The service provider list specifies the model of the stall. The four protocols (Chat Completions, Messages, generateContent, Responses) are all given according to it.
 * (Anthropic The list specifies the gears and thinking methods supported by each model item by item, see ModelCatalog; OpenAI The compatibility protocol is specified in the official document `none`, see [withDocumentedOff]);
 * When not specified: Responses The general manual gear is given to the family, OpenAI Compatibility agreement is given according to the gear specified in the official document in the default (see [ProviderPreset.reasoningLevels]),
 * The default third-party gateway also gives a universal manual gear - both have prompts. The actual support situation is subject to the server, and the fields are not sent by default; other protocols are not guessed:
 * Each model recognizes different gears and writing methods. If you guess wrong, your request will be rejected every time.
 */
data class ReasoningOptions(val levels: List<String>, val fromProvider: Boolean) {
    companion object {
        // If the list does not specify the gear, it can be selected manually, and it does not claim that every model supports it; the interface will explain it, and the default is never specified.
        private val manualLevels = listOf("none", "minimal", "low", "medium", "high", "xhigh", "max")

        fun of(config: ProviderConfig, listed: ListedModel?): ReasoningOptions? {
            listed?.reasoningEfforts?.let { declared ->
                // The model directory of the package interface once listed ultra, which was not accepted by the server, as optional. Directories are also external inputs:
                // This access only displays the gears that the request layer really knows. Bad metadata cannot turn every call into HTTP 400.
                val levels = if (config.kind == ProviderConfig.Kind.ChatGpt) declared.filter(manualLevels::contains) else declared
                return ReasoningOptions(withDocumentedOff(config, listed, levels), fromProvider = true)
            }
            // Still returns an empty option so that the old saved gears can be restored to default in the interface.
            if (listed?.reasoning == false) return ReasoningOptions(emptyList(), fromProvider = true)
            return when (ProviderStore.adapterFor(config, listed?.endpoint).first) {
                ProviderConfig.Kind.OpenAiResponses, ProviderConfig.Kind.ChatGpt, ProviderConfig.Kind.Xai ->
                    ReasoningOptions(manualLevels, fromProvider = false)
                // By default, the official document of this company states that it will be given as many levels as possible; it does not match the default OpenAI compatible address (third-party gateway)
                // Also follow the general file and mark "The source is not a service provider" so that the portal can be rendered and the user explicitly bears the risk; the default is still "default" and no fields are sent.
                ProviderConfig.Kind.OpenAiCompat ->
                    ProviderPresets.forBaseUrl(config.baseUrl)?.reasoningLevels
                        ?.takeIf { it.isNotEmpty() }?.let { ReasoningOptions(it, fromProvider = false) }
                        ?: ReasoningOptions(manualLevels, fromProvider = false)
                ProviderConfig.Kind.Anthropic, ProviderConfig.Kind.Gemini -> null
            }
        }

        /**
         * The list shows the optional strengths when thinking is on (DeepSeek and `effort.supported_levels` are low / high / max),
         * The official document also writes that `none` is added to the front when turning off thinking, so as to avoid being unable to turn off thinking as soon as the list is read. Only the `none` specified in the default will be compensated, and other gears will not be compensated.
         */
        private fun withDocumentedOff(config: ProviderConfig, listed: ListedModel, levels: List<String>): List<String> {
            if (levels.isEmpty() || OFF in levels) return levels
            // Calculated according to the actual interface of this model: if the list writes other protocols for it, it will not be compensated.
            if (ProviderStore.adapterFor(config, listed.endpoint).first != ProviderConfig.Kind.OpenAiCompat) return levels
            val documented = ProviderPresets.forBaseUrl(config.baseUrl)?.reasoningLevels.orEmpty()
            return if (OFF in documented) listOf(OFF) + levels else levels
        }

        private const val OFF = "none"
    }
}

/**
 * Active ability (cheap call in the background) upper limit of recovery and thinking level when building a model.
 *
 * Grade: Only when the service provider list indicates the grade of this model ([ReasoningOptions.fromProvider]), take the lowest grade (ranked by [RANK],
 * The list itself may not be sorted; don’t take the gears you don’t recognize); don’t guess the gears that are not specified in the list (manual gears, preset gears), just use the gear selected for this purpose.
 * The upper limit of reply is only provided by two protocols Messages and generateContent (see ProviderStore.buildModel), and only the two shorter requests will be replied to.
 * (To determine and summarize topics, see [ProactiveCall.long]): Thinking token is also counted in the upper limit, when it is certain not to think (the gear is none, or Messages the agreement has no gear selected,
 * I don’t think about it in the first place) give [CAP], otherwise give a wider [CAP_THINKING], so as not to think about eating up the upper limit and the reply is empty.
 * There is no additional upper limit for segmentation, day, week, and month summary (null, use the default of the adapter like ordinary tasks): one copy has more than a dozen sentences, each sentence has hundreds of words, and hundreds of token cannot fit,
 * If the truncated reply cannot be read, that part will never be completed.
 */
internal object ProactiveModelSetup {
    /** A maximum of 8 items can be determined in a batch, with one sentence for each reason; a maximum of a dozen short tags can be used to summarize topics. It’s okay to write down all the reasons (one word and a half token). */
    const val CAP = 2_400
    const val CAP_THINKING = 4_096
    private val RANK = listOf("none", "minimal", "low", "medium", "high", "xhigh", "max")

    /** The lowest level among the levels specified by the service provider; when it is not specified or the level is not recognized, it is null. */
    fun lowestDeclared(options: ReasoningOptions?): String? =
        options?.takeIf { it.fromProvider }?.levels?.filter { it in RANK }?.minByOrNull(RANK::indexOf)

    /** The actual gear level and recovery upper limit (null are not set separately). [adapter] is the actual protocol, [roleEffort] is the gear selected for this purpose, and [call] is what kind of request. */
    fun of(adapter: ProviderConfig.Kind, options: ReasoningOptions?, roleEffort: String?, call: ProactiveCall): Pair<String?, Int?> {
        val effort = lowestDeclared(options) ?: roleEffort
        val noThinking = effort == "none" || (adapter == ProviderConfig.Kind.Anthropic && effort == null)
        return effort to when {
            call.long -> null
            noThinking -> CAP
            else -> CAP_THINKING
        }
    }
}
