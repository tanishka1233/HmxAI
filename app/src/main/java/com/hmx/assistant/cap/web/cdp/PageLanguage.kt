package com.hmx.assistant.cap.web.cdp

import com.hmx.assistant.i18n.AppLanguage
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Locale

/**
 * In which language the web page is requested. When the user selects the interface language in MAX, the web page also requires this (Accept-Language request header,
 * The kernel also lets navigator.language(s) follow it); it does not move when following the system, and the kernel sends the string given by the system.
 * Set by `Emulation.setUserAgentOverride` of acceptLanguage: the desktop version is added to the desktop identity ([withLanguage]),
 * The mobile version needs to be replaced with one that copies the default mobile identity, only with additional language coverage ([mobileOverride]), UA and UA-CH remain unchanged.
 * The Intl format of JS does not change (`Emulation.setLocaleOverride` is a copy of the entire rendering process, each label rushes to set it, and a label is removed when it is disconnected), and the system still operates.
 */
object PageLanguage {
    /**
     * The language list corresponding to the language tag (completed, such as en-Latn-US): with region written as "language-region, language",
     * The writing system is not written (many websites only recognize "language-region"); if there is no region, only the language is written. Other languages ​​will not be added later.
     * Only give the list, do not write the q value: the kernel sets navigator.languages according to this list at the same time, and adds the q value to the request header one by one. If you write it, it will be repeated.
     * Android's Locale for Indonesian and other languages ​​is the old code (in). The website recognizes the current code (id), so change it before writing.
     */
    fun acceptLanguage(tag: String): String {
        val l = Locale.forLanguageTag(tag)
        val lang = AppLanguage.modernCode(l.language.ifEmpty { return tag })
        return if (l.country.isEmpty()) lang else "$lang-${l.country},$lang"
    }

    /** Add language to a UA override; return unchanged if [acceptLanguage] is null (following the system). */
    fun withLanguage(override: JsonObject, acceptLanguage: String?): JsonObject =
        if (acceptLanguage == null) override else JsonObject(override + ("acceptLanguage" to JsonPrimitive(acceptLanguage)))

    /**
     * `Emulation.setUserAgentOverride` parameter for mobile version. When following the system, it is empty UA, which means canceling the override and returning to the default identity in the WebView settings;
     * The default identity is copied when the language is selected: [defaultUa] is the default UA of WebView, [metadata] is the default UA-CH (CDP obtained before changing the settings).
     * When the system cannot get the default UA-CH (the old WebView), it only brings UA. In this case, the UA-CH read by the page may not be complete.
     */
    fun mobileOverride(defaultUa: String, metadata: JsonObject?, acceptLanguage: String?): JsonObject = buildJsonObject {
        if (acceptLanguage == null || defaultUa.isEmpty()) {
            put("userAgent", "")
            return@buildJsonObject
        }
        put("userAgent", defaultUa)
        put("acceptLanguage", acceptLanguage)
        metadata?.let { put("userAgentMetadata", it) }
    }
}
