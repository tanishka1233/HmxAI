# What MAX can do: detailed instructions

Simplified Chinese | [English](features.en.md)

You tell me something in one sentence, and MAX will do it for you on your mobile phone. Here are the details of each "what it can do" in [README](readme/README.zh-CN.md).

## Common tasks

- Long press the text message you have sent, select "Save as a frequently used task", edit the title and task content and save it; you can also manually add, edit and delete from the star entry next to the input box or "Frequently Asked Tasks" in the settings.
- Select the task on the new conversation homepage or star entrance, only fill in the content in the current input box, and then send it after modification; if there is a draft text, you will be asked whether to replace it.
- When editing, place the cursor at the position you want to change each time, click "Add Fill-in Item", and enter names such as "Contact Person" and "Time Range"; you can also select the text to be replaced first and then add it. When calling, fill in these contents first, and then fill in the current input box. The same name only needs to be filled in once, with a maximum of 12 different items.
- After filling in, you can still modify it before sending; canceling filling in or canceling replacement of draft will not overwrite the original input. The specific filled-in values ​​are not written back to common tasks and will be filled in again next time.
- The list is saved locally and the original recommended task data is used. The old task remains as it is, and the filling function is enabled only after using "Add Filling Item". Saving, filling, and recalling do not request a model and do not automate tasks.

## List update and result reuse

- Long press the text reply of MAX and select "Save as list" to create a new list or select an existing list to edit the complete reply and save it as a new version. The original version remains. The "Saved List" can be opened in the star entry next to the input box.
- Click "Supplementary Update" in the list, fill in the new information, and the original list and update requirements will be put into the current input box. After sending, a complete update will be generated from the existing chat process; long press the updated reply, and then select the original list to save. The list will not be automatically rewritten in the background, nor will an additional model be called.
- "Changes and History" displays the last 10 versions. You can view non-blank text lines that have been added or rewritten, removed or replaced, as well as the source reply when saving. It records textual changes and does not infer which business fact is correct. Manual modifications will also preserve the version.
- "For next step" fill in the things to be done next, and put the latest list into the input box; you can cancel or replace if you have a draft. You can also copy the latest content. Edits will be retained if storage fails, and expired edits cannot overwrite newer versions.
- Save up to 30 lists, each with a title of up to 100 characters and a content of up to 12,000 characters; lists and history are encrypted and saved locally, independent of conversations. Deleting a conversation does not delete the list; deleting it from the list will also delete its history.

## Reusable multi-step tasks

- Star next to the input box → "Multi-step task" to create a task with 2–8 steps. Each step has a name and requirements, and you can adjust the order, edit, copy or delete the template. You can fill in the specific requirements this time when starting execution; modifying the template will not affect the execution that has already started.
- The steps are handed over to the existing mobile task service in order, using independent conversations for each step. This request is handed over to the next step together with the text result of the previous step, prompting the model to check the current page first; previous clicks will not be replayed. The results of the previous step should contain the information required for subsequent steps, and the first version does not automatically deliver attachments or workspace files.
- The progress page saves the results of each step and the execution dialogue. You can enter the dialogue to answer questions, take over or stop. While the task is running, you can still return to the progress page from the star. "Pause after this step is completed" allows the current step to end normally and then pause; when continuing, the completed results are retained.
- Only when the existing completion judgment considers that the step has been completed will the next step be automatically started. Failure, cancellation, unknown judgment or process interruption will stop in "Pending": after viewing the execution dialog, you can fill in the results obtained to continue, or you can explicitly retry the step. Retry using a new execution number and retaining old attempts; messages that may have been sent will not be automatically resent. Completion judgment still depends on the model, and there is no guarantee that the operation of external App will occur only once.
- The final text result is automatically saved in the execution record and can be copied or filled in the current input box; existing drafts can be canceled or replaced. Execute it again to use new current requirements. Templates and running records are encrypted and stored locally. Deleting the template does not delete the running history.
- There are a maximum of 30 templates and 50 execution records; when the history is full, only the oldest completed record will be eliminated. Each step has a maximum of 10 attempts, a title of up to 100 characters, a step requirement of 2000 characters, a current requirement of 4000 characters, and a result of 12000 characters. Results that are too long need to be sorted manually before continuing. Run a multi-step task at the same time; each step inherits existing queue, phone permissions and model settings.

