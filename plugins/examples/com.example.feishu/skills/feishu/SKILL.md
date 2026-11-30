---
name: feishu
display: Feishu messages
description: Read messages, reply to messages, and send to groups or individuals in Feishu; also explains how to handle private messages transferred from the computer connector
aliases: ["Feishu", "Lark", "lark"]
apps: ["feishu"]
sites: ["feishu.cn"]
terms: ["Feishu", "Group", "Private Chat", "Aite", "Read", "Cloud Document", "Connector"]
---

## when to use

Users use this skill to read messages, find groups, reply to messages, and send a paragraph to a group or individual in Feishu (Lark). The user only said "send a message" but named Feishu, so he also used this. When he named another App, he used the skill of App.

## entrance

- Feishu App on the mobile phone can be opened using existing mobile operating tools, just like other App operations.
- The private message transferred from the Feishu connector on the computer is an ordinary task and is processed according to the task text; the connector is responsible for sending the final reply back to Feishu.

## steps

1. **Find conversation**: Find the target by group name, comment name or recent message; when there are many groups and individuals with the same name, open the profile and check the avatar, members or email, and don’t click the wrong one.
2. **Read**: Open the conversation and read the text, scroll up if necessary; pay attention to the sender, time, whether you are @, and whether there are any attachments or cloud document links. The unread information is shown in the red dot in the list.
3. **Draft**: Write clearly according to the user's intention. Users will only be given manuscripts if they want them; if users say they want to send them, they will send them after they have been written, without having to ask again.
4. **Send**: Enter the correct conversation and enter the text; when you need @ people in the group chat, use Feishu's @ selector instead of hand-typing a string that looks like a name.
5. **Check**: After sending, find the bubble of this message in the conversation and confirm that there is no red exclamation mark or "Failed to send". For group messages, you also need to check whether they are sent to the right group.

## Feishu’s unique features

- The input box behavior of group chat and single chat is different: the @, topic reply, and quote reply of group chat are all above the input box. Before sending, confirm whether the current message is "reply to a certain message" or "send a new message."
- "Read" only means that the other party has read it, not that it has been replied to; do not use the read status as evidence of completion.
- When the cloud document link is opened, there is another set of interfaces. When reading the document content, do not regard it as the text of the chat.
- After the message is withdrawn, a prompt will be left. The preview before the withdrawal cannot be regarded as the still existing message.

## Private chat transferred from computer connector

- The text of this type of task comes from the Feishu connector on your computer. Process the content according to the user's requirements and write the final reply clearly; the connector will be responsible for sending back Feishu.
- When there is no clear reply receipt, do not claim that "it has been sent to Feishu"; you can say "the reply has been written and the connector will send it back".
- Do not write webhook, token, App Secret in replies, logs, or tool parameters.

## How to calculate it (verify evidence)

Read: The main points and times are from the opened conversation text. Send: You can see this sent message in the conversation, and the recipient/group and content are correct. Tasks transferred from the connector: The reply content is complete and the sending results are not fabricated.

## When to stop and hand it over to the user

When you need to log in, scan a code, enter a verification code, or there are more than one possible objects/recipients with the same name that the user needs to choose, stop and hand it over to the user.
