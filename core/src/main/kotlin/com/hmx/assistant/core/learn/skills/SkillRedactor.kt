package com.hmx.assistant.core.learn.skills

import com.hmx.assistant.core.learn.memory.NumberText

/**
 * When accumulating skills, remove the specific value this time: the content in quotation marks in the target and answer, a numerical string of more than 2 digits, and the amount;
 * When drafting, the original screen text referenced by the verification and the text entered this time are also regarded as specific values. Chinese names are not recognized—relying on quotation marks to identify users.
 * All characters should be written in the same way (NFKC; Chinese numbers and separated numbers are combined into a string of Arabic numerals), and comparison and replacement should be done in the same way.
 */
object SkillRedactor {
    const val PLACEHOLDER = "<参数>"

    private val QUOTED = listOf("「", "」", "『", "』", "“", "”", "\"", "\"", "‘", "’", "《", "》")
        .chunked(2).map { (open, close) -> Regex(Regex.escape(open) + "([^" + Regex.escape(close) + "\\n]+)" + Regex.escape(close)) }
    private val AMOUNT = Regex("[¥$]\\s*\\d+(?:\\.\\d+)?|\\d+(?:\\.\\d+)?\\s*(?:元|块钱|块|万元|万|美元)")
    private val DIGITS = Regex("\\d{2,}")
    private val ONLY_DIGITS = Regex("\\d+")
    private val PIECE_SPLIT = Regex("[\\s,.:;!?、。·]+")
    /** These lines in the draft header are identifiers, numbers (run numbers, package names) are not scanned; they are only exempt within the header. */
    private val KEEP_LINES = Regex("^(?:name|apps|packages|domains|learned_from|source):")

    fun norm(s: String): String = NumberText.collapse(s)

    fun literals(goal: String, criteria: List<String>): Set<String> {
        val out = LinkedHashSet<String>()
        fun quoted(t: String) = QUOTED.forEach { re -> re.findAll(t).forEach { out += it.groupValues[1].trim() } }
        val g = norm(goal)
        quoted(g)
        out += numbers(g)
        criteria.map(::norm).forEach(::quoted)
        return keep(out)
    }

    /**
     * The entire text (check the original screen text quoted, the entered text) together with the numbers, amounts, and paragraphs separated by white space and punctuation are considered specific values.
     * (The names of people in "Wang Xiaoming: See You Tomorrow" also need to be replaced if they appear alone).
     */
    fun textLiterals(texts: List<String>): Set<String> =
        keep(texts.map(::norm).flatMap { t -> listOf(t.trim()) + numbers(t) + t.split(PIECE_SPLIT) })

    /** The longer ones are replaced first to prevent the short values ​​from splitting the long values; for pure numbers, only the entire number is replaced ("12" does not move "12306"). */
    fun redact(md: String, literals: Set<String>): String {
        var out = norm(md)
        for (lit in keep(literals.map(::norm)).sortedByDescending { it.length }) {
            out = if (ONLY_DIGITS.matches(lit)) Regex("(?<!\\d)" + lit + "(?!\\d)").replace(out, PLACEHOLDER)
            else out.replace(lit, PLACEHOLDER)
        }
        return out
    }

    /**
     * Scan the full text of the draft again: replace all remaining amounts and numeric strings with more than 2 digits (the order number, phone number, and price are mostly the values ​​this time);
     * [keepDigits] is App The number that comes with the name (appears in the name and alias of the built-in skill), reserved.
     */
    fun scrubNumbers(md: String, keepDigits: Set<String>): String {
        val lines = norm(md).lines()
        val frontEnd = if (lines.firstOrNull()?.trimEnd() == "---") (1 until lines.size).firstOrNull { lines[it].trimEnd() == "---" } ?: -1 else -1
        return lines.mapIndexed { i, line ->
            if (i in 1 until frontEnd && KEEP_LINES.containsMatchIn(line)) line
            else DIGITS.replace(AMOUNT.replace(line) { m -> if (m.value.filter(Char::isDigit) in keepDigits) m.value else PLACEHOLDER }) { m ->
                if (m.value in keepDigits) m.value else PLACEHOLDER
            }
        }.joinToString("\n")
    }

    private fun numbers(t: String) = AMOUNT.findAll(t).map { it.value.trim() } + DIGITS.findAll(t).map { it.value }

    // Replacing the value of a word will mess up the text ("mother" and "number"); pure numbers are not subject to this restriction
    private fun keep(values: Iterable<String>) =
        values.map { it.trim() }.filter { it.isNotEmpty() && (it.length >= 2 || ONLY_DIGITS.matches(it)) }.toSet()
}
