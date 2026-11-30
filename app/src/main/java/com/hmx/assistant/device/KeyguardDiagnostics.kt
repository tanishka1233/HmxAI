package com.hmx.assistant.device

import com.hmx.assistant.core.device.CredentialKind

/** Lock screen recognition and diagnosis only retains the technical attributes of system controls; resource names and class names also limit characters and length, and do not accept on-screen text. */
internal object KeyguardDiagnostics {
    fun name(value: CharSequence?): String = value?.toString().orEmpty().take(160).map { c ->
        if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "_.\$:/-") c else '_'
    }.joinToString("").ifEmpty { "unknown" }

    fun window(
        index: Int,
        focused: Boolean,
        passwordNodes: Int,
        digits: Int,
        padKeys: Int,
        pinLayout: Boolean,
    ): String = "window[index=$index,focused=$focused,password_nodes=$passwordNodes,digits=$digits," +
        "pad_keys=$padKeys,pin_layout=$pinLayout]"

    /** Which list the credential page is taken from, and the size of each list: distinguish "The entire window list is empty" "The screen number is wrong" "The active window is not SystemUI". */
    fun source(source: String, displayIds: List<Int>, legacyWindows: Int, activeRootPackage: CharSequence?): String =
        "keyguard_source[source=$source,display_ids=${displayIds.joinToString("/").ifEmpty { "none" }}," +
            "legacy_windows=$legacyWindows,active_root=${activeRootPackage?.let(::name) ?: "none"}]"

    fun windowInfo(
        index: Int,
        type: Int,
        packageName: CharSequence?,
        focused: Boolean,
        active: Boolean,
    ): String = "window_info[index=$index,type=$type,package=${name(packageName)},focused=$focused,active=$active]"

    fun field(
        id: CharSequence?,
        className: CharSequence?,
        editable: Boolean,
        numeric: Boolean,
        untyped: Boolean,
        digitPad: Boolean,
        focused: Boolean,
        match: CredentialKind?,
    ): String = "field[id=${name(id)},class=${name(className)},editable=$editable,numeric=$numeric," +
        "untyped=$untyped,digit_pad=$digitPad,focused=$focused,match=${match?.name?.lowercase() ?: "none"}]"
}
