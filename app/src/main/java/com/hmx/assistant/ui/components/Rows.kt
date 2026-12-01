package com.hmx.assistant.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.hmx.assistant.R
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.ui.theme.MaxColors
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxShapes
import com.hmx.assistant.ui.theme.MaxSize
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType
import kotlin.math.roundToInt

/** Group subtitle: 13 / 500, auxiliary text color. */
@Composable
fun GroupLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(top = 8.dp, bottom = 8.dp), style = MaxType.Label, color = MaxTheme.colors.ink3)
}

/** Group the instructions below and align them with the text in the card. */
@Composable
fun FooterNote(text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified) {
    Text(
        text, modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        style = MaxType.Hint, color = color.takeOrElse { MaxTheme.colors.ink3 },
    )
}

/** One-line summary + expandable "Details": By default, only [summary] is displayed. Click "Details" to expand the full text of [detail]. The spacing is given by the caller using [modifier]. */
@Composable
fun DetailNote(summary: String, detail: String, modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(modifier) {
        Text(summary, style = MaxType.Hint, color = MaxTheme.colors.ink3)
        if (detail.isNotBlank()) {
            Row(
                Modifier.clickable { open = !open }.padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DirectionalIcon(
                    MaxIcons.Chevron, null,
                    Modifier.size(MaxSize.SmallIcon).rotate(if (open) 90f else 0f),
                    tint = MaxTheme.colors.accent,
                )
                Text(
                    tr(R.string.details), Modifier.padding(start = 2.dp),
                    style = MaxType.Hint.copy(fontWeight = FontWeight.SemiBold), color = MaxTheme.colors.accent,
                )
            }
            if (open) {
                Text(detail, Modifier.padding(top = 6.dp), style = MaxType.Hint, color = MaxTheme.colors.ink2)
            }
        }
    }
}

/** The background color and graphic color of the icon block. Default is neutral; only status is colored. */
enum class TileTone {
    Neutral, Accent, Ok, Warn, Bad;

    fun colors(c: MaxColors): Pair<Color, Color> = when (this) {
        Neutral -> c.neutralSoft to c.ink
        Accent -> c.accentSoft to c.accent
        Ok -> c.okSoft to c.ok
        Warn -> c.warnSoft to c.warn
        Bad -> c.badSoft to c.bad
    }
}

/**
 * Icon block on the left side of the row: 30dp, rounded corners 9, inner graphic 18dp.
 * [brandTile] When non-empty, it is a self-colored brand mark: use it as the background color (the same in both modes), and the graphics retains its own color.
 */
@Composable
fun IconTile(icon: ImageVector, tone: TileTone = TileTone.Neutral, brandTile: Color? = null) {
    val (bg, fg) = if (brandTile != null) (brandTile to Color.Unspecified) else tone.colors(MaxTheme.colors)
    // Simple list: icons are drawn directly, without bottom blocks; the width of the space remains unchanged, and the separators and text are still aligned.
    if (brandTile == null && LocalPlainList.current) {
        Box(Modifier.size(MaxSize.Tile), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(22.dp), tint = if (tone == TileTone.Neutral || tone == TileTone.Ok) MaxTheme.colors.ink else fg)
        }
        return
    }
    Box(Modifier.size(MaxSize.Tile).background(bg, MaxShapes.Tile), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(MaxSize.TileIcon), tint = fg)
    }
}

/** The dividing line between rows is drawn from [start] to the right; the first row of the group ([first]) is not drawn. */
private fun Modifier.topHairline(first: Boolean, start: Dp, color: Color): Modifier =
    if (first) this
    else drawBehind {
        val y = 0.25.dp.toPx()
        drawLine(color, Offset(start.toPx(), y), Offset(size.width, y), strokeWidth = 0.5.dp.toPx())
    }

/** Text starts here when there is an icon block: left margin 16 + icon block 30 + spacing 14. */
private val TextStartWithIcon = 60.dp
private val TextStartPlain = 16.dp

/**
 * List row: Optional icon block on the left, title and description in the middle, [trailing](value, pill, switch, arrow) on the right.
 * [detail] is the small text describing the next line (such as "last result"), and the color is determined by [detailColor].
 * When [first] is the first line of the group, no dividing line is drawn; when [onClick] is empty, the entire line cannot be clicked.
 */
