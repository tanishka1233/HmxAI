---
name: wechat
display: WeChat
packages: ["com.tencent.mm"]
aliases: ["WeChat", "weixin", "WeChat", "wechat"]
sites: []
open: WeChat
pace: careful
description: Chat, public account and social networking
---
## what is
WeChat is chat and social networking App, package name `com.tencent.mm`.

## interface
The main structures are usually the chat list, address book, discovery, and personal pages. The specific layout varies with the version, account status, and font settings. The top search will return contacts, group chats, chat history, mini programs and official accounts at the same time, and the results are displayed by group.

## Function
- **Conversation**: Unread marks, pins, drafts, service notifications and ordinary messages are all in the list, which is easy to confuse. The contact's display name, note name, group name and avatar may be similar, but the title is the actual object after entering the conversation. The text in the input box is just a draft, and your bubble will only appear in the conversation after it is sent. Each message in a group chat has a spokesperson.
- **Public Account**: Content and personal conversations are separate.

## Known phenomenon
- The conversation list and chat page are self-drawn interfaces. The accessibility tree on some models may not be able to read the content (`treeQuality=unusable`): the element is empty, screen reading, tapping, typing, and scrolling are not available. You can only return to "screenshot + visual positioning coordinates" to click. This is related to WeChat turning off "accessible mode" by default.
- Turning on WeChat's "Accessibility Mode" can significantly improve readability: Turn on accessibility-related options in WeChat's "Me → Settings → General → Accessibility" (the menu names may be slightly different in different versions). After opening it, the controls on the list and chat page can basically be read.
- When the tree is empty and there is no response when clicking, first confirm that the window/page is selected correctly and does not stop at the system pop-up window (such as the "Select the application to use" clone selector on some models), instead of repeatedly changing coordinates and trying the same position again.

## Common processes
- **Send to Moments**: Enter "Moments" from "Discover" at the bottom, select photos with the camera in the upper right corner, or long press the camera to only send text; the menu names of each step before sending are shown in `references/send-moments.md`.
