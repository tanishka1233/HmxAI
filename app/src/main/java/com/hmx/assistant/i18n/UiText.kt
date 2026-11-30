package com.hmx.assistant.i18n

import android.content.res.Resources
import com.hmx.assistant.R
import java.util.Locale
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes

/**
 * Where does the interface text come from? App is the Android resource fetched according to App language ([ResourceTexts]); JVM is replaced by the implementation of directly reading the resource file in the single test.
 * Compose Where stringResource can be used, use it as usual; here it is used for codes that do not count text in the interface (status copy, notifications, services, data of suspended capsules).
 */
interface UiTexts {
    fun string(@StringRes id: Int, args: Array<out Any?>): String
    fun plural(@PluralsRes id: Int, count: Int, args: Array<out Any?>): String
}

/** The [UiTexts]:App currently used in the process is loaded at startup. */
object UiText {
    @Volatile
    var source: UiTexts? = null

    internal fun require(): UiTexts = source ?: error("UiText.source is not installed")
}

/** Take an interface text; if there is [args], fill it in according to the format (same as Resources.getString). */
fun tr(@StringRes id: Int, vararg args: Any?): String = UiText.require().string(id, args)

/** Take an interface text that changes with the number; if [args] is not given, fill in [count] as the only parameter. */
fun trPlural(@PluralsRes id: Int, count: Int, vararg args: Any?): String = UiText.require().plural(id, count, args)

/** Android resource implementation; [resources] Every time it is retrieved, the language will be changed accordingly. */
class ResourceTexts(private val resources: () -> Resources) : UiTexts {
    override fun string(id: Int, args: Array<out Any?>): String =
        if (args.isEmpty()) resources().getString(id) else resources().getString(id, *args)

    override fun plural(id: Int, count: Int, args: Array<out Any?>): String =
        resources().getQuantityString(id, count, *(if (args.isEmpty()) arrayOf(count) else args))
}

/** Write the names of the Locale: week and month corresponding to the interface language according to it. */
fun uiLocale(): Locale = Locale.forLanguageTag(tr(R.string.ui_locale))
