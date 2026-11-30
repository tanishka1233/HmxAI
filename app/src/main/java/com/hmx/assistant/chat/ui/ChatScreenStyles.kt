package com.hmx.assistant.chat.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hmx.assistant.ui.theme.MaxShapes
import com.hmx.assistant.ui.theme.MaxType

/** How long (milliseconds) the jump target row remains highlighted. */
internal const val JUMP_HIGHLIGHT_MS = 1_800L

/** The position of the vertical line (counted from the left); the step points and the center of the circle are all on this line. */
internal val StepRail = 8.dp

/** The left and right sides of the input field shell are left blank; the empty recommendation cards are also aligned with the left and right sides of the input box. */
internal val ComposerInset = 12.dp

internal val FileTileShape = MaxShapes.Tile
internal val EmptyLead = MaxType.Value
/** Greetings for empty conversations: One stop lighter than the headline (medium bold), with slightly closer spacing. */
internal val EmptyGreeting = MaxType.LargeTitle.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, letterSpacing = (-0.3).sp)
internal val BubbleText = MaxType.Body.copy(fontSize = 15.sp)
/** Answer: Text size, aligned at both ends (the entire Chinese paragraph has neat line endings, except for the last line). */
/** MAX The text of the answer: left-justified (aligning both ends will spread the words), line height is about 1.55 times (the paragraphs are compact, and the paragraphs are separated by paragraph spacing), and the word spacing is slightly loose. */
internal val AnswerText = MaxType.Body.copy(fontSize = 15.sp, lineHeight = 23.5.sp, letterSpacing = 0.2.sp, textAlign = TextAlign.Start)
internal val NowText = MaxType.Value
internal val ClockText = MaxType.Hint.copy(fontFeatureSettings = "tnum")
internal val StepText = MaxType.Caption
internal val StepCurrentText = MaxType.Caption.copy(fontWeight = FontWeight.Medium)
/** The small print that inserts the harvest: 14sp, a little lighter than the main text. */
internal val SupplementText = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal)
/** The capsule on the right that was interrupted while working: one circle smaller than the user bubble, at the lower right corner. */
internal val SteerPillShape = RoundedCornerShape(14.dp, 14.dp, 5.dp, 14.dp)
internal val NoteText = MaxType.Hint
internal val DoneText = MaxType.Caption
internal val NeedTitle = MaxType.Value.copy(fontWeight = FontWeight.SemiBold)
internal val CardBody = MaxType.Body
private val PillText = MaxType.Caption
private val ChipText = MaxType.Hint.copy(fontWeight = FontWeight.Medium)
internal val FileName = MaxType.Body.copy(fontWeight = FontWeight.Medium)
internal val FileMeta = MaxType.Hint

/**
 * The Markdown layout of the chat answer: dark gray text, bold black, paragraph spacing 14 (about half a line more than the line spacing), the title is not enlarged, and the list is light.
 * Quotes and inline code are one shade darker than the answer bubble.
 */
internal fun chatMarkdownLook(c: com.hmx.assistant.ui.theme.MaxColors): com.hmx.assistant.ui.MarkdownLook {
    val deeper = if (c.isDark) androidx.compose.ui.graphics.Color(0x14FFFFFF) else androidx.compose.ui.graphics.Color(0xFFE9EBEF)
    return com.hmx.assistant.ui.MarkdownLook(
        gap = 14,
        flatHeadings = true,
        bodyInk = if (c.isDark) androidx.compose.ui.graphics.Color(0xFFE2E2E6) else androidx.compose.ui.graphics.Color(0xFF2B2E34),
        strongInk = c.ink,
        markerInk = c.ink3,
        quoteFill = deeper,
        codeFill = deeper,
    )
}
