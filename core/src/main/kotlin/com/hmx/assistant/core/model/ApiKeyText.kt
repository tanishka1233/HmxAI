package com.hmx.assistant.core.model

import okhttp3.Request

/**
 * How to collect the API Key pasted in?
 *
 * OkHttp 4.12's `Headers.checkValue` only accepts tab characters and U+0020..U+007E. `\n`, `\r`, other control characters less than 0x20,
 * and any characters greater than 0x7E (Chinese, emoji, full-width symbols) will throw [IllegalArgumentException] when constructing Request,
 * And it happens before the request is issued, and the caller's network try/catch cannot cover it.
 *
 * Invisible characters such as zero-width / BOM are removed directly, and the remaining characters can be used as ordinary Key. Newlines (`\n`, `\r`) and other characters that cannot be placed in the request header
 * Leave it as it is, marked from [Accepted.notice] to [Notice.IllegalCharacters], and the caller should not use it to send requests or save it.
 */
object ApiKeyText {
    enum class Notice {
        /** Nothing is removed, and all characters can be put into the request header. */
        None,
        /** Only invisible characters such as zero-width and BOM are removed; the rest are usable Key. */
        InvisibleRemoved,
        /** It also contains characters that cannot be placed in the request header (including newlines). These characters have not been changed. */
        IllegalCharacters,
    }

    data class Accepted(val text: String, val notice: Notice)

    /**
     * Press input once (paste or change character by character) to close Key: to remove the invisible zero-width / BOM without changing the remaining characters.
     * `\n`, `\r` are left in the original text, and like Chinese, emoji cannot be included in the request header.
     * Leave the leading and trailing blanks, which will be processed by `trim()` when saving; keep the ordinary spaces in the middle, and ask the service provider as usual.
     */
    fun accept(raw: String): Accepted {
        var removedInvisible = false
        val kept = StringBuilder(raw.length)
        for (c in raw) {
            if (isInvisible(c)) removedInvisible = true else kept.append(c)
        }
        val text = kept.toString()
        val notice = when {
            !isHeaderLegal(text) -> Notice.IllegalCharacters
            removedInvisible -> Notice.InvisibleRemoved
            else -> Notice.None
        }
        return Accepted(text, notice)
    }

    /**
     * [value] The entire paragraph can fit into the header value of OkHttp. Empty strings are OK; tab characters and U+0020..U+007E are OK;
     * Other control characters and characters other than ASCII do not work. What is being searched is the entire section that will be put into the header (including the `Bearer ` prefix).
     */
    fun isHeaderLegal(value: String): Boolean = value.all { c -> c == '\t' || c.code in 0x20..0x7E }

    /** Zero-width, BOM, and formatting characters that change the text direction. These pastes are brought in from time to time and are not themselves part of the key. */
    private fun isInvisible(c: Char): Boolean = when (c) {
        '\u061C', // ARABIC LETTER MARK
        '\u180E', // MONGOLIAN VOWEL SEPARATOR
        '\uFEFF', // BOM / ZERO WIDTH NO-BREAK SPACE
        -> true
        in '\u200B'..'\u200F', // ZWSP, ZWNJ, ZWJ, LRM, RLM
        in '\u202A'..'\u202E', // bidirectional embedding / override
        in '\u2060'..'\u2069', // word joiner, invisible operators, bidirectional isolates
        -> true
        else -> false
    }
}

/**
 * Put [value] into the header named [name]. If it is illegal, throw [ModelError.IllegalHeader] and do not call OkHttp
 * (The original text with the header in the [IllegalArgumentException] message it throws will enter Key into the log).
 */
fun Request.Builder.headerOrReject(name: String, value: String): Request.Builder {
    if (!ApiKeyText.isHeaderLegal(value)) throw ModelError.IllegalHeader(name)
    return header(name, value)
}
