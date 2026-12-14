package com.hmx.assistant.core.cap.phone

/**
 * Resolve an app the user names by its label ("Instagram", "PhonePe") to exactly one installed package.
 *
 * A model that has to pick a package out of a long `phone_list_apps` result can pick a neighbouring row:
 * similar labels ("Amazon" and "Amazon Business"), a clone, or a stale package remembered from an old task.
 * Resolving the label here is deterministic: only an exact package or an exact label (case and spacing
 * aside) is opened, and several apps sharing that label are reported instead of one being guessed.
 * A partial name is never opened by itself; the closest installed names are returned so the caller can
 * ask again with an exact one. Packages are never invented: only apps in [apps] can be returned.
 */
internal object AppLookup {
    /** [label] is the installed label (or the package when the label is blank). */
    data class Match(val packageName: String, val label: String)

    sealed interface Result {
        data class Found(val match: Match) : Result
        /** Several installed apps share that exact label; the caller must ask for a package instead of choosing one. */
        data class Ambiguous(val candidates: List<Match>, val total: Int = candidates.size) : Result
        /** Nothing matches exactly; [closest] are installed names worth showing to the caller (may be empty). */
        data class None(val closest: List<Match> = emptyList()) : Result
    }

    /** At most this many candidates are written into the result; they all come from the installed list. */
    const val MAX_CANDIDATES = 6

    fun resolve(query: String, apps: List<Pair<String, String>>): Result {
        val wanted = norm(query)
        if (wanted.isEmpty()) return Result.None()
        val catalog = apps
            .filter { it.first.isNotBlank() }
            .distinctBy { it.first }
            .map { (pkg, label) -> Match(pkg, label.trim().ifEmpty { pkg }) }
        if (catalog.isEmpty()) return Result.None()

        // An exact package written into name selects that one copy, just like package does.
        catalog.firstOrNull { it.packageName.equals(query.trim(), ignoreCase = true) }
            ?.let { return Result.Found(it) }

        // A whole label, ignoring case and spacing: "Phone" must not wander to "PhonePe" when an app is actually called Phone.
        val exact = catalog.filter { norm(it.label) == wanted }
        return when {
            exact.size == 1 -> Result.Found(exact.single())
            exact.size > 1 -> Result.Ambiguous(exact.take(MAX_CANDIDATES), total = exact.size)
            else -> Result.None(closest(catalog, wanted))
        }
    }

    /**
     * Installed names worth suggesting for a name that did not match exactly: a name the query starts,
     * the query starts with, or one containing the other. The most specific (longest) label comes first.
     */
    private fun closest(catalog: List<Match>, wanted: String): List<Match> = catalog
        .filter {
            val label = norm(it.label)
            label.startsWith(wanted) || wanted.startsWith(label) || wanted in label || label in wanted
        }
        .sortedByDescending { norm(it.label).length }
        .take(MAX_CANDIDATES)

    /** Case and spacing are not part of an app name on screen; keep every other character as the user wrote it. */
    private fun norm(s: String) = s.filterNot(Char::isWhitespace).lowercase()
}
