package com.hmx.assistant.settings.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import com.hmx.assistant.ui.components.MaxTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.hmx.assistant.R
import com.hmx.assistant.core.model.TokenEstimate
import com.hmx.assistant.core.prompt.PersonaPrompt
import com.hmx.assistant.core.prompt.PersonaStyle
import com.hmx.assistant.settings.Persona
import com.hmx.assistant.settings.PersonaStore
import com.hmx.assistant.settings.assistant
import com.hmx.assistant.settings.changesNothing
import com.hmx.assistant.ui.components.ButtonSize
import com.hmx.assistant.ui.components.ActionSheet
import com.hmx.assistant.ui.components.FooterNote
import com.hmx.assistant.ui.components.GroupCard
import com.hmx.assistant.ui.components.GroupLabel
import com.hmx.assistant.ui.components.InputRow
import com.hmx.assistant.ui.components.ListRow
import com.hmx.assistant.ui.components.MaxButton
import com.hmx.assistant.ui.components.MaxDialog
import com.hmx.assistant.ui.components.PageScaffold
import com.hmx.assistant.ui.components.PillTone
import com.hmx.assistant.ui.components.RadioRow
import com.hmx.assistant.ui.components.RowChevron
import com.hmx.assistant.ui.components.RowValue
import com.hmx.assistant.ui.components.SheetAction
import com.hmx.assistant.ui.components.StatusPill
import com.hmx.assistant.ui.components.keepsKeyboard
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType
import com.hmx.assistant.settings.ui.models.pick

/**
 * Settings › Personality. Open it the same way you are using it now: make any changes on the page, click "Save" at the bottom before writing, and it will take effect for all conversations starting from the next message;
 * If you leave if you have any saved changes, I will ask first. If it is not in use yet, the page will display as default. Only when you save it for the first time will you create a set (named "My Style") and set it as in use.
 * Multiple sets of personalities are stored in the "Management Personality" at the bottom of the page. People who only use one set do not need to go in.
 */
@Composable
fun PersonaScreen(store: PersonaStore, onBack: () -> Unit) {
    var managing by rememberSaveable { mutableStateOf(false) }
    if (managing) {
        // The system return key is the same as the return key in the upper left corner: return to the personality page without exiting directly.
        BackHandler { managing = false }
        ManagePersonas(store, onBack = { managing = false })
    } else {
        PersonaPage(store, onBack, onManage = { managing = true })
    }
}

