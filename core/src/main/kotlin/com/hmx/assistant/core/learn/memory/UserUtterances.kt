package com.hmx.assistant.core.learn.memory

import java.text.Normalizer

/**
 * What the user himself said in this task: his own words in the opening, interjection and follow-up answers (the accompanying screen, the page description of the browser page, the quoted MAX answers and attachment lines are not counted.
 * The person who quoted it shall have his own word for it), and the remarks made when taking over and handing over.
 * The memorized `quote` must be a substring of one of the sentences (all half-widths are unified, and the leading and trailing blanks are removed before comparison) - words on the screen, web pages, and tool results are not counted.
 */
class UserUtterances {
    private val texts = mutableListOf<String>()
    /** The only original words that can be quoted across rounds: the user in the previous round explicitly confirmed the assistant’s suggestions/questions in the previous round. */
    private var previousConfirmation: String? = null

    @Synchronized fun add(text: String) {
        if (text.isNotBlank()) texts += text
    }

    /** For users in this round, only use it for automatic extraction, and do not regard the previous round of confirmation as saying it again in this round. */
    val all: List<String> @Synchronized get() = texts.toList()

    /**
     * Register the only cross-wheel exception. [confirmation] is the user's own words in the previous round, and [proposal] is the answer of the assistant in the round immediately before it.
     * Suggestions/questions and clear affirmations must be read from the original text; negations, corrections, general statements and earlier rounds will not be registered.
     */
    @Synchronized fun addPreviousConfirmation(confirmation: String, proposal: String, proposalStatus: String) {
        previousConfirmation = null
        if (proposalStatus != "succeeded" && proposalStatus != "unverified") return
        if (!proposal.contains('?') && !proposal.contains('？') && !PROPOSAL.containsMatchIn(proposal)) return
        val text = confirmation.trim()
        if (text.isEmpty() || NEGATION.containsMatchIn(text) || !CONFIRMATION.containsMatchIn(text)) return
        previousConfirmation = text
    }

    /** Each time the mission starts to be cleared: what was said in the previous mission does not count this time, and cross-round confirmation must be re-registered as above. */
    @Synchronized fun clear() {
        texts.clear()
        previousConfirmation = null
    }

    /**
     * The specific values ​​in [content] cannot be found in [quote] or in what the user said this time: the values ​​copied from the screen when the model is paraphrasing.
     * Specific value = content within quotation marks, numbers (Chinese numbers, separated numbers are first unified into a string of Arabic numerals), English letters/numbers of more than 3 letters,
     * Address fragment (the place name symbol plus the first two characters, such as "Zhangjiang Road" and "Yipinyuan"; only two characters are taken, so that the model will add an extra district name so that it will not be mistakenly rejected).
     * The single characters in sign characters (road, li, garden, city, number...) are also the end or beginning of many common words: "know", "park", "city" are not addresses,
     * Paraphrasing them to bring them out does not add up to the specific value ([ordinaryWord]).
     * In the first two terms of comparison, remove "user(s)" and "I(s)" to avoid misrejection caused by the third-person narration itself.
     *
     * Limitations: Chinese names without quotation marks and place names without logo characters cannot be recognized ("Send to Wang Xiaoming"); this type of recognition depends on the user's review of the prompt words and result cards.
     */
    @Synchronized fun unsupportedSpecifics(content: String, quote: String): List<String> =
        unsupportedSpecifics(content, quote, texts, includeLatin = true)

    /** Automatic extraction may paraphrase ordinary Latin words; explicit tool saves still use the stricter identifier check. */
    @Synchronized fun unsupportedParaphraseSpecifics(content: String, quote: String): List<String> =
        unsupportedSpecifics(content, quote, texts, includeLatin = false)

    /**
     * When changing a memory, use: the same as [unsupportedSpecifics], in addition, the contents in [known](the original content and keywords of that entry) also count——
     * The specific values brought over as they are are not newly added. When "make that one more concise", the user will not say the address and numbers in it again.
     */
    @Synchronized fun unsupportedEditSpecifics(content: String, quote: String, known: List<String>): List<String> =
        unsupportedSpecifics(content, quote, texts + known, includeLatin = true)