## Operate any App without occupying your screen

App installed on the mobile phone can be operated without prior adaptation: MAX looks at the screen like a human, looks for buttons, and clicks to input. You can operate it just by seeing it.

- Open App on a separate background screen, read the interface, click, enter, scroll, and you can use your phone as usual; the small screen on the conversation page shows what it is doing in real time; if you don't want to see it, you can turn off the small screen of this task, leaving only a small button in the lower right corner, which will turn orange when you want to handle it.
- When several tasks are running at the same time, the "Background Screen" page next to "In Progress" in the sidebar lists which App is being used for each task and where it has been accomplished. Click to see its real-time screen, and then click to zoom in to the full screen and zoom with two fingers.
- When two tasks need to use the same App, the later one can wait until the previous one is used up before continuing (wait a few minutes at most, the interface says "Wait for the other task to use up a certain App"). If the two tasks are waiting for each other, they will recognize it on the spot and won't be stuck all the time.
- You can read long lists and chat records screen by screen, such as "Help me summarize what a certain group chatted about today."
- App that cannot read the interface (draw the interface yourself, and the controls have no names) can also be used: MAX Use the text recognition that comes with APK to read the words on the screen; when equipped with a model that can see pictures, you can also look at the pictures to find buttons and input boxes.
- You can share a piece of text directly into a App (send a message, take notes), and the recipient and sending are still clicked on that page by MAX.
- The system asks "Which App to use to open", App with two copies asked "Which one to open", and when one App opens another App (for example, jumping to the payment page), MAX recognizes it: continue to do what can be handled, and if it requires you to choose or handle it yourself, it will stop and ask you to operate on the screen.
- Things that need to be handled by you personally (login, verification code, payment) will be notified to ask you to take over: App Move to the home screen, return it after you finish processing, MAX re-verify before continuing.
- After finishing, the App opened by MAX will stay in the background by default and stay on the page where it was finished: it can be found in recent tasks. The next time MAX opens it, it will also continue to this page and will not jump to you. When you finish, the App that is playing sound or video will be turned off; if you say "Let the music continue to play" or "Turn it off when you are done," MAX will do as you say.

## Built-in browser

- Any website can be opened: open the web page in the background, use real clicks and keyboard input to operate the page, and open it as the computer version of the web page by default.
- It can read the text of the page and the data received by the page itself; supports downloading and uploading.
- The websites you have logged in to remain logged in; you can browse them in the "Browser" on the sidebar, and the website MAX logged in here can also be used directly when doing work.
- The page turning is rhythmic: the same website will pause for a while when changing pages, and it will pause longer for websites that restrict browsing speed; it can recognize the risk control interception page and leave it to you to deal with instead of forcing it.

## MAX own page

- Settings › While working › "Allow MAX to operate own interface" is turned on (off by default), MAX can open settings, browser, memory, scheduled tasks and other pages for you to see; you can also open reports, pictures, PDF in the workspace using the App internal viewer, send a notification, or put a piece of text into the clipboard.
- It can also put links or search results in the browser in front of you after you nod; for websites that require login, it can first open the "Login for MAX" page for you to log in yourself, and then continue to work.
- MAX will not click on its own interface, nor will it change permissions, models or budgets for itself; it can only open pages, and the operation is still done by you.

## screen at the moment

- When you are in another App, there is a MAX floating capsule on the edge of the screen, which displays the progress of background tasks, things you need to deal with, and the results. Click on it to interrupt, answer, agree, or stop. When you don't want it, click "Turn Off Suspension Capsule" at the bottom after clicking it. Then you can turn it back on in "Settings › Suspension Capsule".
- 拖动胶囊贴边后，静置会缩成半圆并变淡，点按恢复；可添加安卓快捷设置「悬浮胶囊」磁贴快速开关。在「设置 › 悬浮胶囊」可选全屏时自动隐藏，退出全屏后恢复。展开的对话页小画面支持双指缩放，也有大小和恢复按钮。详见[胶囊控制](dev/capsule-controls.md)。
- **Double-click the capsule** and send the screen you are looking at to MAX, such as "How do you respond to this" and "Write it down for me"; you can also take a screenshot and add a sentence in the card before sending it.

## Use OpenAI Realtime to answer a call

