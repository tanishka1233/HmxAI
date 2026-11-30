package com.hmx.assistant.selfcheck

import java.util.Locale

/**
 * The comparison method used by the self-test to recognize the text on the self-test page. The text provided by the screen reader may not be exactly the same as what is written on the page: the button will be displayed in all caps by the system theme by default.
 * Screen reading reads capital letters; there may be one more space, one less space, or continuous spaces. So first straighten both sides and then compare:
 * The leading and trailing blanks are removed, and the middle blanks are merged into an ordinary space, regardless of case.
 */
internal object SelfCheckText {
    private val SPACES = Regex("[\\s\\p{Z}]+")

    /**
     * Unify any decimal digit variant into ASCII digits: Arabic-Indian numerals (٠-٩), extended Arabic-Indian numerals (۰-۹), full-width digits, etc.
     * The text provided by the screen reader will report the numbers according to the local writing method in Arabic and other languages, while the page template and other codes will be calculated according to ASCII numbers, and they will not be recognized if they are not consistent.
     */
    fun digitsToAscii(s: String): String = buildString(s.length) {
        for (c in s) {
            val d = Character.digit(c, 10)
            append(if (d >= 0) ('0' + d) else c)
        }
    }

    fun normalize(s: String): String = digitsToAscii(s).replace(SPACES, " ").trim().uppercase(Locale.ROOT).lowercase(Locale.ROOT)

    fun same(a: String, b: String): Boolean = normalize(a) == normalize(b)

    fun contains(text: String, part: String): Boolean = normalize(text).contains(normalize(part))

    /**
     * Text with a number ("Clicked %d times" "Timed %d" "Line %d"). [template] is the entire sentence after replacing the numbers with [sentinel];
     * When recognizing, compare the two sections before and after the number according to the comparison method above. There can only be numbers in the middle.
     */
    class Numbered(template: String, sentinel: String) {
        private val parts = normalize(template).split(normalize(sentinel))

        fun matches(s: String): Boolean {
            if (parts.size != 2) return false
            val (head, tail) = parts
            val n = normalize(s)
            if (n.length <= head.length + tail.length || !n.startsWith(head) || !n.endsWith(tail)) return false
            return n.substring(head.length, n.length - tail.length).all(Char::isDigit)
        }
    }
}
