package com.hmx.assistant.device

import com.hmx.assistant.core.device.CredentialKind

/**
 * General rules: Only input boxes with password signs in SystemUI are recognized; edit boxes are distinguished by input type PIN (numbers) and passwords (non-numbers).
 * The PIN box on the original Android lock screen was drawn by myself (`pinEntry` / `PasswordTextView`). Regardless of whether editable is declared or not, only the original set of names is recognized as PIN.
 * When the edit box does not declare the input type (TYPE_NULL, the keyboard is drawn by the page itself), check whether there are complete numeric keys 0-9 in the same window: if there is a PIN page, it does not count as a password page.
 * All other non-editable controls, SIM PIN will not be recognized. If you are not sure, do not enter.
 */
internal object KeyguardFields {
    fun matches(kind: CredentialKind, id: String, className: String, password: Boolean, editable: Boolean, numeric: Boolean,
        untyped: Boolean = false, digitPad: Boolean = false): Boolean {
        if (!password || !id.startsWith("com.android.systemui:id/") || "sim" in id.lowercase()) return false
        val pinView = id == "com.android.systemui:id/pinEntry" &&
            (className == "com.android.keyguard.PasswordTextView" || digitPad && (editable || untyped))
        val pinField = numeric || untyped && digitPad
        return when (kind) {
            CredentialKind.Pin -> pinView || editable && pinField
            // The original PIN box is reported as editable on some systems but does not report the numeric type. It is still just a PIN box and cannot recognize both.
            CredentialKind.Password -> editable && !pinField && !pinView
        }
    }

    /** When the text or description of the control is a digit (can have alphabetic phonetic notation, such as "2 ABC"), this number is returned, which is used to identify the keys of the numeric keyboard. */
    fun digitKey(text: String?, description: String?): Char? =
        listOfNotNull(text, description).firstNotNullOfOrNull { s ->
            s.trim().takeIf { it.isNotEmpty() && it[0] in '0'..'9' && (it.length == 1 || !it[1].isLetterOrDigit()) }?.get(0)
        }

    /** A numeric keyboard must have keys 0–9. */
    fun isDigitPad(keys: Set<Char>): Boolean = ('0'..'9').all { it in keys }
}
