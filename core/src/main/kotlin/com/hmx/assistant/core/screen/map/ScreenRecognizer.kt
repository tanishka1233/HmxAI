package com.hmx.assistant.core.screen.map

/** Screen recognition results: Which screen was recognized [id], confidence level [confidence], which skeleton anchor points were hit [matched]. */
data class Recognition(val id: String, val confidence: Double, val matched: Set<String>)

/**
 * Screen recognition: pure function, zero model call. Give the skeleton text collection of the current screen [texts] (reusing the caliber of `RouteAnchors.texts`,
 * Go to numbers, list content, input boxes, and words typed by the user), and find the most similar screen in [nodes].
 *
 * Sorting is based on `(overlap count, coverage, rarity)` divided into one cent: `confidence = coverage × mean rarity`.
 * Coverage = |S ∩ anchors| / |anchors|; Rarity = Σ 1/max (1, how many screens has this text appeared on).
 * "Confirm/Return" is available everywhere. The rarity pushes the confidence level below the threshold → if you don't know, return null, if you don't guess (design D2).
 */
object ScreenRecognizer {
    fun identify(texts: Set<String>, nodes: List<ScreenNode>, confidenceMin: Double = 0.5): Recognition? {
        if (nodes.isEmpty() || texts.isEmpty()) return null
        // How many screens of anchors does each skeleton text appear in (document frequency)
        val df = nodes.flatMap { it.anchors.keys }.groupingBy { it }.eachCount()

        var best: ScreenNode? = null
        var bestScore = -1.0
        var bestMatched: Set<String> = emptySet()
        var bestOverlap = 0

        for (node in nodes) {
            if (node.anchors.isEmpty()) continue
            val matched = node.anchors.keys.filterTo(linkedSetOf()) { it in texts }
            if (matched.isEmpty()) continue
            val coverage = matched.size.toDouble() / node.anchors.size
            val rarityMean = matched.sumOf { 1.0 / maxOf(1, df[it] ?: 1) } / matched.size
            val score = coverage * rarityMean
            // If the scores are the same, the one with the greater number of coincidences will be chosen.
            if (score > bestScore || (score == bestScore && matched.size > bestOverlap)) {
                best = node
                bestScore = score
                bestMatched = matched
                bestOverlap = matched.size
            }
        }

        val node = best ?: return null
        if (bestScore < confidenceMin) return null
        return Recognition(node.id, bestScore, bestMatched)
    }
}
