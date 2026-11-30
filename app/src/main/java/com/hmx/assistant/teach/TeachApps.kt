package com.hmx.assistant.teach

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import com.hmx.assistant.task.ConfirmationNotifier

/**
 * Identify the desktop and default browser according to system intent, without recognizing the brand or spelling out the package name.
 * If any step cannot be found, an empty set will be returned/the package name will be rolled back: folding will be fail-open, so steps will not be deleted by mistake.
 */
internal object TeachApps {
    fun launchers(context: Context): Set<String> = runCatching {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        context.packageManager.queryIntentActivities(home, 0).map { it.activityInfo.packageName }.toSet()
    }.getOrDefault(emptySet())

    fun defaultBrowsers(context: Context): Set<String> = runCatching {
        val view = Intent(Intent.ACTION_VIEW).apply { data = Uri.parse("http://") }
        context.packageManager.queryIntentActivities(view, PackageManager.MATCH_DEFAULT_ONLY)
            .map { it.activityInfo.packageName }.toSet()
    }.getOrDefault(emptySet())

    fun label(context: Context, packageName: String): String =
        runCatching { ConfirmationNotifier.appLabel(context, packageName) }.getOrDefault(packageName)
}
