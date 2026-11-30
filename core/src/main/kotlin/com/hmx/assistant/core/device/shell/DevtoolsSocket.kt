package com.hmx.assistant.core.device.shell

/**
 * WebView Local abstract socket for the debugging interface: one for each process with debugging enabled, named `webview_devtools_remote_<pid>`.
 * The built-in assistant only recognizes names like this when connecting, and pid must belong to uid of MAX.
 */
object DevtoolsSocket {
    private const val PREFIX = "webview_devtools_remote_"
    private val NAME = Regex("""webview_devtools_remote_([1-9][0-9]{0,9})""")

    fun name(pid: Int): String = "$PREFIX$pid"

    /** pid in the name; is not like this (additional suffixes, leading 0s, out of range) and returns null. */
    fun pidOf(name: String): Int? = NAME.matchEntire(name)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }

    /** The true uid in `/proc/<pid>/status` (the first column of the Uid row); without this row returns null. */
    fun procUid(status: String): Int? =
        status.lineSequence().firstOrNull { it.startsWith("Uid:") }
            ?.removePrefix("Uid:")?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.toIntOrNull()
}
