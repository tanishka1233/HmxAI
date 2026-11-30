package com.hmx.assistant.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hmx.assistant.ui.theme.MaxMotion
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxShapes
import com.hmx.assistant.ui.theme.MaxSize
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType
import com.hmx.assistant.ui.theme.MaxRadius
import androidx.compose.runtime.getValue

// ---------- Switch ----------

/**
 * Switch: 44×26, emphasizes blue when turned on. The animation is decelerated by 200ms, and it will go directly to the position when the system turns off the animation.
 * [onCheckedChange] is only displayed when it is empty (used when the entire line is clickable).
 */
@Composable
fun MaxSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val c = MaxTheme.colors
    val reduce = MaxTheme.reduceMotion
    val position by animateFloatAsState(if (checked) 1f else 0f, MaxMotion.switch(reduce), label = "switch")
    // In the simple list, it opens in black (the reverse is true in dark colors: light base, dark round buttons), no accent color required
    val plain = LocalPlainList.current
    val on = if (plain) c.ink else c.accent
    val track by animateColorAsState(if (checked) on else c.greySoft, MaxMotion.switch(reduce), label = "switch-track")
    val thumb = if (plain && c.isDark && checked) c.surface else c.thumb
    val ring = c.floatShadow.copy(alpha = 0.12f)
    Box(
        modifier
            .then(
                if (onCheckedChange != null) Modifier.minimumInteractiveComponentSize()
                    .toggleable(checked, enabled = enabled, role = Role.Switch, interactionSource = null, indication = null, onValueChange = onCheckedChange)
                else Modifier,
            )
            .size(44.dp, 26.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .drawBehind {
                drawRoundRect(track, cornerRadius = CornerRadius(size.height / 2))
                val r = 11.dp.toPx()
                val inset = 2.dp.toPx()
                val cx = inset + r + (size.width - 2 * (inset + r)) * position
                val center = Offset(cx, size.height / 2)
                drawCircle(ring, r + 0.6.dp.toPx(), center.copy(y = center.y + 0.5.dp.toPx()))
                drawCircle(thumb, r, center)
            },
    )
}

// ---------- Capsules ----------

enum class PillTone { Ok, Warn, Neutral, Accent }

/** Status capsule: available, needed, deactivated; the accent color indicates "in use" (for example, which purpose the model is working for). */
@Composable
fun StatusPill(text: String, tone: PillTone = PillTone.Neutral, modifier: Modifier = Modifier) {
    val c = MaxTheme.colors
    // Simple list: Status is written in gray, only those you need to deal with are in orange
    if (LocalPlainList.current) {
        Text(text, modifier, style = MaxType.Value, color = if (tone == PillTone.Warn) c.warn else c.ink3, maxLines = 1)
        return
    }
    val (bg, fg) = when (tone) {
        PillTone.Ok -> c.okSoft to c.ok
        PillTone.Warn -> c.warnSoft to c.warn
        PillTone.Accent -> c.accentSoft to c.accent
        PillTone.Neutral -> c.greySoft to c.ink2
    }
    Text(
        text, modifier.background(bg, MaxShapes.Pill).padding(horizontal = 9.dp, vertical = 3.dp),
        style = PillText, color = fg, maxLines = 1,
    )
}

private val PillText = MaxType.Hint.copy(fontWeight = FontWeight.SemiBold)

// ---------- Button ----------

/** Primary button (emphasis on solid blue background), light secondary button (blue text on white background), light fill button, and text button. */
enum class ButtonKind { Primary, Secondary, Tonal, Text }

/** Large: 52 at the bottom of the page; Medium: 42 side by side in the card; Small: 32 capsules in the row. */
enum class ButtonSize(val height: Dp, val shape: RoundedCornerShape, val text: TextStyle, val padding: Dp) {
    Large(MaxSize.Button, MaxShapes.Button, MaxType.BodyStrong, 20.dp),
    Medium(42.dp, MaxShapes.Chip, MaxType.Body.copy(fontWeight = FontWeight.SemiBold), 14.dp),
    Small(32.dp, MaxShapes.Card, MaxType.Caption.copy(fontWeight = FontWeight.SemiBold), 14.dp),
}

