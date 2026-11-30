package com.hmx.assistant.settings

/** The blur level of the background image. */
enum class SkinBlur {
    Off, Light, Strong;

    companion object {
        fun parse(s: String?): SkinBlur = entries.firstOrNull { it.name == s } ?: Light
    }
}

/**
 * Background image (skin) settings. The image itself is in `files/skin/` (see `ui/theme/SkinImage.kt`), here is just how to display it.
 *
 * - [version]:0 means there is no picture (solid color background). Every time a picture is changed, a new value is changed, and the interface re-reads the picture accordingly.
 * - [scrim]: The page background mask covering the image, the percentage, limited to [MIN_SCRIM]–[MAX_SCRIM], the text can be seen clearly through it.
 * - [focus]: The position exposed when the picture is cropped, -1 is the top, 0 is the middle, and 1 is the bottom.
 * - When [accentFromImage] is opened and the color ([hue], hue 0–360) is selected when importing, the accent color will follow the image and does not need to be selected in the settings.
 */
data class SkinSpec(
    val version: Long = 0L,
    val scrim: Int = DEFAULT_SCRIM,
    val blur: SkinBlur = SkinBlur.Light,
    val focus: Float = 0f,
    val accentFromImage: Boolean = true,
    val hue: Float? = null,
) {
    val active: Boolean get() = version != 0L

    /** At this moment, when you want to use the color of the picture as the accent color, it is its hue, otherwise it is null. */
    val accentHue: Float? get() = hue.takeIf { active && accentFromImage }

    companion object {
        const val MIN_SCRIM = 75
        const val MAX_SCRIM = 92
        const val DEFAULT_SCRIM = 82
    }
}