@Composable
private fun PersonaPage(store: PersonaStore, onBack: () -> Unit, onManage: () -> Unit) {
    val c = MaxTheme.colors
    val personas by store.personas.collectAsState()
    val activeId by store.activeId.collectAsState()
    val active = personas.firstOrNull { it.id == activeId }
    val savedStyle = active?.style ?: PersonaStyle.DEFAULT
    val savedPrompt = active?.prompt.orEmpty()
    val savedNickname = active?.nickname.orEmpty()
    val context = LocalContext.current
    val myStyle = stringResource(R.string.persona_my_style)
    val saveFailed = stringResource(R.string.persona_save_failed)

    // The changes on this page are drafts. Click "Save" before writing. If the set you are using changes or is modified elsewhere, the draft will be retrieved again.
    var style by remember(active?.id, active?.revision) { mutableStateOf(savedStyle) }
    var prompt by remember(active?.id, active?.revision) { mutableStateOf(savedPrompt) }
    var nickname by remember(active?.id, active?.revision) { mutableStateOf(savedNickname) }
    var picking by rememberSaveable { mutableStateOf<String?>(null) }
    // When there are changes that have not been saved, leave (return, go to manage personality) and ask first; remember where to go after asking.
    var leaving by remember { mutableStateOf<(() -> Unit)?>(null) }

    val dirty = style != savedStyle || prompt.trim() != savedPrompt || nickname.trim() != savedNickname
    val tooLong = prompt.length > PersonaPrompt.MAX_PROMPT_CHARS
    val nicknameOk = PersonaPrompt.nicknameAccepted(nickname)
    fun leave(go: () -> Unit) { if (dirty) leaving = go else go() }
    BackHandler(enabled = dirty) { leaving = onBack }

    PageScaffold(stringResource(R.string.persona_title), onBack = { leave(onBack) }) {
        // If you have saved more than one set, please indicate which set you are changing on this page.
        if (active != null && personas.size > 1) FooterNote(stringResource(R.string.persona_editing, active.name))

        // Title: MAX's self-identification, if left blank, it will be MAX; only the characters that should be in the name will be accepted, and other characters will be prompted on the spot and will not be deleted quietly.
        GroupCard {
            InputRow(
                stringResource(R.string.persona_nickname), nickname, { nickname = it.replace('\n', ' ') },
                placeholder = PersonaPrompt.DEFAULT_NICKNAME, first = true, modifier = Modifier.testTag("persona-nickname"),
            )
        }
        if (nicknameOk) FooterNote(stringResource(R.string.persona_nickname_about))
        else FooterNote(stringResource(R.string.persona_nickname_invalid, PersonaPrompt.MAX_NICKNAME), color = c.bad)

        GroupLabel(stringResource(R.string.persona_style_base))
        GroupCard {
            PersonaStyle.Base.entries.forEachIndexed { i, base ->
                RadioRow(
                    title = stringResource(baseLabel(base)), selected = style.base == base,
                    onClick = { style = style.copy(base = base) },
                    note = stringResource(baseAbout(base)), first = i == 0,
                )
            }
        }

        GroupCard {
            levelOptions(style).forEachIndexed { i, o ->
                ListRow(
                    null, stringResource(o.title), first = i == 0,
                    onClick = { picking = o.tag }, modifier = Modifier.testTag("persona-opt-${o.tag}"),
                ) {
                    RowValue(stringResource(o.choices[o.selected]))
                    RowChevron()
                }
            }
            if (!style.isDefault) {
                ListRow(
                    null, stringResource(R.string.persona_style_reset),
                    onClick = { style = PersonaStyle.DEFAULT }, modifier = Modifier.testTag("persona-style-reset"),
                )
            }
        }

        GroupLabel(stringResource(R.string.persona_prompt))
        // The card itself is the shape of the input box: inside is the input area without strokes (the same as the input row in the card), and there is no longer a layer of right-angled boxes.
        GroupCard {
            Box(Modifier.fillMaxWidth().heightIn(min = 132.dp).padding(horizontal = 16.dp, vertical = 14.dp)) {
                if (prompt.isEmpty()) Text(stringResource(R.string.persona_prompt_hint), style = MaxType.Body, color = c.ink3)
                BasicTextField(
                    prompt, { prompt = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 104.dp).keepsKeyboard().testTag("persona-prompt"),
                    textStyle = MaxType.Body.copy(color = c.ink, textDirection = TextDirection.Content),
                    cursorBrush = SolidColor(c.accent),
                )
            }
        }
        // The word count and upper limit reminders are placed under the card, just like the small print in the footer elsewhere.
        if (tooLong) FooterNote(stringResource(R.string.persona_prompt_too_long, PersonaPrompt.MAX_PROMPT_CHARS), color = c.bad)
        else FooterNote(stringResource(R.string.persona_counter, prompt.length, TokenEstimate.of(prompt)))
        FooterNote(stringResource(R.string.persona_empty_sub))
        FooterNote(stringResource(R.string.persona_applies_note))

        // It has not been changed, or the command is too long and cannot be clicked; if the save is successful, return to the previous page.
        MaxButton(
            stringResource(R.string.save),
            {
                val saved = store.editActive(myStyle) { it.copy(style = style, prompt = prompt.trim(), nickname = nickname.trim()) }
                if (saved.isSuccess) onBack() else Toast.makeText(context, saveFailed, Toast.LENGTH_SHORT).show()
            },
            size = ButtonSize.Medium, enabled = dirty && !tooLong && nicknameOk,
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 12.dp).testTag("persona-save"),
        )

        GroupCard {
            ListRow(
                null, stringResource(R.string.persona_manage), first = true,
                onClick = { leave(onManage) }, modifier = Modifier.testTag("persona-manage"),
            ) { RowChevron() }
        }
    }

    levelOptions(style).firstOrNull { it.tag == picking }?.let { open ->
        MaxDialog(
            onDismissRequest = { picking = null },
            title = { Text(stringResource(open.title)) },
            text = {
                Column {
                    open.about?.let { Text(stringResource(it), Modifier.padding(bottom = 8.dp)) }
                    open.choices.forEachIndexed { i, label ->
                        RadioRow(
                            title = stringResource(label), selected = i == open.selected,
                            onClick = { style = open.pick(style, i); picking = null }, first = i == 0,
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picking = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    leaving?.let { go ->
        MaxDialog(
            onDismissRequest = { leaving = null },
            title = { Text(stringResource(R.string.persona_discard_title)) },
            text = { Text(stringResource(R.string.persona_discard_body)) },
            confirmButton = {
                TextButton({ leaving = null; go() }, Modifier.testTag("persona-discard")) {
                    Text(stringResource(R.string.teach_discard), color = c.bad)
                }
            },
            dismissButton = { TextButton({ leaving = null }) { Text(stringResource(R.string.persona_keep_editing)) } },
        )
    }
}

/** What does the naming dialog box do: create a new set, or rename an existing set. */
private sealed interface Naming {
    data object New : Naming
    data class Rename(val persona: Persona) : Naming
}

/**
 * Manage personality: For each saved set, click on a line to pop up the operation panel (use this set, rename, make a copy, delete), and the set you are using will have "In Use".
 * To change the content, you must first select it, and then go back to the personality page to adjust it; here we just focus on "which sets are there and which one to use."
 */
@Composable
private fun ManagePersonas(store: PersonaStore, onBack: () -> Unit) {
    val personas by store.personas.collectAsState()
    val activeId by store.activeId.collectAsState()
    val active = personas.firstOrNull { it.id == activeId }
    val context = LocalContext.current
    val saveFailed = stringResource(R.string.persona_save_failed)
    // The writing method and position of "copy" in each language are different: first use placeholders to get the format, and then put the name in when copying
    val copyName = stringResource(R.string.persona_copy_name, NAME_SLOT)
    var acting by remember { mutableStateOf<Persona?>(null) }
    var deleting by remember { mutableStateOf<Persona?>(null) }
    var naming by remember { mutableStateOf<Naming?>(null) }
    var preview by rememberSaveable { mutableStateOf(false) }
    val full = personas.size >= PersonaStore.MAX_PERSONAS

    fun done(result: Result<*>) {
        if (result.isFailure) Toast.makeText(context, saveFailed, Toast.LENGTH_SHORT).show()
    }

    PageScaffold(stringResource(R.string.persona_manage), onBack) {
        GroupCard {
            if (personas.isEmpty()) {
                ListRow(MaxIcons.Spark, stringResource(R.string.persona_empty), subtitle = stringResource(R.string.persona_empty_sub), first = true)
            }
            personas.forEachIndexed { i, p ->
                ListRow(
                    null, p.name, subtitle = summary(p).takeIf { it.isNotEmpty() }, first = i == 0,
                    onClick = { acting = p }, modifier = Modifier.testTag("persona-row"),
                ) { if (p.id == activeId) StatusPill(stringResource(R.string.persona_in_use), PillTone.Accent) }
            }
            if (!full) {
                ListRow(
                    MaxIcons.Plus, stringResource(R.string.persona_new), first = false,
                    onClick = { naming = Naming.New }, modifier = Modifier.testTag("persona-new"),
                )
            }
        }
        if (full) FooterNote(stringResource(R.string.persona_limit, PersonaStore.MAX_PERSONAS))
        FooterNote(stringResource(R.string.persona_manage_note))

        // Only when the set you are using actually spells out the prompt word will there be "Preview the complete prompt word"; click to expand, then click to collapse
        val layer = active?.let { PersonaPrompt.layer(it.name, it.prompt, it.style, it.assistant) }
        if (layer != null) {
            GroupCard {
                ListRow(
                    null, stringResource(R.string.persona_preview), first = true,
                    onClick = { preview = !preview }, modifier = Modifier.testTag("persona-preview"),
                ) { RowChevron() }
                if (preview) {
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
                        Text(stringResource(R.string.persona_preview_note), style = MaxType.Hint, color = MaxTheme.colors.ink3)
                        Text(previewText(layer, PersonaPrompt.content(active.prompt, active.style)), Modifier.padding(top = 8.dp), style = MaxType.Caption)
                    }
                }
            }
        }
    }

    acting?.let { p ->
        ActionSheet(
            p.name,
            listOfNotNull(
                if (p.id != activeId) SheetAction(stringResource(R.string.persona_use)) { store.setActive(p.id) } else null,
                SheetAction(stringResource(R.string.drawer_rename)) { naming = Naming.Rename(p) },
                if (!full) SheetAction(stringResource(R.string.persona_copy)) {
                    done(store.duplicate(p.id) { name -> copyName.replace(NAME_SLOT, name) })
                } else null,
                // Confirm before deleting: delete the one you are using, MAX and return to the default way of speaking.
                SheetAction(stringResource(R.string.confirm_delete), destructive = true) { deleting = p },
            ),
            onDismiss = { acting = null },
        )
    }

    naming?.let { n ->
        NameDialog(
            initial = (n as? Naming.Rename)?.persona?.name.orEmpty(),
            note = if (n is Naming.New) stringResource(R.string.persona_new_note) else null,
            title = stringResource(if (n is Naming.New) R.string.persona_new else R.string.drawer_rename),
            onSave = { name ->
                when (n) {
                    // The newly created set is used directly. Go back to the personality page to adjust it.
                    is Naming.New -> store.create(name).also(::done).onSuccess { onBack() }
                    is Naming.Rename -> done(store.rename(n.persona.id, name))
                }
                naming = null
            },
            onDismiss = { naming = null },
        )
    }

    deleting?.let { p ->
        MaxDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.persona_delete_title, p.name)) },
            text = { Text(stringResource(R.string.persona_delete_body)) },
            confirmButton = {
                TextButton({ store.delete(p.id); deleting = null }, Modifier.testTag("persona-delete-confirm")) {
                    Text(stringResource(R.string.confirm_delete), color = MaxTheme.colors.bad)
                }
            },
            dismissButton = { TextButton({ deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** Name: Single-line input box, if empty or too long, explain the reason and disable saving. */
@Composable
private fun NameDialog(initial: String, note: String?, title: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial) }
    var touched by remember { mutableStateOf(false) }
    val trimmed = name.trim()
    val problem = when {
        trimmed.isEmpty() -> stringResource(R.string.persona_name_required)
        trimmed.length > PersonaPrompt.MAX_NAME -> stringResource(R.string.persona_name_too_long)
        else -> null
    }
    MaxDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                note?.let { Text(it, style = MaxType.Hint, color = MaxTheme.colors.ink3) }
                MaxTextField(
                    name, { name = it; touched = true }, singleLine = true,
                    label = { Text(stringResource(R.string.persona_name)) },
                    isError = touched && problem != null,
                    supportingText = if (touched && problem != null) ({ Text(problem) }) else null,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("persona-name"),
                )
            }
        },
        confirmButton = {
            TextButton({ onSave(trimmed) }, enabled = problem == null, modifier = Modifier.testTag("persona-name-save")) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * Preview of the complete prompt words: fixed rules are in gray, and the content of this set of personalities ([own]: sentence options and instructions written by the user) are in text color,
 * You can tell at a glance what can be changed. When [own] is not found in [layer] (it should not happen), the entire section is grayed out.
 */
@Composable
private fun previewText(layer: String, own: String): AnnotatedString {
    val fixed = SpanStyle(color = MaxTheme.colors.ink3)
    val mine = SpanStyle(color = MaxTheme.colors.ink)
    val at = if (own.isEmpty()) -1 else layer.lastIndexOf(own)
    return buildAnnotatedString {
        if (at < 0) {
            withStyle(fixed) { append(layer) }
        } else {
            withStyle(fixed) { append(reflow(layer.substring(0, at))) }
            withStyle(mine) { append(own) }
            withStyle(fixed) { append(layer.substring(at + own.length)) }
        }
    }
}

/**
 * The fixed rule in the prompt word file is to fold the lines according to the fixed column width. When displayed on the mobile phone as it is, each line is broken into half a sentence. When previewing, convert line breaks within the paragraph into spaces.
 * Let the text fold according to the width of the screen; blank lines between paragraphs and single-line labels such as `<persona …>` do not move.
 */
private fun reflow(fixed: String): String = fixed.split("\n\n").joinToString("\n\n") { para ->
    if (para.trimStart().startsWith("<")) para else para.replace("\n", " ")
}

/** The line of small words below a set of personalities in the list: Use it if there is a brief description (it may be imported), otherwise put together several items that are not the default. */
@Composable
private fun summary(p: Persona): String {
    if (p.description.isNotBlank()) return oneLine(p.description)
    val parts = mutableListOf<String>()
    if (p.assistant != PersonaPrompt.DEFAULT_NICKNAME) parts += stringResource(R.string.persona_nickname) + " " + p.assistant
    if (p.style.base != PersonaStyle.Base.Default) parts += stringResource(baseLabel(p.style.base))
    levelOptions(p.style).filter { it.selected != DEFAULT_LEVEL }.forEach { o ->
        parts += stringResource(o.title) + " " + stringResource(o.choices[o.selected])
    }
    if (p.prompt.isNotBlank()) parts += stringResource(R.string.persona_prompt)
    return oneLine(parts.joinToString(" · "))
}

/** Set the value at the end of the "Personality" line on the home page: Default / The name of which set is used when multiple sets are saved / The name of the basic style / Adjusted. */
@Composable
internal fun personaSummaryValue(store: PersonaStore): String {
    val personas by store.personas.collectAsState()
    val activeId by store.activeId.collectAsState()
    val active = personas.firstOrNull { it.id == activeId }
    return when {
        active == null || active.changesNothing -> stringResource(R.string.persona_default)
        personas.size > 1 -> clip(active.name, 6)
        active.style.base != PersonaStyle.Base.Default -> stringResource(baseLabel(active.style.base))
        else -> stringResource(R.string.persona_adjusted)
    }
}

/** What a three-level option looks like on the interface: title, (optional) a description, the name of the three-level option, which level is currently selected, and [PersonaStyle] after selecting the i level. */
private class StyleOption(
    val tag: String,
    val title: Int,
    val about: Int?,
    val choices: List<Int>,
    val selected: Int,
    val pick: (PersonaStyle, Int) -> PersonaStyle,
)

/** Among the three levels, "Default" ranks in the middle. */
private const val DEFAULT_LEVEL = 1

/** The character that occupies the name position when taking the "copy" format; it will not be included in the name (control characters cannot be stored). */
private const val NAME_SLOT = "\u0001"

/** Three three-level options: emoticons, answer length, and progress instructions, placed in one card. */
private fun levelOptions(style: PersonaStyle): List<StyleOption> {
    val levels = PersonaStyle.Level.entries
    val scale = listOf(R.string.persona_level_less, R.string.persona_level_default, R.string.persona_level_more)
    fun level(
        tag: String, title: Int, about: Int?, value: PersonaStyle.Level, labels: List<Int> = scale,
        set: (PersonaStyle, PersonaStyle.Level) -> PersonaStyle,
    ) = StyleOption(tag, title, about, labels, levels.indexOf(value)) { s, i -> set(s, levels[i]) }
    return listOf(
        level("emoji", R.string.persona_opt_emoji, null, style.emoji) { s, v -> s.copy(emoji = v) },
        level(
            "length", R.string.persona_opt_length, R.string.persona_opt_length_about, style.length,
            listOf(R.string.persona_length_less, R.string.persona_level_default, R.string.persona_length_more),
        ) { s, v -> s.copy(length = v) },
        level(
            "progress", R.string.persona_opt_progress, R.string.persona_opt_progress_about, style.progress,
            listOf(R.string.persona_progress_less, R.string.persona_level_default, R.string.persona_progress_more),
        ) { s, v -> s.copy(progress = v) },
    )
}

private fun baseLabel(base: PersonaStyle.Base): Int = when (base) {
    PersonaStyle.Base.Default -> R.string.persona_level_default
    PersonaStyle.Base.Crisp -> R.string.persona_base_crisp
    PersonaStyle.Base.Warm -> R.string.persona_base_warm
    PersonaStyle.Base.Playful -> R.string.persona_base_playful
}

/** The sentence below each item of the basic style is written according to the sentence actually received by the model in style.md. */
private fun baseAbout(base: PersonaStyle.Base): Int = when (base) {
    PersonaStyle.Base.Default -> R.string.persona_default_sub
    PersonaStyle.Base.Crisp -> R.string.persona_base_crisp_sub
    PersonaStyle.Base.Warm -> R.string.persona_base_warm_sub
    PersonaStyle.Base.Playful -> R.string.persona_base_playful_sub
}

/** Only one line is exposed in the list: press it into one line. If it is too long, truncate it and add an ellipsis to prevent a long command from stretching the entire page. */
private fun oneLine(text: String): String = clip(text.replace(Regex("\\s+"), " ").trim(), 60)

/** Cut off [max] characters according to the code point, and add ellipses after cutting (do not split an expression in half). */
private fun clip(text: String, max: Int): String {
    if (text.codePointCount(0, text.length) <= max) return text
    return text.substring(0, text.offsetByCodePoints(0, max)) + "…"
}
