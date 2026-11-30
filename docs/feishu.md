# Connect to Feishu robot

Simplified Chinese | [English](feishu.en.md)

Use the Feishu private chat robot to assign tasks, answer questions, and receive results. The connector runs on the computer, and planning and execution are still completed by MAX on the mobile phone, and does not require public network Webhook services.

## Installation

Requires Python 3.10+, pipx, **Feishu enterprise self-built application** to enable robot capabilities, and MAX mobile version (from APK v0.1.23 that provides task API v1. This version supports Feishu, but does not support the international version Lark. Computers and mobile phones need to access each other through a LAN or a trusted private VPN such as Tailscale.

Execute in the source code directory:

```bash
pipx install ./companions/mika-feishu
mika-feishu setup
```

Open "Settings › Computer Connection › Network Access" on your phone and copy the token for the connection. Enter the mobile phone's private network address, such as `http://100.64.1.2:8765`, and the port will be displayed on the mobile phone. USB Private tokens, models API Key, Tailscale Auth Key cannot replace it. This version is directly connected through a private network and is not responsible for USB/ADB startup.

## Choose how to add

`setup` provides three entrances:

1. **Scan the QR code to create a new one**: The local page and terminal display the Feishu official authorized QR code. Use Feishu to scan the code, check the new application and permissions, and then confirm. The returned application credentials are saved to the local machine and are not printed on the terminal.
2. **Associate an existing application**: Enter the existing App ID, or leave it blank and select the application on the Feishu authorization page. Verify the changes before authorizing, and only associate the applications you have permission to manage.
3. **Manual filling**: The input already contains App ID and App Secret, and the key input will not be echoed; complete the following permissions and event settings in the developer background.

You can also use `mika-feishu setup --mode create`, `--mode existing` or `--mode manual` directly. Adding `--no-browser` does not automatically open the browser, but still displays the QR code and link. The original configuration will not be overwritten when authorization is rejected, expired, or the returned information is incomplete. The QR code link is a temporary authorized material, please do not share it.

Scan the QR code using the official SDK `register_app` and minimal template (`preset: false`), and only declare the following two application identity permissions and one event:

| Type | Identification |
| --- | --- |
| Read the private chat message sent by the user to the robot | `im:message.p2p_msg:readonly` |
| Send messages as app | `im:message:send_as_bot` |
| Receive message v2.0 | `im.message.receive_v1` |

以扫码确认页显示并获准的内容为准。根据租户政策和应用状态，仍可能需要在[飞书开发者后台](https://open.feishu.cn/app)开启机器人、选择长连接事件方式、发布版本或由管理员审批；扫码不会绕过这些要求。手动接入时，开启机器人、申请权限、订阅事件，选择「使用长连接接收事件」，发布更改，并将自己加入应用可用范围。后台要求连接已建立才能保存长连接方式时，先启动本机连接器。

Do not run another event consumer in the same application at the same time: Feishu long connections are distributed by clusters and are not broadcast. Multiple clients will split the messages. It is recommended to use a dedicated application or merge the access logic into an existing consumer.

官方参考：[注册 SDK](https://github.com/larksuite/oapi-sdk-python) · [长连接](https://open.feishu.cn/document/ukTMukTMukTM/uYDNxYjL2QTM24iN0EjN/event-subscription-configure-)。

## Check, bind and run

```bash
mika-feishu doctor
mika-feishu run
```

`doctor` Check the phone API version and capabilities, Feishu application authentication and local binding respectively. It does not dispatch tasks or send messages. It cannot prove that event subscriptions or real tasks have been accepted. The report will mark the unverified part.

第一次运行会显示 `/pair <一次性绑定码>`。在十分钟内**私聊该机器人**发送这条命令。只有持有本机绑定码的用户会被允许控制手机；不会把第一位任意发消息的人或应用授权人自动当成主人。未绑定时重启连接器会换新码，已绑定用户无需再次配对。

First send a simple read-only task to check the phone and return the results. Keep the computer online and the process running during use; messages cannot be received normally during hibernation or shutdown. Ctrl+C Stops the connector without canceling the task assigned to the phone.

## Feishu command

| Message | Behavior |
| --- | --- |
| Send text directly | Create a task; you can also answer the question directly when the current question is displayed on Feishu. Duplicate tasks will not be created if there are already tasks. |
| `/status` | Query progress, questions or results. |
| `/answer 内容` | 回答已在飞书展示的当前追问。若还没看到问题，先用 `/status` 查看。 |
| `/steer 内容` | 给运行中的任务追加要求，需要手机支持 `task_steer`。 |
| `/cancel` | Request to stop; the final status of the phone shall prevail, and the receipt of the receipt will not be regarded as canceled. |
| `/new` | After the current task ends, the next dialogue will start again. |
| `/reset checked` | Check the phone first, then clear uncertain local tracking; the phone task will not be canceled. |
| `/help` | View commands. |

Questions, pauses, need for mobile phone takeover and final results will be notified automatically. Common steps can be viewed through `/status`. When replying with a quote message, the quote must correspond to the current question. Payment confirmations, logins, captchas, and takeovers are still processed on the phone, and the connector does not provide remote approval access. Only when the mobile phone clearly returns `verified: true` is the verification passed.

Only the private chat text of bound users will be processed. Group messages, attachments, other robot messages, and messages older than five minutes will not be executed. Messages that have been queued but not yet processed will also expire. This version does not currently support group chat, media, and streaming cards. Connector control prompts are in English, and tasks and results can be in Chinese.

## Configure and upgrade

macOS/Linux 配置默认放在 `$XDG_CONFIG_HOME/mika-feishu/config.json` 或 `~/.config/mika-feishu/config.json`，Windows 放在 `%LOCALAPPDATA%\mika-feishu\config.json`。覆盖路径时将 `--config 路径` 放在子命令前。凭据是本机明文：POSIX 文件权限 600、目录 700；Windows 依赖用户目录的私有 NTFS 权限。不要提交或分享配置目录。任务和结果经过飞书传递。

SQLite Press "App + Mobile Phone Address" to save account binding, message deduplication, task/conversation association, which may include task text. You need to rebind after changing the application or mobile phone address. Rotating the token alone will not affect the binding. Stop the connector before restarting `setup` or `unpair`. The process lock will prevent multiple openings with the same configuration.

Connector installation updates do not overwrite user configuration and do not require modification or recompilation MAX. After the source code is updated, run `pipx install --force ./companions/mika-feishu`, then do `doctor` and a read-only task acceptance. Check public API version 1 and capabilities before each write operation: new response fields are allowed, unknown API versions, task status or missing capabilities will stop the corresponding operation. If incompatible protocol changes occur in the future, the adapter will need to be updated and no silent rollback will be performed.

Message ID is persistently deduplicated and will not be automatically resent when the phone's write operation response is lost; a crash during processing will prevent new writes until the owner checks the phone and sends `/reset checked`. Mobile API currently does not have an idempotent commit key and therefore does not commit to executing the entire link exactly once. When the phone restarts and the old task ID disappears, it only prompts and does not re-create the task. Notifications use the determined Feishu UUID to reduce duplicate replies.

## troubleshooting

| Phenomenon | Check |
| --- | --- |
| The phone returns `http_401` | Copy the network access token again, stop the process, restart setup, and restart. |
| The mobile phone cannot connect | Tailscale/LAN interoperability, private network address, network access switch and real port. |
| The application passed the authentication but did not reply | Event subscription, long connection method, permission release, available scope, and whether there are other consumers. Passing the authentication does not mean that the event can be delivered. |
| The binding code does not respond | Private chat with the correct robot, the new code for the current process, and the validity period of ten minutes. |
| SDK does not support scanning QR code | upgrade tool/SDK, or choose manual configuration. |
| Old tasks cannot be found after the phone restarts | After checking the phone `/reset checked`, do not automatically resend. |

Unbind the local machine: Stop the process first, then run `mika-feishu unpair`. Manually configured pins `allowed_open_ids` are not affected; this will not undo the Feishu app itself, nor will it cancel the phone task.