/** button. The width is determined by [modifier] (fill, divide by weight, or wrap text). */
@Composable
fun MaxButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.Primary,
    size: ButtonSize = ButtonSize.Large,
    enabled: Boolean = true,
    maxLines: Int = 1,
) {
    val c = MaxTheme.colors
    val shape = size.shape
    val (bg, fg) = when (kind) {
        ButtonKind.Primary -> c.accent to c.onAccent
        ButtonKind.Secondary -> c.surface to c.accent
        ButtonKind.Tonal -> c.fill to c.ink
        ButtonKind.Text -> Color.Transparent to c.accent
    }
    Box(
        modifier
            .then(if (kind == ButtonKind.Secondary) Modifier.cardSurface(c, shape) else Modifier.background(bg, shape))
            .clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else 0.45f)
            .then(
                if (maxLines == 1) Modifier.height(size.height).padding(horizontal = size.padding)
                else Modifier.heightIn(min = size.height).padding(horizontal = size.padding, vertical = 4.dp),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = size.text, color = fg, textAlign = TextAlign.Center, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    }
}

// ---------- Segmented Control ----------

/** Segmented control: shallow filled bottom, selected section is white floated. [tags] is the test label for each segment. */
@Composable
fun SegmentedControl(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    tags: List<String>? = null,
) {
    val c = MaxTheme.colors
    Row(modifier.fillMaxWidth().background(c.fill, SegmentOuter).padding(2.dp)) {
        options.forEachIndexed { i, label ->
            val on = i == selected
            Box(
                Modifier.weight(1f).height(32.dp)
                    .then(
                        if (on) Modifier.shadow(1.dp, SegmentInner, clip = false, ambientColor = c.cardShadow, spotColor = c.cardShadow)
                            .background(c.surface, SegmentInner)
                        else Modifier,
                    )
                    .clip(SegmentInner)
                    .selectable(on, role = Role.Tab) { onSelect(i) }
                    .padding(horizontal = 4.dp)
                    .then(if (tags != null) Modifier.testTag(tags[i]) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = SegmentText, color = if (on) c.ink else c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private val SegmentOuter = MaxShapes.Tile
private val SegmentInner = MaxShapes.Tile
private val SegmentText = MaxType.Caption.copy(fontWeight = FontWeight.Medium)

/** Mirrors horizontal navigation symbols in RTL while leaving non-directional artwork unchanged. */
@Composable
fun DirectionalIcon(icon: ImageVector, contentDescription: String?, modifier: Modifier = Modifier, tint: Color) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val mirror = rtl && (icon == MaxIcons.Back || icon == MaxIcons.Forward || icon == MaxIcons.Chevron)
    Icon(icon, contentDescription, modifier.graphicsLayer { if (mirror) scaleX = -1f }, tint = tint)
}

// ---------- Top bar ----------

/**
 * Round icon button on top bar, 40dp. [glass] When true, is a white glass circle floating on the content.
 * When [badge] is true, there is an accent color dot in the upper right corner (something else is going on); when [enabled] is false, it becomes faded and cannot be clicked.
 */
@Composable
fun BarIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    glass: Boolean = false,
    enabled: Boolean = true,
    badge: Boolean = false,
) {
    val c = MaxTheme.colors
    Box(
        Modifier.size(MaxSize.IconButton)
            .then(if (glass) Modifier.floatShadow(c, CircleShape).background(c.surface, CircleShape) else Modifier)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClickLabel = label, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        DirectionalIcon(icon, label, Modifier.size(MaxSize.Icon).alpha(if (enabled) 1f else 0.35f), tint = c.ink)
        if (badge) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 7.dp).size(8.dp)
                    .background(c.bg, CircleShape).padding(1.dp).background(c.accent, CircleShape),
            )
        }
    }
}

/**
 * Top column: 56 meters high, with an icon button on the left and right, the title in the center, and a line of subtitles.
 * The background color defaults to the page background color, and the text will not show through when the content is scrolled under it.
 */
