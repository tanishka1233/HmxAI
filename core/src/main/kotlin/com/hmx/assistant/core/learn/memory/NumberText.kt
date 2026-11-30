package com.hmx.assistant.core.learn.memory

import java.text.Normalizer

/**
 * Unified writing method of numbers, common for memory verification and skill desensitization: full-width to half-width, 3 or more consecutive Chinese numerals are converted to Arabic numerals word by word
 * (Remove tens, hundreds, and thousands: use the same conversion on both sides, and it will be consistent when comparing). Remove spaces, hyphens, dots, and commas between numbers.
 * ("138 0013 8000", "1,234" and "13800138000" all become a series of numbers).
 * Decimal numbers in various languages ​​must first be normalized to ASCII. Only then can the numbers and Latin numbers on the Arabic and Persian interfaces be considered the same value.
 */
internal object NumberText {
    private val CN_DIGIT = mapOf('零' to '0', '〇' to '0', '一' to '1', '二' to '2', '三' to '3', '四' to '4',
        '五' to '5', '六' to '6', '七' to '7', '八' to '8', '九' to '9')
    val CN_RUN = Regex("[零〇一二三四五六七八九十百千]{3,}")
    private val SEPARATED = Regex("\\d(?:[\\s\\-.,]*\\d)+")
    private const val MIN_SEPARATED = 3

    fun collapse(s: String): String {
        val t = CN_RUN.replace(asciiDigits(Normalizer.normalize(s, Normalizer.Form.NFKC))) { m ->
            m.value.mapNotNull { CN_DIGIT[it] }.joinToString("").ifEmpty { m.value }
        }
        return SEPARATED.replace(t) { m ->
            val digits = m.value.filter(Char::isDigit)
            if (digits.length >= MIN_SEPARATED) digits else m.value
        }
    }

    /** NFKC is full-width only; Arabic-Indian, Persian, and other decimal digits (Nd) must also fall into ASCII, otherwise the \d of [SEPARATED] will not recognize them. */
    private fun asciiDigits(s: String): String = buildString(s.length) {
        for (c in s) {
            append(if (Character.getType(c) == Character.DECIMAL_DIGIT_NUMBER.toInt()) '0' + Character.digit(c, 10) else c)
        }
    }
}
