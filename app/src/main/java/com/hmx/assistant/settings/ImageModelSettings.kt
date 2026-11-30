package com.hmx.assistant.settings

import android.content.Context
import android.content.SharedPreferences
import com.hmx.assistant.core.model.ImageAspect
import com.hmx.assistant.core.model.ImageCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** The interface form of the image service. When saving a name, you can only add it later and cannot change or delete it. Only the old settings can be read back. */
enum class ImageProtocol(val wire: String) {
    /** OpenAI Images: `/images/generations` and `/images/edits`. */
    OpenAiImages("openai-images"),

    /** Gemini Image model: generateContent + responseModalities. */
    GeminiImage("gemini-image");

    companion object {
        fun of(wire: String?): ImageProtocol? = entries.firstOrNull { it.wire == wire }
    }
}

/** The service provider, model and interface selected by the user for image generation; Key are still saved by [ProviderStore] by service provider and are not copied here. */
data class ImageChoice(val providerId: String, val model: String, val protocol: ImageProtocol)

/**
 * Picture-related settings exist in the settings [FeatureFlags], one key, one paragraph JSON; if they cannot be read out, they will be regarded as the default values.
 * [enabled] is the main switch, which is off by default; the tool is not provided when no model is selected. There is another switch for saving to album, which is off by default;
 * [askBeforeSave] is on by default, and the existing approval card will be used every time you save; [askBeforeGenerate] is off by default, to avoid interrupting each picture.
 */
data class ImageSettingsState(
    val enabled: Boolean = false,
    val choice: ImageChoice? = null,
    val maxPerTask: Int = DEFAULT_MAX_PER_TASK,
    val saveEnabled: Boolean = false,
    val askBeforeSave: Boolean = true,
    val askBeforeGenerate: Boolean = false,
    /** When the service provider/model does not support image modification, the user must turn it off in the settings; after turning it off, image_edit will not be sent to the model. */
    val supportsEdit: Boolean = true,
) {
    companion object {
        const val DEFAULT_MAX_PER_TASK = 8
        const val MAX_PER_TASK_LIMIT = 50
    }
}

class ImageModelSettings(private val prefs: SharedPreferences) {
    private val _state = MutableStateFlow(read())
    val state: StateFlow<ImageSettingsState> = _state.asStateFlow()

    fun setEnabled(on: Boolean) = update { copy(enabled = on) }

    fun setChoice(choice: ImageChoice?) = update { copy(choice = choice) }

    fun setMaxPerTask(n: Int) = update {
        copy(maxPerTask = n.coerceIn(1, ImageSettingsState.MAX_PER_TASK_LIMIT))
    }

    fun setSaveEnabled(on: Boolean) = update { copy(saveEnabled = on) }

    fun setAskBeforeSave(on: Boolean) = update { copy(askBeforeSave = on) }

    fun setAskBeforeGenerate(on: Boolean) = update { copy(askBeforeGenerate = on) }

    fun setSupportsEdit(on: Boolean) = update { copy(supportsEdit = on) }

    /** What can the service provider/model chosen this time do? The ability is given an initial value according to the protocol, and the user can turn it off and change the image. */
    fun capabilities(): ImageCapabilities? {
        val choice = _state.value.choice ?: return null
        val base = when (choice.protocol) {
            ImageProtocol.OpenAiImages -> ImageCapabilities(
                supportsEdit = true, maxReferences = 4, maxCount = 4,
                aspects = setOf(ImageAspect.Square, ImageAspect.Portrait, ImageAspect.Landscape),
            )
            ImageProtocol.GeminiImage -> ImageCapabilities(
                supportsEdit = true, maxReferences = 4, maxCount = 4,
                aspects = ImageAspect.entries.toSet(),
            )
        }
        return if (_state.value.supportsEdit) base else base.copy(supportsEdit = false, maxReferences = 0)
    }

    private fun update(block: ImageSettingsState.() -> ImageSettingsState) {
        val next = _state.value.block()
        prefs.edit().putString(KEY, encode(next).toString()).apply()
        _state.value = next
    }

    private fun read(): ImageSettingsState {
        val raw = prefs.getString(KEY, null) ?: return ImageSettingsState()
        return runCatching { decode(Json.parseToJsonElement(raw).jsonObject) }.getOrNull() ?: ImageSettingsState()
    }

    private fun encode(state: ImageSettingsState): JsonObject = buildJsonObject {
        put("enabled", state.enabled)
        put("maxPerTask", state.maxPerTask)
        put("saveEnabled", state.saveEnabled)
        put("askBeforeSave", state.askBeforeSave)
        put("askBeforeGenerate", state.askBeforeGenerate)
        put("supportsEdit", state.supportsEdit)
        state.choice?.let { choice ->
            put("providerId", choice.providerId)
            put("model", choice.model)
            put("protocol", choice.protocol.wire)
        }
    }

    private fun decode(obj: JsonObject): ImageSettingsState {
        fun bool(key: String, fallback: Boolean) = (obj[key] as? JsonPrimitive)?.booleanOrNull ?: fallback
        val providerId = (obj["providerId"] as? JsonPrimitive)?.contentOrNull
        val model = (obj["model"] as? JsonPrimitive)?.contentOrNull
        val protocol = ImageProtocol.of((obj["protocol"] as? JsonPrimitive)?.contentOrNull)
        val choice = if (providerId.isNullOrBlank() || model.isNullOrBlank() || protocol == null) null
        else ImageChoice(providerId, model, protocol)
        return ImageSettingsState(
            enabled = bool("enabled", false),
            choice = choice,
            maxPerTask = ((obj["maxPerTask"] as? JsonPrimitive)?.intOrNull ?: ImageSettingsState.DEFAULT_MAX_PER_TASK)
                .coerceIn(1, ImageSettingsState.MAX_PER_TASK_LIMIT),
            saveEnabled = bool("saveEnabled", false),
            askBeforeSave = bool("askBeforeSave", true),
            askBeforeGenerate = bool("askBeforeGenerate", false),
            supportsEdit = bool("supportsEdit", true),
        )
    }

    companion object {
        private const val KEY = "image_settings"

        fun get(context: Context) = ImageModelSettings(
            context.applicationContext.getSharedPreferences(FeatureFlags.PREFS, Context.MODE_PRIVATE),
        )
    }
}
