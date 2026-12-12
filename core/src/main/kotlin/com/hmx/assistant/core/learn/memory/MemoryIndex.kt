package com.hmx.assistant.core.learn.memory

import kotlin.math.ln
import kotlin.math.max

/**
 * Local lexical tokenizer: CJK characters are split into adjacent pairs (a single character is kept), while
 * other scripts (Latin, Devanagari, Cyrillic, Arabic, ...) and digits are lowercased word by word. Han characters
 * do not go through the word branch, so mixed text such as "用DiDi打车" is not swallowed as one word.
 * [withUnigrams] additionally returns each CJK character (for a one-character query such as "辣").
 */
object Tokenize {
    // CJK is handled by the bigram branch above; exclude every CJK script here so "abcあ" is not one word.
    private val WORD = Regex("[\\p{L}\\p{M}\\p{N}&&[^\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}\\p{IsHangul}]]+")

    fun terms(text: String, withUnigrams: Boolean = false): List<String> {
        val out = mutableListOf<String>()
        val han = StringBuilder()
        fun flushHan() {
            if (han.length == 1) out += han.toString()
            else {
                for (i in 0 until han.length - 1) out += han.substring(i, i + 2)
                if (withUnigrams) han.forEach { out += it.toString() }
            }
            han.clear()
        }
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (isCjk(c)) {
                han.append(c); i++; continue
            }
            flushHan()
            val m = WORD.matchAt(text, i)
            if (m != null) { out += m.value.lowercase(java.util.Locale.ROOT); i = m.range.last + 1 } else i++
        }
        flushHan()
        return out
    }

    internal fun isCjk(c: Char) = Character.UnicodeScript.of(c.code) in setOf(
        Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA,
        Character.UnicodeScript.KATAKANA, Character.UnicodeScript.HANGUL,
    )

    internal fun isUnigram(term: String) = term.length == 1 && isCjk(term[0])
}

/**
 * content + keywords build inversion, BM25 score (k1=1.2, b=0.75; search terms tf count twice).
 * When the number of memories is small IDF, press at least [MIN_CORPUS] smoothing, otherwise nothing will pass the threshold when one or two are memorized.
 * Only "relevant" entries are returned: the search terms match, or at least two different query terms (two words/words) are hit,
 * Or the only hit word is only this one and is its search word.
 * Single words only participate in scoring and do not count in these three judgments.
 */
class MemoryIndex(private val items: List<MemoryItem>) {
    private val docs: List<Map<String, Int>> = items.map { item ->
        val counts = HashMap<String, Int>()
        Tokenize.terms(item.content).forEach { counts.merge(it, 1, Int::plus) }
        // Single-word search terms ("spicy") are themselves broken into single words; multi-word search terms are not separated into single words to prevent single-word noise from overshadowing two-word hits.
        item.keywords.flatMap { Tokenize.terms(it) }.forEach { counts.merge(it, KEYWORD_TF, Int::plus) }
        counts
    }
    private val lengths = docs.map { d -> d.values.sum() }
    private val keywordTerms: List<Set<String>> = items.map { it.keywords.flatMap { k -> Tokenize.terms(k.lowercase(java.util.Locale.ROOT)) }.toSet() }

    /** Ranked by score, highest first. Only entries that are relevant to the query are returned. */
    fun search(
        query: String,
        limit: Int,
        includePending: Boolean = false,
        queryEmbedding: FloatArray? = null,
        itemEmbeddings: Map<String, FloatArray> = emptyMap(),
    ): List<Pair<MemoryItem, Double>> =
        rank(query, limit, includePending, literal = false, queryEmbedding = queryEmbedding, itemEmbeddings = itemEmbeddings)

    /**
     * User-initiated lookup (settings search box, or finding the entry the user wants to edit or delete):
     * besides relevance, an entry whose content or keywords contains every whitespace-separated query word is
     * returned, even when that word is common or not listed as a keyword. Literal-only hits score 0 and sort last.
     */
    fun lookup(query: String, limit: Int, includePending: Boolean = false): List<Pair<MemoryItem, Double>> =
        rank(query, limit, includePending, literal = true)

