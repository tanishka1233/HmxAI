package com.hmx.assistant.chat.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import android.provider.Settings
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.core.graphics.drawable.toBitmap
import com.hmx.assistant.R
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.i18n.uiLocale
import kotlin.random.Random
import com.hmx.assistant.settings.RecommendedTask
import com.hmx.assistant.ui.theme.MaxIcons

/**
 * Example in an empty conversation: Click and fill in the prompt word [task] into the input box; [app] is the icon corresponding to App on the phone,
 * If not, look at [site](the site's own logo), and there is no use [fallback] anymore.
 */
internal data class Idea(val task: RecommendedTask, val app: ImageBitmap?, val fallback: ImageVector, val site: Int? = null, val blurb: String? = null)

/** Built-in inspiration example: text + what type of system action to use to find App that connects to it. App cannot be found and is not displayed. */
private class Seed(val id: String, val text: Int, val intent: () -> Intent, val fallback: ImageVector)

private val seeds = listOf(
    Seed("maps", R.string.chat_idea_maps, { Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=coffee")) }, MaxIcons.Globe),
    Seed("camera", R.string.chat_idea_camera, { Intent(MediaStore.ACTION_IMAGE_CAPTURE) }, MaxIcons.Camera),
    Seed("sms", R.string.chat_idea_sms, { Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")) }, MaxIcons.Message),
    Seed("news", R.string.chat_idea_news, { Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")) }, MaxIcons.Search),
    Seed("dark", R.string.chat_idea_dark, { Intent(Settings.ACTION_SETTINGS) }, MaxIcons.Moon),
    Seed("music", R.string.chat_idea_music, { Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC) }, MaxIcons.Spark),
    Seed("email", R.string.chat_idea_email, { Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_EMAIL) }, MaxIcons.Message),
    Seed("screenshot", R.string.chat_idea_screenshot, { Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY) }, MaxIcons.Photo),
    Seed("meeting", R.string.chat_idea_meeting, { Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR) }, MaxIcons.Calendar),
)

/** There are less than this number of items installed on the mobile phone in the case library, so I will add them with examples of system actions to prevent the scroll bar from becoming empty. */
private const val MIN_LIBRARY = 8

/** The content of the empty dialogue: several promotion examples in the carousel above, and two scrolling examples below. */
internal data class EmptyIdeas(val featured: List<Idea>, val rows: List<List<Idea>>)

/**
 * The promotion card above is a few hard-coded items by [ChatCopy.promos], according to the current interface language; the two scroll bars below are from the [IdeaLibrary] case library,
 * Only App installed on mobile phones are listed. If the installation is too small, use a few system actions (map, camera, calendar...) to make up for it. Read PackageManager and call it on the background thread.
 */
internal fun loadEmptyIdeas(context: Context, random: Random): EmptyIdeas {
    val pm = context.packageManager
    fun iconOf(pkg: String): ImageBitmap? = icons.getOrPut(pkg) {
        runCatching { pm.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull() ?: return null
    }
    fun handler(intent: Intent): String? = runCatching {
        pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .map { it.activityInfo.packageName }.firstOrNull { it != "android" && it != context.packageName }
    }.getOrNull()

    val featured = ChatCopy.promos.mapIndexed { i, p ->
        val (pkg, site) = when (p.kind) {
            ChatCopy.ExampleKind.Web -> null to R.drawable.ic_site_github
            // The Chinese interface is Xiaohongshu, other languages ​​are X; when App is not installed, X uses its own logo
            ChatCopy.ExampleKind.Follow -> if (uiLocale().language == "zh") "com.xingin.xhs" to null else "com.twitter.android" to R.drawable.ic_site_x
            ChatCopy.ExampleKind.GroupChat -> "com.tencent.mm" to null
            ChatCopy.ExampleKind.Share -> context.packageName to null
            else -> null to null
        }
        Idea(RecommendedTask("promo-$i", p.title, p.prompt), pkg?.let(::iconOf), fallbackFor(p.kind), site, p.blurb)
    }
    val library = IdeaLibrary.load(context, uiLocale()).mapIndexedNotNull { i, e ->
        val icon = e.packages.firstNotNullOfOrNull(::iconOf) ?: return@mapIndexedNotNull null
        e.scene to Idea(RecommendedTask("idea-lib-$i", e.text, e.text), icon, MaxIcons.Spark)
    }
    val filler = if (library.size >= MIN_LIBRARY) emptyList() else seeds.mapNotNull { seed ->
        val pkg = handler(seed.intent()) ?: return@mapNotNull null
        val text = tr(seed.text)
        "system-${seed.id}" to Idea(RecommendedTask("idea-${seed.id}", text, text), iconOf(pkg), seed.fallback)
    }
    val rows = IdeaLibrary.arrange(library + filler, { it.first }, random).map { row -> row.map { it.second } }
    return EmptyIdeas(featured, rows)
}

/** The App icon has been drawn, according to the package name; App If you change the icon, you have to wait for the process to restart before updating, which is enough. */
private val icons = java.util.concurrent.ConcurrentHashMap<String, ImageBitmap>()

private fun fallbackFor(kind: ChatCopy.ExampleKind): ImageVector = when (kind) {
    ChatCopy.ExampleKind.Web -> MaxIcons.Globe
    ChatCopy.ExampleKind.Follow -> MaxIcons.Person
    ChatCopy.ExampleKind.GroupChat -> MaxIcons.Message
    ChatCopy.ExampleKind.Share -> MaxIcons.Share
    ChatCopy.ExampleKind.Alarm -> MaxIcons.Alarm
    ChatCopy.ExampleKind.Schedule -> MaxIcons.Calendar
}
