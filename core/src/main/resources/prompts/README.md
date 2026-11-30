# prompts/:Ticket words posted with App

The fixed text seen by the model is all here, and is no longer written as a string in the code; it is read uniformly through `core.prompt.Prompts` / `core.prompt.Feedback`.
文字里的 `{{名字}}` 由读取它的代码填(上限、可选值、屏上的名字等),漏填直接报错。

## layered

| Contents | What is | Where to go | Who reads |
|---|---|---|---|
| `system/identity.md` | P0 Identity and posture: doing things for the user, within the user's authorization, seeing first before acting, don't pretend, just say if you don't know | Beginning of system prompt word | `SystemPrompt.identity()` |
| `system/principles.md` | P1 General guidelines: Whose words count, how to do tasks, answer with evidence, encounter obstacles, find things, safety; true for all screens and all abilities | followed by identity | `SystemPrompt.identity()` |
| `persona/layer.md` | Fixed head and tail of the user's personality: The personality can change the tone/length/wording/format, but cannot change the evidence, security, authorization, confirmation, tool rules, nor is it the user's message, and cannot authorize actions; the text is filled in by the user, enter the `<persona>` block | After the guidelines and general rules, before the ability description | `PersonaPrompt.layer()` |
| `persona/style.md` | Fixed sentences corresponding to personality options (basic style, kindness, enthusiasm, emoticons, titles and lists, answer length, progress instructions), each with a key "option.value"; only write how to speak, not what can be done | In the personality block, before the instructions written by the user | `PersonaPrompt.layer()` |
| `capabilities/` | P2 Ability description, one paragraph for each ability; `general.md` It is a general tool (failure reporting, questioning, confirmation) and the general rules for how the task ends. The general tools are always there, so they are always spelled after the guidelines; `groups.md` Say which entrance the several groups of tools come from (only the entrance given by this task is listed); `handover.md` It is handed over to the user after the screened group is expanded and checked before placing an order; the mobile phone, web page, and sandbox segments are only assembled after that group is expanded; `app-access.md` is the rule for application access, and is only followed by the mobile phone segment when the user has disabled App | System prompt word | `SystemPrompt.assemble()` |
| `tools/` | P3 A description for each tool (description in the tool definition): how to use, parameters, and how to process the results; when several tools share a template, write it in the tool `promptFile` | Tool definition | Tool itself |
| `entries/` | A short description of the entry tool when it is closed in its group (one or two sentences: what it does, what tools will be available after calling it); after expansion, it returns to the full text of `tools/`, the parameters remain unchanged | Tool definition | `ToolRegistry` |
| `feedback/` | 工具结果和主循环给模型的反馈:提示、错误说明(`failure.<错误码>`)、提醒、参考资料的来源标签;每条一个键 | 工具结果、上下文消息 | 工具、`AgentLoop` |
| `roles/` | Prompt words for internal characters: verification, description screen, positioning, memory retrieval, route matching, skill draft, demonstration organized into skills, App knowledge supplement, ending judgment after handing in the answer | Each character's own request | Each character |

App, site knowledge and skills are not here, see `knowledge/`, `skills/`.

## where to put

- The higher you go, the more general and neutral it becomes: system/ Do not mention specific tools, App or techniques; only write that ability description if it is established for a certain ability.
- 和某个工具绑在一起的话(怎么用、参数含义、结果怎么处理)写进 `tools/<工具>.md`,不要写进 system/。
- 只在有某种能力时才成立的规则写进 `capabilities/<能力>.md`,和那组工具同一个开关。
  段落里有一行要用到别的能力的工具时,行首写 `<!-- needs: 工具名 -->`:那个工具提供了才留下这一行。
- `system/` Do not click on any tool name (checked by testing; tap, back and back are not counted if they are English words.
- The description text in the tool result is written in `feedback/tools.md`, and the text sent by the main loop itself is written in `feedback/loop.md`; the key is unique in the two files, and each key must have a code in use.
- 每条反馈自成一体:首尾不留空白,代码不拿它和别的字拼(`+` 或字符串模板);要组合就在模板里写好分隔,用 `{{占位符}}` 把另一条填进去。
- The system prompt words within a task only change when a group of tools is expanded (cached, so each group is invalidated at most once); things that change in each round (number of steps, time, which App) do not enter the fixed text here.

## Format

- `tools/`, `system/`, `capabilities/`, `roles/`: A file is a piece of original text, and the leading and trailing blanks are removed when reading.
- `feedback/*.md`:开头可以有一段 `<!-- 说明 -->`;每条以单独一行 `## 键` 开头(键只用小写字母、数字、`_`、`.`),
  From the bottom to the next one is the original text, which can be multiple lines. Blank lines at the beginning and end are not counted (so the line breaks used for separation should be written in the middle of the template).

## size

The number of bytes of each layer (UTF-8) is written in the gold sample `core/src/test/resources/prompt-surface/sizes.txt`, which is for reference only and does not set a hard upper limit:
The increase after each change appears in the committed diff. Before adding content, see if you can delete the old content; if it becomes obviously larger, explain why in the submission.

## After changing

All the text seen by the model has golden patterns: `core/src/test/resources/prompt-surface/` (system prompt words, tool definitions, feedback, roles) and
`loop-snapshots/` (message sequence played back by the fake model). Intentional changes are regenerated with `./gradlew :core:test -PupdateSnapshots`,
Review together in the submission; if changes will affect model behavior, run evaluation and comparison first. `prompt_version` in the running record is a summary of the system prompt words and tool definitions for this task.
When comparing the evaluation results, differentiate the prompt word versions accordingly.

## Tool name

- 手机、网页各一套屏幕工具(`phone_*`、`web_*`,动词与参数一样);同名动词共用 `tools/<动词>.md` 模板,模板里的 `{{动词}}` 换成本套的工具名;
  某块屏要自己的说明时写 `tools/<屏>_<动词>.md`。
- `capabilities/general.md` does not name any tool with capabilities (checked by testing); "Which channel to choose" is written in `channels.md`, only spelled in when there are more than two screens.
- The knowledge, skills, and tool names mentioned in the prompt words must all be currently registered (checked by the test). The old name before the name change is changed from `LegacyNames` to the new name according to the rules.
  It is only used to read old things (saved routes, running records, personal skills and practices). When the model calls the old name, it only prompts for the new name and does not execute it for it.