    /** memory_save Only when the citation itself comes from the previous round of confirmation, the paragraph will be included in the specific value check; for ordinary writing in this round, the original check will be maintained. */
    @Synchronized fun unsupportedMemorySpecifics(content: String, quote: String): List<String> {
        val sources = if (matches(quote, texts)) texts else texts + listOfNotNull(previousConfirmation)
        return unsupportedSpecifics(content, quote, sources, includeLatin = true)
    }

    private fun unsupportedSpecifics(content: String, quote: String, sources: List<String>, includeLatin: Boolean): List<String> {
        val c = comparable(content)
        val said = (sources + quote).map(::comparable)
        val specifics = QUOTED.findAll(c).map { it.groupValues[1] } + DIGITS.findAll(c).map { it.value } +
            (if (includeLatin) LATIN.findAll(c).map { it.value } else emptySequence()) +
            PLACE.findAll(c).filterNot { ordinaryWord(c, it) }.map { it.value }
        return specifics.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            .filter { v -> said.none { it.contains(v, ignoreCase = true) } }.toList()
    }

    private fun comparable(s: String) = PERSON.replace(NumberText.collapse(s), "")

    /**
     * [PLACE] The hit paragraph is actually a common word, not an address: common words ending with a single sign word ("know", "park", "mobile phone number"),
     * Or the sign word is actually the start of the following word (the "city" character in "city district", the "inside" character in "inside area").
     * Places whose names happen to end with these words ("Chaoyang Park") are therefore unrecognizable; the address usually also comes with the road name and house number, so check them out.
     */
    private fun ordinaryWord(text: String, m: MatchResult): Boolean {
        val v = m.value
        if (v.length != 3) return false
        if (v.substring(1) in ORDINARY_ENDINGS || v in ORDINARY_ENDINGS) return true
        val next = text.getOrNull(m.range.last + 1) ?: return false
        return "${v[2]}$next" in ORDINARY_STARTS
    }

    /** Quotations of less than 2 words do not count: one or two words can be found in any sentence. Ordinary writing only recognizes this round. */
    @Synchronized fun contains(quote: String): Boolean = matches(quote, texts)

    /** When modifying or deleting the memory, check the context of the quotation with the complete original words, such as the negation before the quotation. */
    @Synchronized internal fun matchingCurrentMessages(quote: String): List<String> =
        matchingMessages(quote, texts).toList()

    /**
     * Which sentence in this round the quotation falls in, and which clauses are included in it (cut according to sentence reading): each sentence is in one group; it is empty when there is no sentence in this round that contains a quotation.
     * The quote "Don't remember my address" in "Don't remember my address, remember I like to drink tea" only covers the first half of the sentence - the "remember" in the second half of the sentence cannot be lent to it.
     */
    @Synchronized internal fun quotedClauses(quote: String): List<List<String>> {
        val q = norm(quote)
        if (q.length < MIN_QUOTE) return emptyList()
        return texts.map(::norm).mapNotNull { m ->
            val hits = generateSequence(m.indexOf(q)) { at -> m.indexOf(q, at + 1) }.takeWhile { it >= 0 }.toList()
            if (hits.isEmpty()) null
            else clauses(m).filter { c -> hits.any { at -> c.first < at + q.length && at <= c.last } }.map { m.substring(it.first, it.last + 1) }
        }
    }

    private fun clauses(m: String): List<IntRange> {
        val out = mutableListOf<IntRange>()
        var start = 0
        for (end in CLAUSE_END.findAll(m)) {
            if (end.range.first > start) out += start until end.range.first
            start = end.range.last + 1
        }
        if (start < m.length) out += start until m.length
        return out
    }

    /** memory_save Also recognizes the last round of explicit confirmations registered; assistant suggestions themselves are never quoteable user quotes. */
    @Synchronized fun containsMemoryQuote(quote: String): Boolean =
        matches(quote, texts + listOfNotNull(previousConfirmation))

    private fun matches(quote: String, sources: List<String>): Boolean = matchingMessages(quote, sources).any()

    private fun matchingMessages(quote: String, sources: List<String>): Sequence<String> {
        val q = norm(quote)
        if (q.length < MIN_QUOTE) return emptySequence()
        return sources.asSequence().map(::norm).filter { it.contains(q) }
    }

