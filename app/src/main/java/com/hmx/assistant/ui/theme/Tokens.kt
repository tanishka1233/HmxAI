package com.hmx.assistant.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The word mark "MAX" uses this weight uniformly: one step lighter than the title, and the top column, side column, and answer header look like the same name. */
val WordmarkWeight = FontWeight.Medium

/** Font size and weight. Only the size, font weight, and line height are determined, and the color is determined by where it is used. */
object MaxType {
    /** Headline: Empty status, welcome page. */
    val LargeTitle = TextStyle(fontSize = 28.sp, lineHeight = 35.sp, fontWeight = FontWeight.Bold)
    /** Page title: Top bar. */
    val Title = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    /** Text, line headings. */
    val Body = TextStyle(fontSize = 15.5.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal)
    /** Card titles and other text that need to be emphasized. */
    val BodyStrong = TextStyle(fontSize = 15.5.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    /** Description text. */
    val Caption = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal)
    /** Group subtitles. */
    val Label = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
    /** Tips, footers. */
    val Hint = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.Normal)
    /** The value at the end of the line. */
    val Value = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal)
    /** Logo, label, minimal count. */
    val Micro = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Normal)
    /** Super large numbers: Use large numbers for display of total amount, verification code, etc. */
    val Display = TextStyle(fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold)
}

/** spacing. Leave [Page] on the left and right sides of the page. */
object MaxSpace {
    val S4 = 4.dp
    val S8 = 8.dp
    val S12 = 12.dp
    val S16 = 16.dp
    val S20 = 20.dp
    val S24 = 24.dp
    val Page = 16.dp
}

/** The sizes of various elements. */
object MaxSize {
    val TopBar = 56.dp
    val IconButton = 40.dp
    val RowMin = 52.dp
    val Button = 52.dp
    val Composer = 52.dp
    val Icon = 22.dp
    /** The icon block on the left side of the list line, the graphic inside is [TileIcon]. */
    val Tile = 30.dp
    val TileIcon = 18.dp
    /** Small icons such as end-of-line arrows. */
    val SmallIcon = 16.dp
    const val IconStroke = 1.7f
}

/** Rounded corners. */
object MaxRadius {
    /** Minimal: logos, dots. */
    val Micro = 4.dp
    val BubbleTail = 6.dp
    val Tile = 9.dp
    /** Small cards, pictures, chips. */
    val Chip = 12.dp
    val Button = 14.dp
    val Card = 16.dp
    val Bubble = 20.dp
    /** Rounded corners of user and answer bubbles in chat. */
    val ChatBubble = 16.dp
    /** Large cards, dialog boxes, and bottom pop-ups. */
    val Sheet = 24.dp
}

/** Commonly used shapes; top-level constants, not newly created during reorganization. */
object MaxShapes {
    val Micro = RoundedCornerShape(MaxRadius.Micro)
    val Card = RoundedCornerShape(MaxRadius.Card)
    val Chip = RoundedCornerShape(MaxRadius.Chip)
    val Sheet = RoundedCornerShape(MaxRadius.Sheet)
    /** Bottom pop-up window: the upper two corners are rounded and the lower right angles. */
    val SheetTop = RoundedCornerShape(topStart = MaxRadius.Bubble, topEnd = MaxRadius.Bubble)
    /** User message bubble: The lower right corner is the tail corner. */
    val UserBubble = RoundedCornerShape(MaxRadius.ChatBubble, MaxRadius.ChatBubble, MaxRadius.BubbleTail, MaxRadius.ChatBubble)
    /** MAX's answer: The lower left corner is the tail corner, which is symmetrical to the user bubble. */
    val AnswerBubble = RoundedCornerShape(MaxRadius.ChatBubble, MaxRadius.ChatBubble, MaxRadius.ChatBubble, MaxRadius.BubbleTail)
    /** MAX When firing continuously, the last few bars: the upper left corner connected to the previous bar is also smaller. */
    val AnswerBubbleJoined = RoundedCornerShape(MaxRadius.BubbleTail, MaxRadius.ChatBubble, MaxRadius.ChatBubble, MaxRadius.BubbleTail)
    val Button = RoundedCornerShape(MaxRadius.Button)
    val Tile = RoundedCornerShape(MaxRadius.Tile)
    /** Input field shell: Fixed rounded corners, the rounded corners remain unchanged when there are multiple lines (unlike [Pill] which becomes rounded with height). */
    val Composer = RoundedCornerShape(MaxRadius.Sheet)
    val Pill = CircleShape
}