@Composable
fun TopBar(
    title: String,
    left: ImageVector? = null,
    onLeft: () -> Unit = {},
    leftLabel: String = "",
    /** The small dot on the left button, see [BarIconButton]. */
    leftBadge: Boolean = false,
    right: (@Composable RowScope.() -> Unit)? = null,
    subtitle: String? = null,
    subtitleColor: Color = Color.Unspecified,
    background: Color = MaxTheme.colors.bg,
    titleModifier: Modifier = Modifier,
) {
    val c = MaxTheme.colors
    Box(Modifier.fillMaxWidth().pageBackground(background).windowInsetsPadding(WindowInsets.statusBars)) {
        Row(
            Modifier.fillMaxWidth().height(MaxSize.TopBar).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (left != null) BarIconButton(left, leftLabel, onLeft, badge = leftBadge) else Spacer(Modifier.size(MaxSize.IconButton))
            Column(Modifier.weight(1f).padding(horizontal = 4.dp).then(titleModifier), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                Text(title, style = MaxType.Title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!subtitle.isNullOrEmpty()) {
                    Text(
                        subtitle, style = MaxType.Hint, fontWeight = FontWeight.Medium,
                        color = if (subtitleColor == Color.Unspecified) c.ink3 else subtitleColor, maxLines = 1,
                    )
                }
            }
            if (right != null) Row(verticalAlignment = Alignment.CenterVertically, content = right)
            else Spacer(Modifier.size(MaxSize.IconButton))
        }
    }
}

// ---------- Select Capsule ----------

/** Optional capsules (service provider, interface type): 34 height, white card base; dark solid base, inverted text when selected. [small] is the inline trumpet. */
@Composable
fun SelectChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    small: Boolean = false,
    enabled: Boolean = true,
) {
    val c = MaxTheme.colors
    val shape = if (small) SmallChipShape else MaxShapes.Pill
    Box(
        modifier
            .then(
                when {
                    selected && !enabled -> Modifier.background(c.ink.copy(alpha = 0.38f), shape)
                    selected -> Modifier.background(c.ink, shape)
                    small -> Modifier.background(c.fill, shape)
                    else -> Modifier.cardSurface(c, shape)
                },
            )
            .clip(shape)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .height(if (small) 28.dp else 34.dp)
            .padding(horizontal = if (small) 10.dp else 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, style = if (small) SmallChipText else ChipText, maxLines = 1, softWrap = false,
            color = when {
                selected -> c.bg
                !enabled -> c.ink.copy(alpha = 0.38f)
                else -> c.ink
            },
        )
    }
}

private val SmallChipShape = MaxShapes.Tile
private val ChipText = MaxType.Body.copy(fontWeight = FontWeight.Medium)
private val SmallChipText = MaxType.Hint.copy(fontWeight = FontWeight.Medium)

// ---------- Small label ----------

enum class TagTone { Neutral, Accent }

/** Capability small labels (tool calling, picture viewing, 64K): 11 / 600, rounded corners 7. */
@Composable
fun CapabilityTag(text: String, tone: TagTone = TagTone.Neutral) {
    val c = MaxTheme.colors
    val (bg, fg) = if (tone == TagTone.Accent) c.accentSoft to c.accent else c.greySoft to c.ink2
    Text(text, Modifier.background(bg, TagShape).padding(horizontal = 7.dp, vertical = 2.dp), style = TagText, color = fg, maxLines = 1)
}

private val TagShape = MaxShapes.Tile
private val TagText = MaxType.Micro.copy(fontWeight = FontWeight.SemiBold)

// ----------Page break ----------

/** Pagination points at the bottom of the onboarding process: The current step is an 18-wide short strip of accent color, and the rest are 6 gray dots. */
@Composable
fun ProgressDots(count: Int, current: Int, modifier: Modifier = Modifier) {
    val c = MaxTheme.colors
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
        repeat(count) { i ->
            Box(Modifier.size(if (i == current) 18.dp else 6.dp, 6.dp).background(if (i == current) c.accent else c.hair, CircleShape))
        }
    }
}
