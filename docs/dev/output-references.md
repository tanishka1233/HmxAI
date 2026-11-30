# output citation

## intention

The model produces files (charts, reports, audio, screenshots, etc.) in the sandbox `/workspace`, but now:

- It cannot be shown/clicked directly to the user in the chat - it can only be copied `share_file` to "Downloads/MAX", and the user has to go to the folder to find it;
- To reference it in subsequent rounds, you can only remember the `/workspace/...` path yourself, which is unstable and unstable.

而「用户带的附件」早就有这套待遇（`附件:/workspace/inbox/...` 行 + 聊天页 `AttachmentMessage` 卡片）。缺口是「模型产出」这半没有。

## target

Let "things produced by the model" and "attachments brought by users" enjoy the same "quotable + viewable/clickable in chat" treatment.

## non-target

- Do not introduce URL scheme (do not engage in `mika://` and the like).
- No cross-session persistence: the workspace is isolated by conversation ID and cleared when the conversation ends (this is the current situation).
- The sandbox security boundary does not change (path normalization and link escape interception remain the same).

## Current status (confirmed)

- `/workspace` Press "Dialogue ID" to switch (`TaskTools` in `workspace: () -> String`, comment "Workspace of this task (dialogue ID)", default `"default"`).
- 输入附件走 `AttachmentLines`（`附件:/workspace/...` 文本行）+ 聊天页 `AttachmentMessage` 渲染。
- `share_file` Copies the file to the host "Download/MAX" and returns `savedAs` (a name, not a renderable reference).
- The assistant reply is Markdown (`MarkdownText` rendering), but the renderer does not recognize the image/link of `/workspace/...`.

## Plan

Reuse the `/workspace` path itself as the "output reference" without formatting. Three small pieces:

1. **Rendering**: The Markdown rendering of the chat page recognizes `/workspace/...` - picture/audio inline, ordinary file drawing file card (reuse `AttachmentMessage`).
2. **Prompt word**: Tell the model "Files written to `/workspace`, written with Markdown images/links will be rendered in the chat". Use this instead of `share_file` when displaying.
3. **Tool results**: In the results of output tools, write the `/workspace/...` path explicitly (mostly existing in the current situation, just unify).

## decision point

- Reference = `/workspace/...` The path itself, not URL scheme, not the new line text convention (the assistant reply would have been Markdown).
- Session level: Reuse the current "press conversation ID to cut", and clear it when the conversation ends.
- Rendering layer reuse `AttachmentMessage`, image/audio inline, ordinary file drawing card.
