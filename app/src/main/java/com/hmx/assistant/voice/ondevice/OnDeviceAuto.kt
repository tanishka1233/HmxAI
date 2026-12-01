package com.hmx.assistant.voice.ondevice

import com.hmx.assistant.i18n.AppLanguage
import com.hmx.assistant.voice.model.VoiceModelEnvironment
import java.util.Locale

/**
 * "Automatically" selects which voice package to use when the phone's built-in recognition cannot be used: it is recommended to use the one that recognizes the language this time.
 * Otherwise, use the first one installed in the list (if the model does not support this language, it will judge it by itself). If it is not installed, it will be null.
 * Only ask here if the built-in recognition on your phone cannot be used (see [com.hmx.assistant.voice.SpeechResolver]).
 */
object OnDeviceAuto {

    /**
     * [speechTag] is the recognition language (BCP-47), press it to convert to the interface language to find recommendations; if not, press [app](when following the system, use the system language).
     * [installed] Determines whether a package can be used directly.
     */
    fun pick(
        speechTag: String?,
        app: AppLanguage,
        catalog: VoicePackCatalog,
        installed: (VoicePackEntry) -> Boolean,
    ): VoicePackEntry? {
        val language = speechTag?.takeIf { it.isNotBlank() }?.let { OnDeviceLanguage.appLanguageFor(Locale.forLanguageTag(it)) } ?: app
        val recommended = OnDeviceLanguage.recommended(catalog, language)
        if (recommended != null && installed(recommended)) return recommended
        return catalog.packs.firstOrNull(installed)
    }

    /**
     * "Installed" in App means: the file is registered in the engine and voice directory of this device (older versions are also included and can still be used).
     * It only looks at the directory and file size, not counting the checksum. The interface will adjust it every time the card label is retrieved. When there is no voice package environment (test) or the list cannot be read, it is null.
     */
    fun installedPack(environment: VoiceModelEnvironment, speechTag: String?): String? {
        val store = environment.voicePacks ?: return null
        val backends = environment.voicePackBackends ?: return null
        val catalog = try {
            environment.voicePackCatalog?.invoke()
        } catch (_: Exception) {
            null
        } ?: return null
        val registered = environment.catalog.state.value.models
            .filter { it.serviceId == OnDeviceCatalog.SERVICE_ID }
            .mapTo(HashSet()) { it.id }
        return pick(speechTag, AppLanguage.System, catalog) { entry ->
            entry.id in registered &&
                backends.find(entry.backend)?.abiSupported() == true &&
                store.installedAny(entry) != null
        }?.id
    }
}
