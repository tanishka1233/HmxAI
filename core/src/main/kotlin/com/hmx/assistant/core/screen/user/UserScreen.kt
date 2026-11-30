package com.hmx.assistant.core.screen.user

/** A line of words on the screen: [x]/[[y] is its center, the same set of 0–999 coordinates as the click (upper left 0,0). */
data class ScreenLine(val text: String, val x: Int, val y: Int)

/**
 * The "screen at the moment" sent by the user: the screen the user is looking at on the home screen when double-clicking the screenshot button in the capsule or card.
 * It's not the same thing as a picture picked from an album or file: it says "I'm looking at this now", with the foreground App, the captured moment and the words on the screen.
 * [packageName]/[appLabel] is the frontend App (cannot be read as null); [[blocked] does not allow screenshots on the page (anti-screenshot), there is no screen, [lines] is also empty;
 * [lines] are the words on the screen (in the accessibility tree, recognized words will be added when the tree is not enough), [fromOcr] when there are recognized words in it.
 */
data class UserScreen(
    val id: String,
    val takenAt: Long,
    val packageName: String?,
    val appLabel: String?,
    val blocked: Boolean = false,
    val lines: List<ScreenLine> = emptyList(),
    val fromOcr: Boolean = false,
) {
    /** How to call that App: if it has a name, use its name, but not the package name. */
    val app: String get() = appLabel?.takeIf(String::isNotBlank) ?: packageName ?: UNKNOWN_APP

    companion object {
        const val UNKNOWN_APP = "某个 App"
    }
}

/** Take the screen sent by the user in this conversation by number: the description and screenshot may no longer be available (return null if not read). */
interface UserScreenSource {
    suspend fun screen(id: String): UserScreen?

    /** The screenshot (JPEG or PNG); the page that does not allow screenshots or cannot be read is null. */
    suspend fun image(id: String): ByteArray?
}

/** A screenshot that has not yet been sent: the screen ([jpeg], null when screenshots are not allowed, and the description ([screen], the number is determined when saving in the conversation). */
class CapturedScreen(val jpeg: ByteArray?, val screen: UserScreen, val sourcePackages: Set<String> = setOfNotNull(screen.packageName))
