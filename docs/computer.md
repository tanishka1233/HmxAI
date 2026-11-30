# Use MAX from your computer

Simplified Chinese | [English](computer.en.md)

The AI tool on the computer (or you yourself in the terminal) can hand over a task to MAX on the mobile phone, check the progress, answer questions, and get the results back. The computer says "what needs to be done", and how to do it is decided by MAX on the mobile phone. This page helps you choose the entrance, choose the connection method, and then points you to the specific steps.

AI Agent 请直接看 [Agent 快速路径](agent-quickstart.md)。

手机端的前提：装好 APK（[Releases](https://github.com/tanishka1233/HmxAI/releases/latest)）、打开过一次 MAX、配好模型。只让 MAX 聊天、上网、处理文件时，安卓 11 就行；要它操作手机 App，还要按[设置指南](setup-guide.md)完成手机操作设置（安卓 12+）。

## Step 1: Select the entry (CLI + Skill or MCP)

The two entrances connect to the same task service on the mobile phone. It is usually enough to choose one. When you want to access different clients at the same time, you can also use them together.

| Your situation | Choose | Go and see |
| --- | --- | --- |
| 电脑上的 Agent 能执行命令、支持 Skill | **Skill**：自带 CLI 脚本，不用另装 CLI，也不用配 MCP | [安装 Skill](computer-install.md#skill安装) |
| 想在终端或脚本里派任务 | **CLI**：`mika` 命令 | [安装 CLI](computer-install.md#cli安装)，[连接与任务命令](cli.md) |
| 用的是支持 MCP 的客户端 | **MCP**：MAX 当 MCP 服务器 | [电脑连接（MCP）](mcp.md) |

When in doubt: If Agent supports Skill, use Skill, otherwise use MCP.

## Step 2: Select the connection method (USB or Wi-Fi / VPN)

These two connection methods can be used for both entrances. In the phone's Settings › Connect to Computer, "CLI / Skill" and "MCP" share the same connection method selection.

| | USB (recommended) | Wi-Fi / private VPN |
| --- | --- | --- |
| When to use | The mobile phone is connected to the computer with a data cable | Don’t want to plug in the wire, or no one is next to the mobile phone (remote use) |
| How to open | A command on the computer without touching the phone; CLI and `connect` will open it for you | Turn on "Network Access" in the phone's Settings › Connect to Computer, it is off by default |
| There must be | adb (Android platform-tools) on the computer, and the mobile phone will be displayed as `device` in `adb devices` | and the mobile phone must be in the same Wi-Fi, or the same private VPN network |
| Where to monitor | Only on the mobile phone, Wi-Fi cannot be connected | Only accept addresses of LAN and private VPN networks, public network and mobile data are not accepted |

Each of the two linking methods has its own switch and token, and both can be turned on. The connection is plain text HTTP and should only be used in networks you trust; do not send the token to others. Payments and operations that require your consent can only be processed on your mobile phone. Tasks assigned by the computer will not be ordered for you.

## Step 3: Follow the instructions

- **CLI 或 Skill**：先按[安装、升级和卸载](computer-install.md)装好，再看[连接与任务命令](cli.md)。
- **MCP**：按[电脑连接（MCP）](mcp.md)，USB 和 Wi-Fi / VPN 两种连法都有一步步的说明。
- **让电脑上的 AI 助手替你装**：手机经 USB 连着电脑时，把[用电脑上的 AI 助手安装](install-with-agent.md)这份说明交给它：它先把 MAX 装到手机上；你也要电脑访问的话，它会按你选的入口接着配好。

## Computer workbench (`mika ui`)

也可以通过可选的[飞书连接器](feishu.md)扫码创建或关联机器人，在飞书私聊中派任务和接收结果；电脑仍需保持在线。

When you don’t want to type commands, connect your phone and run `mika ui`, and your computer browser will open a task console: assign tasks, check step progress, answer follow-up questions, add requirements, cancel tasks, and recent tasks assigned by other portals will also be listed. When the page is in the background, reading is paused by default, and it is switched back and updated again; the steps that need to be taken over must be processed on the mobile phone. The interface displays Simplified Chinese or English according to the browser language.

The last 50 remote tasks are grouped by conversations on the left. The center displays requests and responses in rounds. After a round, continuing to type at the bottom will continue with the same dialogue. Click "View Process" for a certain round, and the phone status and progress observed on this page will be displayed above the responses for this round. Click "Collapse Process" to close it. The bottom input box retains the current draft. When you need to start a new conversation, click "New Conversation".

After turning on "Allow computer to view history" in "Settings → Connect to Computer → Advanced Settings" on your phone, conversations saved on your phone will also be listed on the left, including conversations initiated directly on your phone. Use "Load more conversations" and "Load earlier rounds" to continue scrolling. Tasks initiated by mobile phones can be viewed here, and continued or handled on the mobile phone. This switch is off by default and the authorization scope includes all conversations, run logs, and recorded Trace bodies, USB shared with private network connections.

Expand a certain round of "View Process" to read the running events and details Trace saved on the phone. Trace List model requests, tool calls, time consumption, input and cache usage, and the first changed block step by step; click "View Requests and Replies" to read the desensitized text page by page. The content being recorded is updated with the current page, and the input draft is retained when switching rounds. Detailed recording needs to be enabled in the developer options of the debug version or performance test version in advance. When there is no recording, the recording is cleared, or only part of the recording is recorded, the page will indicate the current availability.

If you want to receive reminders while working in another window, click the phone connection status in the lower left corner, turn on "Computer Reminders", and allow notifications in the browser. The task desk only reminds when it finds that it needs to be answered, needs to be taken over by the mobile phone, completed or failed. Clicking on a notification will return you to the corresponding round of conversation. Displayed task status and normal step updates remain silent when first launched.

Reminders are turned off by default. After turning it on, you only need to leave one taskbar tab in the same browser. You can also receive notifications when you switch to the background. If you open multiple tabs, you will only be reminded once. The computer system needs to allow the browser to display notifications. When the computer sleeps, the browser hangs the page, or the phone is disconnected, the latest status cannot be read until the connection is restored. After closing all taskbench tabs or exiting the browser, the reminder will be paused, and notifications during the shutdown period will not be reissued when reopened.

Phones that support task recovery will remember the number of each submission. If no acknowledgment is received when disconnected, the task desk will check recent tasks by number after reconnecting. If the original task does not appear in the recent list, you can click "Find Original Task". If you can't find it, you can click "Retry with the same number". Verification is still possible after refreshing the same tab, and the taskbench will retain the original requirements to be verified until they are retrieved, retried successfully, or the verification is manually abandoned.

- When there are multiple ADB devices, select one in the page, or specify it with `mika ui --device SERIAL` at startup; Wi-Fi / private VPN connections follow `--url` and `--token-file`.
- 只装了 Skill 时用 `python3 <技能目录>/mika/scripts/mika_cli.py ui`（Windows 用 `py -3`）。
- If the browser does not open automatically, add `--no-open` to copy the link typed from the terminal to the local browser.
- The taskbench only listens to the random port of the local machine `127.0.0.1`, and generates a new link every time it is started; the key in the link is the right to use, do not send it to others. Press Ctrl+C on the terminal to close the task console, and the tasks that have been assigned to the mobile phone will run as usual.

## Export running records

When a task is stuck, the result is wrong, or it needs to be handed over to another tool on the computer to troubleshoot, use the same set of connections to pull down the current round of desensitization records on the phone. It is the same event as the "viewing process" on the mobile phone, and has been desensitized again; no screenshot file is included by default.

```bash
mika task export TASK_OR_RUN_ID --json
```

`exportFormat` in the returned JSON is 1, and `task_id`, `conversation_id`, run_id are written (it is the same conversation number as `conversation` in `task status`). `partial` is true to indicate that this round is still in progress and the content is the events so far. The command will fail with an explicit error if the number does not exist. Just events, one per line: `mika task export ID --events`.

The "View Process" in the taskbench is still the progress observed on this page, not the complete event flow. Download the same JSON, attached OTLP Trace or screenshot on the mission table for future reference.