@Composable
fun ListRow(
    icon: ImageVector?,
    title: String,
    subtitle: String? = null,
    first: Boolean = false,
    titleColor: Color = Color.Unspecified,
    tone: TileTone = TileTone.Neutral,
    brandTile: Color? = null,
    detail: String? = null,
    detailColor: Color = Color.Unspecified,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    /** The title can be up to a few lines, and any excess is omitted (use 1 for long titles in the list). */
    titleMaxLines: Int = Int.MAX_VALUE,
    /** Explanation of what this line is: In the simple list, the cards are received as footnotes, but elsewhere they are still displayed under the title. */
    note: String? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val c = MaxTheme.colors
    val noteInCard = rememberCardNote(title, note)
    val icon = if (brandTile != null) icon else rememberCardIcon(icon)
    val sub = listOfNotNull(subtitle?.takeIf { it.isNotEmpty() }, note?.takeIf { !noteInCard && it.isNotEmpty() }).joinToString("\n").ifEmpty { null }
    Row(
        modifier.fillMaxWidth()
            .topHairline(first, if (icon != null) TextStartWithIcon else TextStartPlain, c.hair)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = MaxSize.RowMin)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            IconTile(icon, tone, brandTile)
            Spacer(Modifier.width(RowGap))
        }
        Column(Modifier.weight(1f).padding(vertical = 11.dp)) {
            Text(title, style = MaxType.Body, color = titleColor.takeOrElse { c.ink },
                maxLines = titleMaxLines, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            if (!sub.isNullOrEmpty()) Text(sub, Modifier.padding(top = 2.dp), style = MaxType.Caption, color = c.ink3)
            if (!detail.isNullOrEmpty()) Text(detail, Modifier.padding(top = 2.dp), style = MaxType.Hint, color = detailColor.takeOrElse { c.ink3 })
        }
        // The end of the line occupies at most a little over half of the available width next to the title: no matter how long the value is, only the value is omitted, and the title is not crowded.
        Row(
            Modifier.trailingSlot(TrailingMaxFraction, RowGap),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(RowGap),
            content = trailing,
        )
    }
}

/** The spacing between icon blocks, titles, and end of lines in a row. */
private val RowGap = 14.dp

/** The end of the line ([ListRow] of trailing) is at most the proportion of the width outside the icon block. */
private const val TrailingMaxFraction = 0.52f

/**
 * The position of the end of the line: the width does not exceed the maximum width given by the parent layout [fraction](ignored when width is unbounded), and when there is content, leave [gap] in front,
 * When there is no content, the entire block does not take up space (as before, the title is arranged until the end of the line). One measurement, no subcombination required.
 */
private fun Modifier.trailingSlot(fraction: Float, gap: Dp) = layout { measurable, constraints ->
    val gapPx = gap.roundToPx()
    val c = if (constraints.hasBoundedWidth) {
        val max = ((constraints.maxWidth * fraction).roundToInt() - gapPx).coerceAtLeast(0)
        constraints.copy(minWidth = 0, maxWidth = max)
    } else constraints.copy(minWidth = 0)
    val p = measurable.measure(c)
    if (p.width == 0) layout(0, p.height) {}
    else layout(p.width + gapPx, p.height) { p.placeRelative(gapPx, 0) }
}

enum class ValueTone { Plain, Ok, Warn, Bad, Link }

/** The value at the end of the line. Omit it if it cannot be placed, and give the position to the switches and arrows at the end of the same row. */
@Composable
fun RowScope.RowValue(text: String, tone: ValueTone = ValueTone.Plain, modifier: Modifier = Modifier) {
    val c = MaxTheme.colors
    Text(
        text, modifier.weight(1f, fill = false), style = MaxType.Value,
        fontWeight = if (tone == ValueTone.Link) FontWeight.Medium else FontWeight.Normal,
        color = when (tone) {
            ValueTone.Plain -> c.ink3
            // "Normal" in the simple list is not colored, only the things you need to process are colored.
            ValueTone.Ok -> if (LocalPlainList.current) c.ink3 else c.ok
            ValueTone.Warn -> c.warn
            ValueTone.Bad -> c.bad
            ValueTone.Link -> c.accent
        },
        maxLines = 1,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
    )
}

/** The small arrow at the end of the line: Click to enter and there will be another page. */
@Composable
fun RowChevron() {
    DirectionalIcon(MaxIcons.Chevron, null, Modifier.size(MaxSize.SmallIcon), tint = MaxTheme.colors.ink3)
}

