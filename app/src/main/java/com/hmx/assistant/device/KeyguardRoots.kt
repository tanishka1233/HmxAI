package com.hmx.assistant.device

/**
 * Where to read the lock screen credentials page: First use the accessible window list of the home screen; when there is no SystemUI window in it (the entire list is empty when the screen is locked in some systems, #307),
 * Return to the old version of the main screen window list and the root node of the currently active window. The only way out is to "read from where", which still only recognizes the contents of SystemUI.
 * The keystrokes are still directed to SystemUI only.
 */
internal object KeyguardRoots {
    enum class Source(val tag: String) { Display("display"), Legacy("legacy"), ActiveRoot("active_root"), None("none") }

    data class Pick<W>(val source: Source, val roots: List<W>)

    fun <W> pick(display: List<W>, legacy: () -> List<W>, activeRoot: () -> W?, systemUi: (W) -> Boolean): Pick<W> {
        display.filter(systemUi).takeIf { it.isNotEmpty() }?.let { return Pick(Source.Display, it) }
        legacy().filter(systemUi).takeIf { it.isNotEmpty() }?.let { return Pick(Source.Legacy, it) }
        activeRoot()?.takeIf(systemUi)?.let { return Pick(Source.ActiveRoot, listOf(it)) }
        return Pick(Source.None, emptyList())
    }
}