Add configuration in "Settings › AI Calls › Settings › Real-time Voice Service", select OpenAI Realtime, fill in OpenAI API Key with Realtime permissions. The default model is `gpt-realtime` and the timbre is `marin`. After saving, click "Test Connection" and set it as default. This configuration will be used for answering and making calls. Call audio is sent to OpenAI and may incur API usage charges.

Before turning on automatic answering, manually answer a test call to confirm that the other party can hear MAX, MAX and also hear the other party.

## Follow up after the call

- After turning on "Generate call summary, to-do and message draft" in "AI Make and receive calls › Settings", AI will use the current main model to organize the existing transcriptions when the call ends, and draft a WeChat follow-up message in the same request. No draft is generated when there is no transcription; there is no draft when there is only greeting, rejection of contact, or no follow-up content.
- Open the record of this phone call to view the summary and "WeChat follow-up draft", edit and save, and then copy to WeChat. Drafts and call records are encrypted and saved locally; contacts will not be searched, WeChat will be opened or sent automatically.
- If the generation fails, you can retry the summary in the original call record. If you already have an abstract but no draft, you can click "Write follow-up message" to manually rewrite it; there is no need to call the model again, and historical transcriptions will not be sent in batches. The draft needs to be checked by you, especially the date, price and commitments of both parties.

## Timed and conditional tasks

- "Remind me at 9 o'clock tomorrow morning" "Check the weather every morning and tell me if it rains" "Do something every Friday".
- The conditions can be compared with the last time: "Tell me if the price drops by more than 50 yuan" compares to the price when the condition triggered the task last time; "Tell me every time it rains" is said every day if it rains for several days in a row; it can also be said "remind me at most once a day."
- When the point is reached, it is executed in the original conversation and the results are sent back; the scheduled task page can be created, edited, paused, executed immediately, deleted, and the next three execution times can be previewed before saving. The same plan every day or every week can have multiple times (such as `08:00, 12:30, 20:00`). Click the button next to the time and use the selector to add or delete it. You can also enter it directly. For the first time, select the date from the calendar and then use the time wheel to select the time. Unified suspension and management. You can also directly request modification of content, conditions, reminders or repeat rules in the dialog where it was created.
- Click on a scheduled task and select "Execution Record" to view the last 10 trigger times and statuses.
- Select "Copy as new plan" in the plan menu to inherit the task content, conditions and recurrence rules. The copy is paused by default, resulting in a return to the same conversation.
- In "Settings › Notifications" you can turn on Do Not Disturb scheduled tasks and set the start and end time. It takes effect every day based on the device's local time, supporting midnight. During the period, the plan will be executed as usual, and the result will return to the original conversation. The result and scheduled reminder will be silently displayed in the notification bar.

## Chat and do things at the same time: interrupt at any time, stop at any time

- In conversations and voice calls, just speak to MAX. If you can answer immediately, MAX answer immediately; if you need to do something (open App, check online, operate the mobile phone, send messages), MAX just say it and do it, and you can continue talking about other things while you are doing it.
- Look at the progress bar above the input box for what you are doing: collapse it to one line, expand it to see each step and time of each task, you can stop it, and you can also view the detailed process.
- When you are working on it, just say it: supplement or correct the request, ask "Where have you done it?", answer the questions MAX asked you, say it can't be done, MAX do it; when asking about the progress, tell the truth, don't make it up. MAX What it does is that the entire sentence you said is not rewritten; it will not start, answer or stop a thing for you before you speak.
- When you are asked to handle it, a card will appear in the conversation, and you can do it on the card: if you want to choose, click Options; if you want to agree once, click "Allow this time" or "Deny"; if you want you to accept it, click "I will handle it", and after finishing the process on your mobile phone, click "Processed".
- If it's done, the result will be written down in the conversation; if it's not done, MAX will explain the reason and what to do next.
- Several items can be processed at the same time in one sentence; if the queue exceeds the parallel limit, the previous process will automatically start after completion.
- When you leave the conversation page, the results of the completed tasks and the reasons why they were not completed will still be written back to this conversation; notifications will be sent when the tasks are completed, failed, and require you to handle them.
- MAX To determine which model to use for the call, select the light model or the main model in "Settings › Model › Voice › Call Method". Click here for both chat and calls. If there is no light model, use the main model.
- Typing the detailed process of an event is to directly supply the event: MAX Read before the next step.
- You can click on each step in the detailed process to see what was clicked, what was entered, and what the result was.
- You can also enter the "running process" while you are still working on it, and each step will be longer according to time.
- If you press and hold a message that has been sent during the service process and has not been processed by the model, you can withdraw or retrieve the edit; the edit will retain the original reference, and no editing will be provided when the input box has a draft; no editing will be provided for messages with selected text on the screen or web page.
- After pressing stop, MAX will add a few lines to explain: what was done, what was seen, how many times it was sent, and what was left unfinished. Next time you say "continue" it will know where to continue.