/** Single selection row: circle on the left, solid accent color when selected. The separator line starts at the text. */
@Composable
fun RadioRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    subtitle: String? = null,
    first: Boolean = false,
    enabled: Boolean = true,
    titleStyle: TextStyle = MaxType.Body,
    /** Additional content below the title (e.g. capability tag). */
    below: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
    /** Description of this item: In the simple list, it is only displayed under the card when selected, and is displayed under the title elsewhere. */
    note: String? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val c = MaxTheme.colors
    val noteInCard = rememberCardNote(title, note, selected)
    val sub = listOfNotNull(subtitle?.takeIf { it.isNotEmpty() }, note?.takeIf { !noteInCard && it.isNotEmpty() }).joinToString("\n").ifEmpty { null }
    Row(
        modifier.fillMaxWidth()
            .topHairline(first, 50.dp, c.hair)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioMark(selected, enabled)
        Column(Modifier.weight(1f).padding(vertical = 9.dp)) {
            Text(title, style = titleStyle, color = if (enabled) c.ink else c.ink3)
            if (!sub.isNullOrEmpty()) Text(sub, Modifier.padding(top = 2.dp), style = MaxType.Caption, color = c.ink3)
            if (below != null) Box(Modifier.padding(top = 4.dp)) { below() }
        }
        trailing()
    }
}

@Composable
private fun RadioMark(selected: Boolean, enabled: Boolean = true) {
    val c = MaxTheme.colors
    if (selected && enabled) {
        // Use the text color (the same as the black switch) in the simple list, and use the accent color elsewhere.
        val fill = if (LocalPlainList.current) c.ink else c.accent
        Box(Modifier.size(22.dp).background(fill, CircleShape), contentAlignment = Alignment.Center) {
            Box(Modifier.size(10.dp).background(if (LocalPlainList.current) c.surface else c.onAccent, CircleShape))
        }
    } else {
        Box(Modifier.size(22.dp).border(1.6.dp, c.hair, CircleShape))
    }
}

/**
 * Input row in the card: fixed-width title on the left, single-line input box on the right (displays [placeholder] when empty).
 * When [secret] is true, press the password to display; [trailing] is placed on the right side of the input box (for example, "display").
 * [onClear] When the input box is not empty and there are words in it, put a clear button to the right of the text (the same set of crosses as the search box).
 */
@Composable
fun InputRow(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    first: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text,
    secret: Boolean = false,
    labelWidth: Dp = 84.dp,
    modifier: Modifier = Modifier,
    onClear: (() -> Unit)? = null,
    clearDescription: String = "",
    clearModifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = MaxTheme.colors
    Row(
        Modifier.fillMaxWidth().topHairline(first, TextStartPlain, c.hair).keepsKeyboard()
            .heightIn(min = MaxSize.RowMin).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.width(labelWidth), style = MaxType.Body, color = c.ink)
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(placeholder, style = MaxType.Body, color = c.ink3, maxLines = 1)
            BasicTextField(
                value, onChange, modifier.fillMaxWidth(), singleLine = true,
                textStyle = MaxType.Body.copy(color = c.ink, textDirection = androidx.compose.ui.text.style.TextDirection.Content),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
                visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            )
        }
        if (onClear != null && value.isNotEmpty()) {
            FieldClearButton(clearDescription, onClear, clearModifier.padding(start = 4.dp))
        }
        if (trailing != null) Box(Modifier.padding(start = 8.dp)) { trailing() }
    }
}

/**
 * The selection rows in the card are arranged in a column with [InputRow]: a title of the same width on the left, the currently selected values are arranged starting from the position of the text in the input box, and a small arrow at the end of the row;
 * Click to pop up the selection by the caller. Use it when there are both input rows and selection rows in the same card, and the contents of the two rows will be aligned up and down.
 */
@Composable
fun PickRow(
    label: String,
    value: String,
    onClick: () -> Unit,
    first: Boolean = false,
    labelWidth: Dp = 84.dp,
    modifier: Modifier = Modifier,
) {
    val c = MaxTheme.colors
    Row(
        modifier.fillMaxWidth().topHairline(first, TextStartPlain, c.hair)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = MaxSize.RowMin).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.width(labelWidth), style = MaxType.Body, color = c.ink)
        Text(
            value, Modifier.weight(1f), style = MaxType.Body, color = c.ink,
            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
        RowChevron()
    }
}

/** The cross at the end of the input box: click to clear it. The same size and color as the clear button of the search box, and is only released by the caller when there is content. */
@Composable
fun FieldClearButton(description: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.size(30.dp).clip(CircleShape)
            .clickable(role = Role.Button, onClickLabel = description) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(MaxIcons.Close, description, Modifier.size(14.dp), tint = MaxTheme.colors.ink3)
    }
}

/** The dividing line between the self-typed blocks in the card is drawn from [start] to the right. */
@Composable
fun Hairline(start: Dp = TextStartWithIcon) {
    Box(Modifier.fillMaxWidth().padding(start = start).height(0.5.dp).background(MaxTheme.colors.hair))
}
