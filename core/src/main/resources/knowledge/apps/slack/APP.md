---
name: slack
display: Slack
packages: ["com.Slack"]
aliases: ["Slack", "slack"]
open: Slack
description: Workspace communication and collaboration: workspace, channel, private message and thread reply
---
## what is
Slack is the communication and collaboration between enterprise and team workspace App, the package name is `com.Slack`. Content is segregated by workspace (Workspace) and internally organized by public/private channels, private messages (DM) and topic threads (Thread).

## interface
The bottom navigation usually has four tabs: "Home (Home)" "Private messages (DMs)" "Updates/Mentions (Activity)" "You (You)" (some versions include Catch Up To-do.
- **Homepage and Channel Drawer**: The top left side is the avatar and name of the current workspace (click or swipe left to bring up the workspace switching panel and settings); the middle or right side is the search bar or magnifying glass; the lower category display: unread messages, topic discussions (Threads), public channels (prefix `#`), private channels (prefix little lock 🔒), external shared channels and canvas (Canvases).
- **Channel chat page**: The top shows the channel name, number of members, search and headphone icons (Huddle chat on demand); the middle is the message timeline; the bottom is the message input box, which supports quick input, `@` members, emoticon reactions and attached files "+".
- **Thread reply page (Thread)**: Click "X replies" below the message in the channel to enter. The top is marked with "Thread" and the name of the channel it belongs to, and there is a follow bell on the right; the bottom input box has a "Also send to # channel" checkbox.

## Function
- **Confirm current workspace and channel**:
  - Users may be involved in multiple enterprise or community workspaces at the same time. When opening App, be sure to check the workspace avatar in the upper left corner with the current channel title. If the target channel is in another workspace, click the avatar in the upper left corner to bring up the sidebar to switch to the target workspace.
- **Thread reply(Thread)**:
  - Team communication emphasizes replying within topic threads. Long press the message or click the reply count below the message card to enter Thread. Type the content in the input box and send it; if necessary, do not check "Also send to # channel (Also send to #channel)" to avoid swiping the screen in public channels.
- **Send messages with rich text**:
  - The input box supports bold, italics, strikethrough, code block and project list formats. Mention a specific member with `@` or all members with `@here`/`@channel`.
- **Search positioning history**:
  - 点击全局搜索支持利用语法筛选:`in:#频道名` 限制频道、`from:@成员` 指定发言人、`has:link` 查找链接。

## Known phenomenon
- **Status residue and deep thread**: Exiting and reopening often directly stays in a deep Thread or private message chat, resulting in the home page channel list not being visible. You need to click the "←" in the upper left corner to return to the previous level step by step.
- **Accidental touch on demand chat (Huddle)**: The headphone switch in the upper right corner of the channel belongs to the real-time voice room. Clicking it will immediately activate the microphone and broadcast the entry prompt. Do not turn it on at will.
- **Permissions and Archive Restrictions**: The bottom of the channel archived by the administrator (Archived) will display "This channel has been archived and is in a read-only state", and no new content can be entered.
- **Two-factor authentication and SSO interception**: The browser or authenticator may be invoked for SSO login authentication when used for the first time or when the token expires.
