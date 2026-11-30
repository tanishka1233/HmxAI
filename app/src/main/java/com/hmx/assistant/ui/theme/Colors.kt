package com.hmx.assistant.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import com.hmx.assistant.settings.ThemeAccent

/**
 * All colors used in the interface. Pages are always taken from [MaxTheme.colors], no dead color values ​​are written.
 * Solid colors are only used for emphasis (main button, selection, switch, user message) and status (success, need you, error); icon blocks are always neutral.
 */
@Immutable
class MaxColors(
    /** Page background. */
    val bg: Color,
    /** Cards, groups. */
    val surface: Color,
    /** Shallow fill: sub-button, segmented control bottom, code block bottom. */
    val fill: Color,
    /** Three levels of text: main text, secondary text, and auxiliary text. */
    val ink: Color,
    val ink2: Color,
    val ink3: Color,
    /** Between the main text and the auxiliary text: a word that is a little lighter than the main text (use it after inserting the small text). */
    val inkSoft: Color,
    /** Divider. */
    val hair: Color,
    /** Card strokes. */
    val edge: Color,
    val accent: Color,
    val accentSoft: Color,
    /** Text and icons on accent colors. */
    val onAccent: Color,
    val ok: Color,
    val okSoft: Color,
    /** "Need you": [warn] is used for text, [warnSolid] is used for dots and strokes. */
    val warn: Color,
    val warnSolid: Color,
    val warnSoft: Color,
    val bad: Color,
    val badSoft: Color,
    /** The bottom of the icon block. */
    val neutralSoft: Color,
    /** MAX Bottom answer: A little darker gray than the page background, and distinguished from the user's blue bubble. */
    val answer: Color,
    /** Gray capsule, closed switch. */
    val greySoft: Color,
    /** The bottom and stroke of floating glass (input fields, buttons floating on content). */
    val glass: Color,
    val glassEdge: Color,
    /** Card shadow; in dark colors, the card only relies on strokes and is transparent. */
    val cardShadow: Color,
    /** The shadow of the suspended element. */
    val floatShadow: Color,
    /** Switch round button. */
    val thumb: Color,
    /**
     * The colors classified in the chart (for example, one for each service provider) are taken in a fixed order; any excess colors are classified into [seriesOther].
     * Only color the graphics, and use ink level three for text.
     */
    val series: List<Color>,
    val seriesOther: Color,
    /** Chart grid lines. */
    val grid: Color,
    val isDark: Boolean,
) {
    /** Change to an accent color and leave the rest unchanged; the transparency of the light base remains the same (10% for light and 16% for dark). */
    fun withAccent(accent: Color, onAccent: Color) = MaxColors(
        bg = bg, surface = surface, fill = fill, ink = ink, ink2 = ink2, ink3 = ink3, inkSoft = inkSoft, hair = hair, edge = edge,
        accent = accent, accentSoft = accent.copy(alpha = if (isDark) 0x29 / 255f else 0x1A / 255f), onAccent = onAccent,
        ok = ok, okSoft = okSoft, warn = warn, warnSolid = warnSolid, warnSoft = warnSoft, bad = bad, badSoft = badSoft,
        neutralSoft = neutralSoft, answer = answer, greySoft = greySoft, glass = glass, glassEdge = glassEdge,
        cardShadow = cardShadow, floatShadow = floatShadow, thumb = thumb, series = series, seriesOther = seriesOther,
        grid = grid, isDark = isDark,
    )

    /**
     * The colors used for the chat page: the page is pure white under light color, MAX's answers are light gray solid color bubbles, and user bubbles are solid color with light accent color;
     * Under dark color, the answer is a solid color one level lighter than the page. The solid color does not overlap the transparent black to avoid graying and dirty.
     */
    fun forChat(): MaxColors {
        val page = if (isDark) bg else surface
        return MaxColors(
            bg = page, surface = surface, fill = fill, ink = ink, ink2 = ink2, ink3 = ink3, inkSoft = inkSoft, hair = hair, edge = edge,
            accent = accent, accentSoft = accentSoft, onAccent = onAccent,
            ok = ok, okSoft = okSoft, warn = warn, warnSolid = warnSolid, warnSoft = warnSoft, bad = bad, badSoft = badSoft,
            neutralSoft = neutralSoft, answer = if (isDark) Color(0xFF1C1C1F) else Color(0xFFF4F5F7), greySoft = greySoft,
            glass = if (isDark) glass else Color(0xF5FFFFFF), glassEdge = glassEdge,
            cardShadow = cardShadow, floatShadow = floatShadow, thumb = thumb, series = series, seriesOther = seriesOther,
            grid = grid, isDark = isDark,
        )
    }

    /**
     * The color scheme of the simple list page (settings, AI phone): pure white groups are placed on the light gray page, and the groups have no strokes or shadows.
     * Under dark color, the page is pure black, and the grouping is dark gray.
     */
    fun forPlainList(): MaxColors = MaxColors(
        bg = if (isDark) Color(0xFF000000) else Color(0xFFF2F2F4),
        surface = if (isDark) Color(0xFF1C1C1E) else Color(0xFFFFFFFF),
        fill = fill, ink = ink, ink2 = ink2, ink3 = ink3, inkSoft = inkSoft, hair = hair,
        edge = Color.Transparent,
        accent = accent, accentSoft = accentSoft, onAccent = onAccent,
        ok = ok, okSoft = okSoft, warn = warn, warnSolid = warnSolid, warnSoft = warnSoft, bad = bad, badSoft = badSoft,
        neutralSoft = neutralSoft, answer = answer, greySoft = greySoft, glass = glass, glassEdge = glassEdge,
        cardShadow = Color.Transparent, floatShadow = floatShadow, thumb = thumb, series = series, seriesOther = seriesOther,
        grid = grid, isDark = isDark,
    )

    /** The base of the user bubble: a light accent color pressed into a solid color. */
    val userBubble: Color
        get() = accent.copy(alpha = if (isDark) 0.24f else 0.09f).compositeOver(if (isDark) bg else surface)
}

