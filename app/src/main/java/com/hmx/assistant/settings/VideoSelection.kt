package com.hmx.assistant.settings

import com.hmx.assistant.core.model.VideoBackend
import com.hmx.assistant.core.model.VideoBackends
import com.hmx.assistant.core.model.VideoCapabilities

/** A service provider that can generate videos, and the video protocol it talks about. */
data class VideoProvider(val provider: Provider, val backend: VideoBackend)

/**
 * Is the selection of saved videos compatible with the current service provider?
 * When it is not correct ([Stale]), do not clear the selection (the user can continue to use it after changing the address back), but the task does not create a generated port, the setting page explains the reason, and the request will never be sent to an address that does not speak this protocol.
 */
sealed interface VideoSelection {
    /** I haven't chosen a service provider yet. */
    data object None : VideoSelection

    /** I have selected a service provider that can be used, but I haven't filled in the model yet. */
    data class NoModel(val target: VideoProvider) : VideoSelection

    data class Ready(val target: VideoProvider, val model: String, val capabilities: VideoCapabilities) : VideoSelection

    data class Stale(val reason: Reason) : VideoSelection

    enum class Reason {
        /** The selected service provider has been deleted. */
        ProviderRemoved,

        /** The service provider is still there, but the address has changed, and it no longer says which video protocol was originally selected (or this version does not recognize that protocol). */
        NoLongerCompatible,
    }
}

/** Filter the service provider according to the statement of [VideoBackends] and check the stored selection; pure function, does not touch storage. */
object VideoProviders {
    fun compatible(providers: List<Provider>): List<VideoProvider> =
        providers.mapNotNull { p -> VideoBackends.forBaseUrl(p.baseUrl)?.let { VideoProvider(p, it) } }

    /** Names of service provider templates that can generate videos (select them when adding service providers): the settings page prompts the user if there is no one. */
    fun presetLabels(): List<String> =
        ProviderPresets.all.filter { VideoBackends.forBaseUrl(it.baseUrl) != null }.map { it.label }.distinct()

    fun resolve(choice: VideoChoice?, providers: List<Provider>): VideoSelection {
        choice ?: return VideoSelection.None
        val provider = providers.firstOrNull { it.id == choice.providerId }
            ?: return VideoSelection.Stale(VideoSelection.Reason.ProviderRemoved)
        val backend = VideoBackends.of(choice.backendId)?.takeIf { it.serves(provider.baseUrl) }
            ?: return VideoSelection.Stale(VideoSelection.Reason.NoLongerCompatible)
        val target = VideoProvider(provider, backend)
        val model = choice.model.trim()
        if (model.isEmpty()) return VideoSelection.NoModel(target)
        return VideoSelection.Ready(target, model, backend.capabilities(model))
    }
}