## Hold to speak

- When the input box of the dialog page is not typing, press and hold to speak, then release the word to fill in the input box, and then send it again, it will not be automatically sent; when the task is sent while running, it will be interrupted. If you want to send it directly after you say it, press and slide up to slide into the "Listening" card. When it turns green and write "Release to send", release it. The words will be sent after the existing words in the input box. Swipe the card upwards to "Release Cancel" and then release it. This section will no longer be needed.
- In other App, press and hold the floating capsule to speak, and release it to directly send it to MAX (when the task is running, it will interrupt, and when it asks you, it will answer); releasing it on "Change" will open the card, and the words will be placed in the input box for you to change.
- 默认用手机自带的语音识别，边说边出字，不花钱。手机没有、或认不准时，在「设置 › 模型 › 语音转文字」选一个服务商的语音模型，见[模型与登录](models.md#语音转文字)。

## Inquiry / Autonomy

- 默认是**询问**：只有花钱（下单、付款）先问你，发消息、提交、删除这些都直接做完。也可以换成**自主**，连付款也不先问。详见[询问与自主](modes.md)。

## memory

- Remember the facts, preferences, and ways of doing things that you have clearly stated (the ways of doing things require your approval). You can view, modify, and delete them; only remember what you said, and do not remember passwords, verification codes, card numbers, etc. Memories are encrypted and saved on the phone.

## Familiar App and websites, faster and more stable

Without any instructions, MAX can get things done just by looking at the screen. Some App and websites have also written usage knowledge (where is the entrance, common practices, what to pay attention to), MAX will automatically check it when used, so as to avoid detours. For example, after entering the chat App, you will directly know how to find contacts and browse chat history; when you open a recruitment website, you will know how to screen for positions and say hello. There are also common practices for several types of things.

已经写了使用知识的 App 和网站，清单见 [README](readme/README.zh-CN.md) 里「能做什么」下面的折叠段（没写到的照样能用）。知识持续增加，人人可以补充：它们是放在 [`core/src/main/resources/knowledge/`](../core/src/main/resources/knowledge/) 和 [`core/src/main/resources/skills/`](../core/src/main/resources/skills/) 下的纯文本文件，[欢迎补充](../.github/CONTRIBUTING.zh-CN.md)。

## batches of things

- Do things in batches (such as greeting and delivering items one by one) and start directly without confirming the list with you first; leave a random period of time between each two times so that the website will stop and tell you when it says "the limit has been reached".

## The process can be checked

- The sources (pages read, screenshots) are listed below the answer; each task has a process record that can be reviewed.
- A one-line summary of each task: total time spent, how many times you have gone back and forth with the model, how much Token was used, and how long it took to see the first feedback; the "Token Usage" in the settings is counted by day, by service provider, and by model.

## Linux Sandbox

- Each conversation has a workspace. You can run Python, Node and shell commands to process the files you send and save the results to "Download/MAX" on your phone.
- When sharing single or multiple files in other App, select MAX to put PDF, documents, audio or image attachments into the conversation draft. You can add instructions before sending. Maximum of 9 files at a time, maximum 200 per file MiB.
- Long press the conversation to select "Terminal", or click "Open Terminal" in the workspace row in Settings > File and Computing Environment to run commands in the workspace of this conversation. It uses the same workspace and the same set of network settings as MAX to run scripts; MAX cannot see the content in the terminal, and the commands in the terminal are not entered into the dialogue and run records.
- The "Files" sidebar allows you to view attachments and exported files in each conversation message in a centralized manner. You can filter by name, conversation, source and type, and open, share or join conversation drafts. Types are divided into image, PDF, audio, video and other files by file extension. After multi-selecting, you can add multiple files to the to-do list of the same session at one time, or share them with others at one time App. The file entry in the conversation page filters the current session by default. The file library does not back up files and will appear unavailable when the original files are deleted or access rights are lost.
- It is connected to the Internet by default. If it is not needed, turn off "Allow scripts to connect to the Internet" in "File and Computing Environment" in the settings. Only arm64 devices are supported; other devices are installed as usual, and the sandbox displays "This device is not supported."
- 联网时这些命令也走「设置 › 网络代理」（和 MAX 自己调模型、下更新、内置浏览器用的是同一个，见[模型与登录](models.md#网络代理)）。
- On the same page, you can see how much space the sandbox takes up, and clean up the files in the workspace according to the conversation; the conversation with tasks running is unclear.

## The AI tool on your computer can also be used (CLI / MCP)

电脑上的 AI 工具可以通过 **CLI + Skill 或 MCP** 把任务交给 MAX、查进度并拿回结果，通常选一种即可，无需两套都配置；需要同时接入不同客户端时，也可以并用。手机 APK 是两者的共同前提，两种入口共用手机任务服务。怎么选、怎么连见[从电脑使用 MAX](computer.md)。

- **CLI + Skill**：适合支持 Skill、能执行命令的电脑 Agent。Skill 自带 CLI 脚本，无需另装全局 CLI 或配置 MCP；只在终端或脚本里使用时，单独装 CLI 即可。安装、升级和卸载见[电脑端 CLI / Skill 指南](computer-install.md)。
- **MCP**：有 USB 快速连接（经 ADB 转发并使用令牌验证），以及需要在手机上另行开启的 Wi-Fi／私有网络连接，见[电脑连接说明](mcp.md)。付款这类确认仍只能在手机上处理。

### Let the AI assistant on your computer help you install it

Connect the phone to the computer with a data cable, turn on USB debugging on the phone (do not touch other switches in the developer options unless the AI assistant asks you to turn it on; some will clear the phone data), and then send the following sentence to the AI assistant on the computer that can execute commands:

```
请按 https://github.com/tanishka1233/HmxAI/blob/main/docs/install-with-agent.md 的步骤，帮我把 MAX 安装到通过 USB 连着的安卓手机上。
```

它会检查手机、下载安装、打开需要的权限，需要你在手机上点的时候会停下来告诉你。API Key 由你自己在 MAX 里填，不经过它。如果你也要求电脑访问，AI 助手会按你选择的接入方式继续配置。步骤见[用电脑上的 AI 助手安装](install-with-agent.md)。

## System requirements

| Project | Requirements |
|---|---|
| Installation, Chat, Web and Sandbox Tasks | Android 11 and above (Sandbox only supports arm64) |
| Operating the phone App | Android 12 and above; background operations on Android 12 and 13 may affect the main screen focus |
| Recommended | Android 14 and above: The background screen has its own focus, which does not affect your typing on the main screen; it is also needed to perform tasks in different conversations at the same time |
| Linux Sandbox | Only arm64 devices; other devices are installed as usual, and the sandbox displays "This device is not supported" |
| 模型 | 支持工具调用的模型，可通过服务商 API、本地服务或账号登录配置，见[模型与登录](models.md) |

操作手机 App 要先在「设置手机操作」向导里配对一次无线调试（也可以用电脑经 USB 启动手机助手），每一步见[手机操作设置指南](setup-guide.md)。无障碍不用手动去开：配对成功后 MAX 会自己把它打开；从 GitHub 下载安装的 App，手动打开无障碍时常被系统拦下（提示「受限制的设置」），让 MAX 自己开能省掉这个麻烦。

## give it a try

There are several examples in the empty dialogue, and you can change them and send them again with just one click. It can also be said like this:

- "Help me summarize what the WeChat group chatted about today."
- "Open Xiaohongshu and help me summarize what a blogger recently posted."
- "Set me an alarm for 9:40, 9:50, and 10:00 tomorrow morning."
- "Check the weather at 8 o'clock every morning and tell me if it rains."

## FAQ

常见问题单独放在了[常见问题](faq.md)里。手机操作方面的问题，见[手机操作设置指南的「遇到问题」](setup-guide.md#遇到问题)。
