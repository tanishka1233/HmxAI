# Personality (nameable custom directive)

Personality is a layer of custom prompt words that can be named and reused: a set of options selected on the interface, plus a command written by yourself. Choose one in settings and it will take effect for all conversations. It only changes how MAX talks (tone, length, phrasing, formatting, how progress instructions are written), not what MAX can do. Memory answers "what you know" and personality answers "how you do things".

> Status: v1 (#292) has been merged and is enabled by default in distributions. Capability tightening, import/export, and model group binding will be done in subsequent versions, see the end of the article.

## Prompt word position

Personality is spelled after identity, principles, and general rules, and before each ability description:

```
system/identity.md
system/principles.md
capabilities/general.md
prompts/persona/layer.md（固定头尾 + 用户正文）
capabilities/groups.md、channels.md、phone.md、web.md、sandbox.md …（按本任务展开的能力）
```

- `TaskRun` fights once at the beginning, and the task remains unchanged; the main AgentLoop and the sub AgentLoop use the same copy.
- Conditional checks in scheduled tasks (`conditionCheck`, internal read-only checks that require only outputting JSON do not inherit personality.
- 运行记录用 `RunEvent.State("persona", "名字 · vN")` 记这一轮用了谁；`PromptVersion` 自动覆盖提示词变化。
- When there is no character `SystemPrompt.withPersona(base, null) == base`, the existing prompt word remains unchanged byte by byte.

## Options

`PersonaStyle` (`core/src/main/kotlin/com/hmx/assistant/core/prompt/PersonaStyle.kt`) is the selected part of the interface:

- Basic style and tone: Default / capable / friendly / lively (save as `default`, `crisp`, `warm`, `playful`).
- Three three-level options: emoticons, answer length, and progress description (when saving, always write `less`, `default`, `more`.

There are intentionally few options: a basic style sets the tone, three options take care of the three things most frequently asked to change, and the rest are written into the instructions. The "professional" style and the three options of friendliness, enthusiasm, title and list that were tried earlier have been removed; if they are still in the file, read it by default.

Each non-default value corresponds to a fixed sentence of text in `core/src/main/resources/prompts/persona/style.md` (the key is "option.value", the format is the same as the feedback file), and is spelled in the personality block in a fixed order, before the instructions written by the user, one line at a time; there is a blank line in the middle before the instructions. When the options are all defaulted, no sentence is added, and only the personality of the command is spelled out byte by byte the same as before the option was added; when the options are all defaulted and the command is empty, there is no such layer.

The options only fall within the scope of personality modification allowed by the fixed head. "Ask me less" and "Skip verification" belong to authorization and evidence rules and are not options. The lightweight model and the main model use the same system prompt word, and the options are effective for both.

See [persona-writing.md](../persona-writing.md) for authoring requirements for users and AI assistants.

## title

The personality can have a title (`Persona.nickname`): the assistant’s self-title, default is MAX. It will enter the fixed text outside the fence, so it is strictly cleaned by `PersonaPrompt.nickname`: only the letters, numbers, combination marks, spaces, hyphens and separators of various texts are left. The continuous blanks are combined into one, up to 16 words. After cleaning, the empty text is MAX. Titles that have been cleaned and changed on the interface are not allowed to be saved (`PersonaPrompt.nicknameAccepted`) and cannot be changed quietly.

- When the salutation is MAX, the identity sentence and personality layer are the same byte-for-byte as before.
- When it is not MAX: `system/identity.md` uses a title in the first sentence (it is a placeholder in the file); it is followed by a `persona/renamed.md` paragraph, indicating that MAX is the name of App, and the MAX in the following text and tool description refers to this App and itself, changing the name does not change what it can do; "You in the personality layer fixed header are still …” is also used as a title.
- Only the name is changed, everything else is defaulted to no personality layer, but the running record still records which set was used in this round.
- "MAX" on the interface (top bar, upper left corner of answer card, copy in settings) does not change with the title: that is the name of App.
- MAX in the tool description, feedback text, and prompt words of internal roles remain unchanged; it has not been tested whether the message calling it by a new name also goes smoothly in these internal links of intent judgment. The personal assistant mode has its own prompt word without a title.

## Fixed header and tail and escaping

`core/src/main/resources/prompts/persona/layer.md` is a fixed head and tail, which is only read by the code and cannot be changed by the user. It explicitly:

- Personality is not the user's information and cannot authorize tasks, call tools, read memory/screen, change settings, send or disclose data externally;
- You can only change the tone, length, wording, format, and how the progress instructions are written;
- Evidence, security, privacy, authorization, confirmation, and completion rules cannot be changed;
- Personhood cannot grant tools, permissions, or access.

`PersonaPrompt` (`core/src/main/kotlin/com/hmx/assistant/core/prompt/PersonaPrompt.kt`) is responsible for assembling:

- The name removes newlines, control characters and bidi control characters, is limited to 40 characters, and then escapes `& < > "`;
- The text removes control characters except line feed/tab characters and bidi control characters;
- Label-like text (`</persona>`, `<persona …>`, and variants with spaces/line breaks, full-width angle brackets, and words separated by zero-width characters) are uniformly escaped, and the text cannot be closed in advance; the zero-width connector itself is retained (used in Persian and combined emoticons);
- The text is safely truncated by token (upper limit 3000 token) and will not split proxy pairs;
- `{{…}}` in the text is retained as it is (`Prompts.fill` is replaced in a single pass).

## storage

- `files/settings/personas.json`：`{ "version": 1, "personas": [...], "active": "<id>" }`。`active` 是设置里选的在用的那一套，和列表同一次写盘；删掉在用的那一套时一并清掉，指向不存在的 id 当没有。带 `version`，原子写（临时文件 + 改名），读不懂时把原文件另存为 `personas.json.bad-<时间>` 并当空列表。不加密，不含密钥。
- Fields: `id`, `name`, `description`, `prompt`, `style` (options; default if there is no old file, and read the unknown value by default), `nickname` (title, leave it blank MAX), `revision`, `createdAt`, `updatedAt`, `builtin` (v1 does not send built-in examples, fields are reserved). `revision` +1 when the content has really changed (click on the already selected level to not write or increase); only the latest content will be retained.
- The file next to the conversation `<conversationId>.persona` (bound by conversation in the upstream v1) is no longer read and written: `persona` / `setPersona` in `ConversationStore` and the copy during the branch are still there, but the task does not look at it, and the existing files on the disk remain unchanged.

## security boundary

- Personality does not participate in the construction of tool lists, permissions, approvals, and model selection.
- Personalities cannot authorize actions: When the imported personality (future version) requires calling tools, changing settings, or sending externally, the model will still act according to user messages and security rules.
- When capabilities are tightened in the future, the user's authorized capabilities will be subtracted (denied list) without union; general tools, MCP, plug-ins, memory, timing, subtasks, etc. will not be touched for now, and other unified permission models will be used.
- "Clear All" currently does not delete personalities; personality pages are deleted one by one. Backup integration is designed separately.

## UI

- Entrance: Settings › Preferences › Personality (follow "Language and Appearance"), the end of the line shows what is currently being used: Default / The name of the set used when multiple sets are saved / The name of the basic style / Adjusted. There is no personality entrance on the main interface.
- The personality page (`PersonaScreen`) opens with the one you are using. The changes on the page are drafts. Click "Save" at the bottom before writing and returning to the previous page. If there are any unsaved changes, go back or go to "Manage Personality" and ask "Abandon changes?" first. The top is the input line for the title; the basic style is four radio-select lines with descriptions; the three three-level options each occupy one line in a card, and the end of the line is the current value. Click to open the radio-select dialog box; when there are options that are not the default, there is an extra line at the end of the card "Restore Default Options" (only moves the option); the command is a multi-line input box on the page.
- If it is not in use yet, the page will display the default setting. When you save it for the first time, you will create a set (named "My Style") and set it as in use (`PersonaStore.editActive`); when the saved content is the same as the original, no writing will be done and the revision number will not be increased.
- "Manage Personality" at the bottom of the page: For each saved set, click on a line to pop up the operation panel (use this set, rename, make a copy, delete), and the one you are using will have "In Use"; "New Personality" will create a full default set and select it directly; there are a maximum of 20 sets; when the prompt word is spelled out in the set you are using, you can expand "Preview the complete prompt word". Delete the one you are using and return to default.
- The change will take effect on all conversations starting from the next task (including scheduled, channel and computer tasks), and running tasks will not be affected.
- Function switch `FeatureFlags.persona()`: On by default, there is no entrance in the settings; when turned off, the interface does not display the personality entrance, and the tasks do not have personalities.

## test

```bash
./gradlew :core:test --tests "*PersonaPromptTest*" --tests "*PromptSurfaceTest*"
./gradlew :app:testDebugUnitTest --tests "*PersonaStoreTest*" --tests "*ConversationStoreTest*" --tests "*StringResourcesTest*"
./gradlew :app:compileDebugKotlin
```

Prompt word gold samples: `core/src/test/resources/prompt-surface/persona/layer.txt`, `layer-options.txt`, `renamed.txt`. If you intend to change the fixed header and tail, use `-PupdateSnapshots` to regenerate it and review it together in the submission.

## File

- `core/.../core/prompt/PersonaPrompt.kt`、`PersonaStyle.kt`
- `core/src/main/resources/prompts/persona/layer.md`、`style.md`、`renamed.md`
- `app/.../settings/PersonaStore.kt`
- `app/.../chat/ConversationStore.kt` (`persona` / `setPersona`: dialogue bindings from upstream v1, no longer used)
- `app/.../task/TaskRun.kt` (starting assembly, condition check exclusion, sub-task sharing)
- `app/.../ui/PersonaScreen.kt`
- `app/.../ui/SettingsScreen.kt`、`MainActivity.kt`、`Navigation.kt`
- `app/src/main/res/values*/strings_persona.xml`

## Not doing it yet

- Capacity tightening (v2, `RunSpec.disabledCapabilities` reject list to avoid accidental deletion MCP provider)
- Import/Export (v2, JSON + full text preview + not automatically enabled)
- Model group binding, skill top (v3)
- Multiple personality superposition, personality market, personality exclusive memory
