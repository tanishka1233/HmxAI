---
name: mail.google.com
display: Gmail
description: Gmail Web version of email search, reading, writing and labeling
domains: ["mail.google.com"]
aliases: ["Gmail", "Google Mail", "Google Mail"]
apps: ["gmail"]
open: mail.google.com
mode: desktop
---
## what is
Google's web mailbox, you need to log in with the Google account.

## Pages and URLs
入口 `https://mail.google.com/`。界面：顶部是搜索框，左侧有写信（Compose）和收件箱、已发送、草稿、垃圾邮件、已删除及自定义标签，中间是邮件列表。界面语言随账号设置，按钮名不一定是英文。在当前账号地址后接 `#search/<编码后的查询>` 可直接搜索，地址里的账号序号（如 `u/0`）对应当前登录的账号。搜索语法见 `references/gmail-search-syntax.md`。

## Function
- **List and search**: Each line has sender, subject, date, whether it is unread, and no text. The list is virtual scrolling, and the rows above will be removed when scrolling down. The number of rows scrolled at one time is not the total number of emails in the mailbox.
- **Email text**: Click on the email to see the sender, subject, body, time and attachments. Opening the email may change the unread status.
- **Write, reply, and forward**: Use Compose to write a new email; to reply and forward, you must first open the corresponding email. The recipient and subject are automatically filled in when replying. After sending, the email will appear in Sent. Closing the writing window does not indicate that it has been sent.

## Known phenomenon
Logging in to the Google account and "confirming that it is you" are two different verifications.
