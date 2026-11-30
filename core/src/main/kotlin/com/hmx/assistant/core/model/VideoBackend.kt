package com.hmx.assistant.core.model

import okhttp3.OkHttpClient

/**
 * The connection information required to build a video model: address, Key, model name, and request header are all taken from the service provider selected by the user.
 * Key Just put it here and give it to the adapter. No logs or error text will be entered.
 */
class VideoEndpoint(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val http: OkHttpClient,
    val headers: Map<String, String> = emptyMap(),
)

/**
 * A declaration of a video generation interface (protocol): which service providers address this protocol, what each model can do, and how to build an adapter.
 *
 * Video generation is a capability of service providers, not everyone has it: the settings page only lists service providers recognized by [serves], and the task only builds ports for recognized ones.
 * To connect a new family: write a [VideoModel] adapter, add a [VideoBackend], and register it into [VideoBackends.all];
 * There is no need to change the generation ports and tasks on the tool (`video_generate`), App side. Service providers must be mainstream and credible (see project rules).
 */
interface VideoBackend {
    /** The name of the setting is saved; it can only be added later, not renamed or deleted. */
    val id: String

    /** Example of setting page model input box (model ID in the official documentation). */
    val modelHint: String

    /** The service provider Base URL talks about this kind of agreement. Only addresses stated in official documents will be recognized. Custom addresses and transfers will not be recognized. */
    fun serves(baseUrl: String): Boolean

    /** What [model] can do is stated model by model according to the official documents; unrecognizable models (such as inference access points ID) are given to the parts supported by each model. */
    fun capabilities(model: String): VideoCapabilities

    fun create(endpoint: VideoEndpoint): VideoModel
}

/** The video generation protocol that has been connected. */
object VideoBackends {
    val all: List<VideoBackend> = listOf(ArkSeedance)

    fun of(id: String?): VideoBackend? = all.firstOrNull { it.id == id }

    /** Which protocol can this service provider address use to generate video? If neither protocol is recognized, it will be null. */
    fun forBaseUrl(baseUrl: String): VideoBackend? = all.firstOrNull { it.serves(baseUrl) }
}