val LightColors = MaxColors(
    bg = Color(0xFFF7F7F8),
    surface = Color(0xFFFFFFFF),
    fill = Color(0x0A000000),
    ink = Color(0xFF1C1C1E),
    ink2 = Color(0xFF5F6068),
    ink3 = Color(0xFF9A9BA3),
    inkSoft = Color(0xFF4A4A50),
    hair = Color(0x12000000),
    edge = Color(0x0D000000),
    accent = Color(0xFF0A7CFF),
    accentSoft = Color(0x1A0A7CFF),
    onAccent = Color(0xFFFFFFFF),
    ok = Color(0xFF1F9D55),
    okSoft = Color(0x1F1F9D55),
    warn = Color(0xFFB86E00),
    warnSolid = Color(0xFFFF9F0A),
    warnSoft = Color(0x1FFF9F0A),
    bad = Color(0xFFE5483D),
    badSoft = Color(0x1AE5483D),
    neutralSoft = Color(0x0B000000),
    answer = Color(0x09000000),
    greySoft = Color(0x1F767680),
    glass = Color(0xB8FFFFFF),
    glassEdge = Color(0x0F000000),
    cardShadow = Color(0xFF000000),
    floatShadow = Color(0xFF000000),
    thumb = Color(0xFFFFFFFF),
    series = listOf(Color(0xFF2A78D6), Color(0xFFEB6834), Color(0xFF1BAF7A)),
    seriesOther = Color(0xFFB4B5BC),
    grid = Color(0x0F000000),
    isDark = false,
)

val DarkColors = MaxColors(
    bg = Color(0xFF0E0E10),
    surface = Color(0xFF1A1A1D),
    fill = Color(0x0FFFFFFF),
    ink = Color(0xFFF2F2F4),
    ink2 = Color(0xFFA4A5AD),
    ink3 = Color(0xFF6C6D75),
    inkSoft = Color(0xFFC6C6CD),
    hair = Color(0x14FFFFFF),
    edge = Color(0x0FFFFFFF),
    accent = Color(0xFF3D97FF),
    accentSoft = Color(0x293D97FF),
    onAccent = Color(0xFFFFFFFF),
    ok = Color(0xFF3CCF7A),
    okSoft = Color(0x243CCF7A),
    warn = Color(0xFFFFB340),
    warnSolid = Color(0xFFFF9F0A),
    warnSoft = Color(0x29FF9F0A),
    bad = Color(0xFFFF6961),
    badSoft = Color(0x24FF6961),
    neutralSoft = Color(0x12FFFFFF),
    answer = Color(0x0DFFFFFF),
    greySoft = Color(0x38767680),
    glass = Color(0xB81A1A1D),
    glassEdge = Color(0x14FFFFFF),
    cardShadow = Color.Transparent,
    floatShadow = Color(0xFF000000),
    thumb = Color(0xFFFFFFFF),
    series = listOf(Color(0xFF3987E5), Color(0xFFD95926), Color(0xFF199E70)),
    seriesOther = Color(0xFF5A5B62),
    grid = Color(0x12FFFFFF),
    isDark = true,
)

/** Take a complete set of colors by shades and accents. Blue is [LightColors] / [DarkColors] itself; other colors only replace the three items of the accent color. */
fun palette(dark: Boolean, accent: ThemeAccent): MaxColors {
    val base = if (dark) DarkColors else LightColors
    if (accent == ThemeAccent.Blue) return base
    val (color, on) = accentTone(accent, dark)
    return base.withAccent(color, on)
}

/**
 * The value of the accent color in light/dark colors, and the color of the text and icons above it.
 * The contrast of the text is no less than the default blue, and the contrast with the page background is no less than 3:1 (see `AccentPaletteTest`).
 */
fun accentTone(accent: ThemeAccent, dark: Boolean): Pair<Color, Color> = when (accent) {
    ThemeAccent.Blue -> (if (dark) DarkColors else LightColors).let { it.accent to it.onAccent }
    ThemeAccent.Indigo -> Color(if (dark) 0xFF7D7AFF else 0xFF5856D6) to Color.White
    ThemeAccent.Purple -> Color(if (dark) 0xFFBF5AF2 else 0xFF9B3FD9) to Color.White
    ThemeAccent.Pink -> Color(if (dark) 0xFFFF4F80 else 0xFFE0306A) to Color.White
    ThemeAccent.Teal -> Color(if (dark) 0xFF1E9E97 else 0xFF0A8F8A) to Color.White
    // The graphite under the dark color is light gray, with dark words on it
    ThemeAccent.Graphite -> if (dark) Color(0xFFE5E5EA) to Color(0xFF1C1C1E) else Color(0xFF3A3A3C) to Color.White
}

/** When there is no package in [MaxTheme] (such as interface testing), press the light color. */
val LocalMaxColors = staticCompositionLocalOf { LightColors }
