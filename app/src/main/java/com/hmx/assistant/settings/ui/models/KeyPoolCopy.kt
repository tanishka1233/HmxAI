package com.hmx.assistant.settings.ui.models

import com.hmx.assistant.R
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.i18n.trPlural

/**
 * In the text of the key pool in the model settings, press Key to select the number of statements (pure function, easy for testing).
 * For static copy written only once, use stringResource directly on the interface.
 */
object KeyPoolCopy {
    /** "N keys"; other expressions with quantity refer to it, and each language changes according to its own plural rules. */
    fun keys(count: Int): String = trPlural(R.plurals.model_keys_count, count)

    /** The title of the key area in the service provider's details: no match Key, one, and multiple. */
    fun sectionTitle(count: Int): String = when (count) {
        0 -> tr(R.string.model_keys_title)
        1 -> tr(R.string.model_keys_pool_one)
        else -> tr(R.string.model_keys_pool_many, keys(count))
    }

    /** Footnote below the key area: When you have one Key, please add more. If you have more than one, explain the rotation rules; when you don’t have Key, there is no one. */
    fun footerNote(count: Int): String? = when {
        count > 1 -> tr(R.string.model_keys_rotate_note)
        count == 1 -> tr(R.string.model_keys_add_more_note)
        else -> null
    }

    /** Added feedback when multiple Key are pasted in the Key pop-up window. */
    fun detectedAdd(count: Int): String = tr(R.string.model_keys_detected_add, keys(count))

    /** Feedback when multiple Key are pasted in the pop-up window of replacing Key. */
    fun detectedChange(count: Int): String = trPlural(R.plurals.model_keys_detected_change, count)

    /** Feedback when multiple Key are pasted at Key in the access wizard. */
    fun detectedSetup(count: Int): String = tr(R.string.model_keys_detected_setup, keys(count))

    /** Added Key confirmation button in the pop-up window: indicate the number of hands when there are multiple, and "save" when there is only one. */
    fun addConfirm(count: Int, save: String): String =
        if (count > 1) trPlural(R.plurals.model_key_add_count, count) else save

    /** The subtitle of a line in the service provider list: When there are multiple Key in the pool, put the key pool description after [line]. When there are at most one, it is [line]. */
    fun providerLine(line: String, count: Int): String =
        if (count > 1) tr(R.string.model_provider_line_pool, line, keys(count)) else line

    /**
     * Subtitle of the service provider entrance: No service provider connected, how many Key are in the pool, and only three types of service providers.
     * The number of service providers is based on the plurality rules of the current language. When there is only one service provider but there are multiple service providers in the pool, it is no longer written as "1 providers".
     */
    fun providersSubtitle(providers: Int, keysInPool: Int): String {
        if (providers == 0) return tr(R.string.model_providers_none)
        val count = trPlural(R.plurals.models_providers_count, providers)
        return if (keysInPool > 1) tr(R.string.model_providers_keys_in_pool, count, keys(keysInPool)) else count
    }
}