    private fun norm(s: String) = Normalizer.normalize(s, Normalizer.Form.NFKC).trim()

    private companion object {
        const val MIN_QUOTE = 2
        // Sentence reading (including Japanese commas, Arabic commas and question marks); English periods are only counted when followed by a blank or at the end (3.5, dots in example.com are not counted)
        val CLAUSE_END = Regex("[,،、。;；!！?？؟\\n]|\\.(?=\\s|$)")
        val CONFIRMATION = Regex("""^(?:(?:嗯+|恩+|呃|哦|噢|啊)[\s,，。.!！~～]*)?(?:好的?|好呀|好嘞|行|可以|对的?|是的?|没错|同意|就这样|就这么|ok(?:ay)?|yes|yeah|yep|sure|correct|exactly|agreed|sounds\s+good|go\s+ahead)(?=$|[\s,，。.!！:：;；~～])""", RegexOption.IGNORE_CASE)
        val NEGATION = Regex("""不|别|算了|取消|但是|不过|\b(?:no|not|don't|do\s+not|stop|cancel|wrong|but)\b""", RegexOption.IGNORE_CASE)
        val PROPOSAL = Regex("""建议|推荐|可以叫|叫我|命名为|起名|名字|要不要|不如|我可以|你觉得|怎么样|suggest|recommend|how\s+about|would\s+you\s+like|shall\s+(?:i|we)|you\s+can\s+call|i\s+(?:can|could)|let['’]s""", RegexOption.IGNORE_CASE)
        val QUOTED = Regex("[「『“\"]([^「」『』“”\"\n]+)[」』”\"]")
        val DIGITS = Regex("\\d+")
        val LATIN = Regex("[A-Za-z][A-Za-z0-9._-]{2,}")
        val PLACE = Regex("\\p{IsHan}{2}(?:小区|大厦|广场|公寓|花园|单元|路|街|巷|弄|镇|村|号|楼|栋|室|区|县|市|省|园|苑|城|道|里|湾)")
        val PERSON = Regex("用户的|用户|我的|我")
        // A common word that ends with a single sign character in [PLACE] but is not a place name. Only the signs whose words clearly belong to the word itself will be accepted: "street", "home", "building", "community"
        // We will not accept those that also have real place name suffixes (Chang'an Avenue, Happy Home), and would rather reject them once in a while. "All the way", "road" and "mountain area" are also not accepted:
        // "Technology 1st Road", "Erma Road" and "Baoshan District" are all real place names
        val ORDINARY_ENDINGS = setOf(
            "知道", "味道", "频道", "渠道", "通道", "地道", "报道", "难道", "道路", "思路", "套路", "出路", "销路",
            "这里", "那里", "哪里", "家里", "心里", "手里", "夜里", "屋里", "城里", "公里",
            "城市", "超市", "都市", "上市", "门市", "夜市", "公园", "校园", "乐园", "果园",
            "账号", "帐号", "型号", "编号", "信号", "符号", "称号", "问号", "外号", "口号", "手机号", "微信号", "公众号", "订单号",
            "地区", "市区", "郊区", "上楼", "下楼", "节省", "反省",
            "教室", "卧室", "浴室", "办公室", "会议室", "实验室", "休息室", "上街", "逛街", "乡村", "农村", "城镇", "乡镇",
        )
        // Common words starting with sign characters: the first two characters plus it are regarded as place names by [PLACE]. "On the road", "intersection", "street", "in the village", etc. that follow the real place name
        // We do not accept directions (the "Renmin Road" in "The Shop on Renmin Road" is true).
        // None of the names starting with province, city, district, county, town or village will be accepted: Administrative divisions are often followed directly by the agency name, "Nanjing Civil Affairs Bureau" and "Chaoyang District Bureau"
        // "Guangdong Provincial Institutions" and "Lijia Village Committee" are separated into "citizens", "differentiated", "trouble-saving" and "villagers". The real place names will be missed as ordinary words.
        val ORDINARY_STARTS = setOf(
            "城市", "道理", "道歉", "道具", "道德", "里面", "里边", "里头",
            "号码", "号称", "号召", "楼梯", "室内", "室外", "栋梁",
        )
    }
}
