package com.hmx.assistant.core.cap.phone

/**
 * Resolve an app the user names by its label ("Instagram", "PhonePe") to exactly one installed package.
 *
 * A model that has to pick a package out of a long `phone_list_apps` result can pick a neighbouring row:
 * similar labels ("Amazon" and "Amazon Business"), a clone, or a stale package remembered from an old task.
 * Resolving the label here is deterministic and reports ambiguity instead of guessing, so the wrong app is
 * not opened silently. Packages are never invented: only apps in [apps] can be returned.
 */
internal object AppLookup {
    /** [label] is the installed label (or the package when the label is blank); [exact] says the query named the whole label. */
    data class Match(val packageName: String, val label: String, val exact: Boolean)

    sealed interface Result {
        data class Found(val match: Match) : Result
        /** Several installed apps fit; the caller must ask for a package instead of choosing one. */
        data class Ambiguous(val candidates: List<Match>, val total: Int = candidates.size) : Result
        /** Nothing fits; [closest] are installed names worth showing to the caller (may be empty). */
        data class None(val closest: List<Match> = emptyList()) : Result
    }

    /** At most this many candidates are written into an ambiguity result; they all come from the installed list. */
    const val MAX_CANDIDATES = 6

    /** Shorter queries are only matched whole: "Go" must not wander to "Google". */
    private const val MIN_PARTIAL = 3

    fun resolve(query: String, apps: List<Pair<String, String>>): Result {
        val wanted = norm(query)
        if (wanted.isEmpty()) return Result.None()
        val catalog = apps
            .filter { it.first.isNotBlank() }
            .distinctBy { it.first }
            .map { (pkg, label) -> Match(pkg, label.trim().ifEmpty { pkg }, exact = false) }
        if (catalog.isEmpty()) return Result.None()

        // An exact package written into name selects that one copy, just like package does.
        catalog.firstOrNull { it.packageName.equals(query.trim(), ignoreCase = true) }
            ?.let { return Result.Found(it.copy(exact = true)) }

        // Whole label first: "Phone" must not wander to "PhonePe" when an app is actually called Phone.
        pick(catalog.filter { norm(it.label) == wanted }, exact = true)?.let { return it }
        if (wanted.length < MIN_PARTIAL) return Result.None(closest(catalog, wanted))

        // Then a label that starts with the name, then one that contains it. Ambiguity stops the search:
        // a broader layer must never turn several close matches into one guessed app.
        pick(catalog.filter { norm(it.label).startsWith(wanted) }, exact = false)?.let { return it }
        pick(catalog.filter { wanted in norm(it.label) }, exact = false)?.let { return it }
        return Result.None(closest(catalog, wanted))
    }

    private fun pick(hits: List<Match>, exact: Boolean): Result? = when {
        hits.isEmpty() -> null
        hits.size == 1 -> Result.Found(hits[0].copy(exact = exact))
        else -> Result.Ambiguous(hits.take(MAX_CANDIDATES), total = hits.size)
    }

    /** Installed names that contain the query or are contained in it: a hint for the model, never a match. */
    private fun closest(catalog: List<Match>, wanted: String): List<Match> = catalog
        .filter { wanted in norm(it.label) || norm(it.label) in wanted }
        .sortedByDescending { norm(it.label).length }
        .take(MAX_CANDIDATES)

    /** Case and spacing are not part of an app name on screen; keep every other character as the user wrote it. */
    private fun norm(s: String) = s.filterNot(Char::isWhitespace).lowercase()
}