    private fun rank(
        query: String,
        limit: Int,
        includePending: Boolean,
        literal: Boolean,
        queryEmbedding: FloatArray? = null,
        itemEmbeddings: Map<String, FloatArray> = emptyMap(),
    ): List<Pair<MemoryItem, Double>> {
        val eligible = items.indices.filter { includePending || items[it].status == MemoryStatus.active }
        if (eligible.isEmpty() || limit <= 0) return emptyList()
        val corpus = max(eligible.size, MIN_CORPUS).toDouble()
        val avgLen = eligible.sumOf { lengths[it] }.toDouble() / eligible.size
        val q = query.lowercase(java.util.Locale.ROOT)
        val words = if (literal) q.split(SPACE).filter { it.isNotEmpty() }.distinct() else emptyList()
        val terms = Tokenize.terms(q, withUnigrams = true).distinct().filter { it !in STOP_TERMS }
        if (words.isEmpty() && terms.isEmpty()) return emptyList()
        val termSet = terms.toSet()
        val df = terms.associateWith { t -> eligible.count { t in docs[it] } }
        val idf = df.mapValues { (_, n) -> ln(1 + (corpus - n + 0.5) / (n + 0.5)) }

        val bm25 = eligible.mapNotNull { i ->
            val doc = docs[i]
            val matched = terms.filter { it in doc }
            val multi = matched.filterNot(Tokenize::isUnigram)
            val keywordHit = items[i].keywords.any { kw ->
                val k = kw.lowercase(java.util.Locale.ROOT)
                val kt = Tokenize.terms(k)
                q.contains(k) || (kt.isNotEmpty() && kt.all { it in termSet })
            }
            // Only one word is encountered: this word must only exist in this article and be the search term of this article (common words such as "later" will not be counted)
            val relevant = keywordHit || multi.size >= 2 ||
                (multi.size == 1 && df.getValue(multi.single()) == 1 && multi.single() in keywordTerms[i])
            // User-initiated lookup also lists entries that literally contain the searched words.
            val contains = words.isNotEmpty() && words.all { w ->
                items[i].content.contains(w, ignoreCase = true) || items[i].keywords.any { it.contains(w, ignoreCase = true) }
            }
            if (!contains && !(matched.isNotEmpty() && relevant)) return@mapNotNull null
            val norm = K1 * (1 - B + B * lengths[i] / avgLen.coerceAtLeast(1.0))
            val score = matched.sumOf { t ->
                val tf = doc.getValue(t)
                idf.getValue(t) * tf * (K1 + 1) / (tf + norm)
            }
            items[i] to score
        }

        val semantic = semanticScores(queryEmbedding, itemEmbeddings, eligible)
        if (semantic.isEmpty()) return bm25.sortedByDescending { it.second }.take(limit)
        if (bm25.isEmpty()) return semantic.sortedByDescending { it.second }.take(limit)

        // Reciprocal-rank fusion keeps BM25 as the lexical anchor and lets semantic matches rescue paraphrases.
        val fused = HashMap<String, Double>()
        val byId = HashMap<String, MemoryItem>()
        fun add(scores: List<Pair<MemoryItem, Double>>, weight: Double) {
            scores.sortedByDescending { it.second }.forEachIndexed { rank, (item, _) ->
                byId[item.id] = item
                fused[item.id] = (fused[item.id] ?: 0.0) + weight / (RRF_K + rank + 1)
            }
        }
        add(bm25, BM25_WEIGHT)
        add(semantic, SEMANTIC_WEIGHT)
        return fused.entries.mapNotNull { (id, score) -> byId[id]?.let { it to score } }
            .sortedByDescending { it.second }.take(limit)
    }

    private fun semanticScores(
        queryEmbedding: FloatArray?,
        itemEmbeddings: Map<String, FloatArray>,
        eligible: List<Int>,
    ): List<Pair<MemoryItem, Double>> {
        if (queryEmbedding == null || itemEmbeddings.isEmpty()) return emptyList()
        return eligible.mapNotNull { i ->
            val item = items[i]
            val emb = itemEmbeddings[item.id] ?: return@mapNotNull null
            val sim = cosine(queryEmbedding, emb)
            if (sim >= MIN_SEMANTIC) item to sim else null
        }
    }

    private fun cosine(a: FloatArray, b: FloatArray): Double {
        val n = minOf(a.size, b.size)
        if (n == 0) return 0.0
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (i in 0 until n) {
            val x = a[i].toDouble()
            val y = b[i].toDouble()
            dot += x * y
            na += x * x
            nb += y * y
        }
        if (na == 0.0 || nb == 0.0) return 0.0
        return dot / (kotlin.math.sqrt(na) * kotlin.math.sqrt(nb))
    }

    companion object {
        private const val K1 = 1.2
        private const val B = 0.75
        private const val KEYWORD_TF = 2
        private const val MIN_CORPUS = 50
        // Literal lookup splits on whitespace; full-width ideographic space and pasted NBSP also count.
        private val SPACE = Regex("[\\s\\u3000\\u00A0]+")
        private const val RRF_K = 60.0
        private const val BM25_WEIGHT = 0.7
        private const val SEMANTIC_WEIGHT = 0.3
        private const val MIN_SEMANTIC = 0.35
        // Only applies to query words: verbal function word combinations, which are found in almost every sentence. They cannot be considered relevant alone.
        private val STOP_TERMS = setOf(
            "帮我", "给我", "一下", "我的", "不要", "这个", "那个", "可以", "一个", "用户",
            "今天", "这次", "现在", "什么", "怎么", "我们", "一些", "看看",
        )

        /** Cached semantic key for a memory item. Embeddings should be invalidated when this changes. */
        fun semanticKey(item: MemoryItem): String = buildString {
            append(item.kind.name); append('\n')
            append(item.content); append('\n')
            item.keywords.forEach { append(it.trim().lowercase()); append('|') }
        }
    }
}
