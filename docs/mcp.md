# Computer connection (MCP): Let AI tools on your computer delegate tasks to MAX

Simplified Chinese | [English](mcp.en.md)

> 从电脑使用 MAX，先看[从电脑使用 MAX](computer.md)：怎么在 CLI + Skill 和 MCP 之间选、怎么连。想在终端或通过 Skill 使用，见 [CLI 与 Skill](cli.md)。

After turning on "Computer Connection", MAX is a MCP server: the AI tool (MCP client) that supports MCP on the computer can hand over a thing to MAX, and MAX can do it in his own way on the mobile phone (operate App, use the built-in browser, process files), and hand back the result after completion. The computer says "what needs to be done", and how to do it is decided by MAX on the mobile phone.

There are two connection methods, each with its own switch and token, you can turn on both:

- **According to USB (recommended)**: Connect the mobile phone to the computer with a data cable and enable USB debugging. It can be opened with a command on the computer without touching the phone. Only monitor on the mobile phone itself, cannot connect to Wi-Fi.
- **Via Wi-Fi or private network**: Turn on in the phone's settings, turned off by default. Computers and mobile phones can be connected in the same Wi-Fi, or in the same private VPN network (a virtual LAN created by a networking tool) without router port forwarding; this is also a way to use MAX remotely.

## Connected via USB (recommended)

Prerequisite: There is adb on the computer, and the mobile phone is in `adb devices`; MAX has been opened at least once (it needs to write the script to the mobile phone).

1. Run on your computer:

   ```
   adb shell sh /sdcard/Android/data/com.hmx.assistant/files/connect-computer.sh
   ```

   It first starts the mobile assistant of MAX (same as "Start with computer", skip if it is already running), then opens the USB mode, and finally prints the connection information, in the form:

   ```json
   {
       "transport": "streamable-http",
       "url": "http://127.0.0.1:8765/mcp",
       "headers": {
           "Authorization": "Bearer <令牌>"
       },
       "token": "<令牌>",
       "port": 8765,
       "forward": "adb forward tcp:8765 tcp:8765",
       "boot": "17"
   }
   ```

2. Transfer port 8765 on the computer to the mobile phone:

   ```
   adb forward tcp:8765 tcp:8765
   ```

3. 在 MCP 客户端里添加一个 Streamable HTTP（也叫「HTTP」）类型的服务器：地址 `http://127.0.0.1:8765/mcp`，请求头 `Authorization: Bearer <令牌>`。配置文件的写法见下面「经 Wi-Fi 或私有网络连接」里的例子，把地址换成 `http://127.0.0.1:8765/mcp` 即可。

If you want to see the connection information later:

```
adb shell cat /sdcard/Android/data/com.hmx.assistant/files/mcp-usb.json
```

After opening:

- There is a permanent message "Computer connection is open" in the notification bar; MAX remains open even after it goes to the background. On the mobile phone, Settings > Connect to Computer will first display "Waiting for computer connection" at the top, and only after receiving the request will display "Computer request received" and the time.
- After **unplugging and unplugging the data cable** (or adb restarting the computer), run `adb forward tcp:8765 tcp:8765` again. The token remains unchanged.
- If you run the command in step 1 when it is already enabled, the token will remain unchanged and the configured client can still be used.
- **Automatically shut down after restarting the phone**, you need to run the command in step 1 again; at this time, the token will be replaced with a new one, and the token in the client configuration must also be replaced.

Turn it off (any one will do. After turning it off, the old token will be invalidated immediately and the connection information file will be deleted; use a new token next time you open it):

```
adb shell sh /sdcard/Android/data/com.hmx.assistant/files/connect-computer.sh off
```

Or turn off "Connect via USB" in your phone's Settings › Connect to Computer › Advanced Settings, or click "Close" on the notification (if the Wi-Fi is on, turn it off as well).

What the script does can also be done directly with commands (wait a second or two after opening for the connection information file to be written):

```
adb shell am start-foreground-service -n com.hmx.assistant/.mcp.McpService -a com.hmx.assistant.mcp.USB_ON
adb shell cat /sdcard/Android/data/com.hmx.assistant/files/mcp-usb.json
adb shell am start-foreground-service -n com.hmx.assistant/.mcp.McpService -a com.hmx.assistant.mcp.USB_OFF
```

## Via Wi-Fi or private network connection

### open

1. Open MAX's Settings › Connect to the computer, select "MCP" › "Wi-Fi / VPN", and click "Turn on network access". Network access is turned off by default, and switching boot will not be turned on automatically.
2. After opening, there will be a permanent message "Computer connection is open" in the notification bar, indicating that MAX is monitoring in the background; "Close" on the notification can be turned off directly.
3. Select an address that the computer can access, then click "Copy Configuration" to add it to the MCP client. The configuration includes the address and token; "View Configuration" is collapsed by default, and when expanded, only the token placeholder is displayed.
4. After the client connects or refreshes the tool, "Computer request received" and the request time appear at the top of the confirmation page.

Access switches, token copying and replacement, remote screen lighting and unlocking are all in "Advanced Settings" and are closed by default. "CLI / Skill" is shared with "MCP" USB / Wi-Fi / VPN connection method selection. "CLI / Skill" only have two steps: installation and connection. connect will verify the connection; the network method uses HTTP root address and token file, and CLI does not require MCP configuration.

The token is encrypted and stored on the phone like the service provider's API Key. Turn off the switch, and the port will be closed (if the USB kind is still open, only the monitoring on the local machine will be left). When the default port 8765 is occupied by other services on the mobile phone, you can change it to (1024–65535) in "Advanced Settings › Listening Port". The change will take effect immediately; `connect` and `adb forward` on the computer are subject to the ports displayed on the mobile phone.

### Connect from computer

- **Same Wi-Fi**: Use the Wi-Fi address in the list (usually `192.168.*.*` or `10.*.*.*`).
- **Private VPN network**: After both the mobile phone and the computer join the same network, use the address of the network in the list (the period from `100.64.*.*` to `100.127.*.*` is commonly used in this type of network).
- When the phone uses mobile data or the other party is a public network address, MAX does not accept the connection.

在 MCP 客户端里添加一个「HTTP」（也叫 Streamable HTTP）类型的服务器，填地址，并加上请求头 `Authorization: Bearer <令牌>`。不同客户端的配置文件写法略有不同，大多是这个样子：

```json
{
  "mcpServers": {
    "mika": {
      "type": "http",
      "url": "http://192.168.1.23:8765/mcp",
      "headers": { "Authorization": "Bearer <令牌>" }
    }
  }
}
```

You can also try it using the command line first (replace the address and token with your own):

```sh
curl -s http://192.168.1.23:8765/mcp \
  -H "Authorization: Bearer <令牌>" \
  -H "Content-Type: application/json" \
  -H "Accept: application/json, text/event-stream" \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"curl","version":"1"}}}'
```

## Self-hosted remote connection

公网远程连接可使用自托管网关：在「MCP → 远程」配对后显式开启访问，复制 HTTPS 配置到支持 Authorization 请求头的客户端。手机主动连接，不需要同一 Wi-Fi 或 VPN。CLI / Skill 也可选择远程，共用手机的局域网访问令牌，由手机鉴权；网关不管理访问令牌，不提供 OAuth 流程。首版为单用户、单设备，部署见[自托管远程 CLI / MCP](dev/remote-mcp.md)。网关终止 HTTPS，可读取转发内容，请使用可信网关。

## Tools

| Tools | Parameters | What to do |
| --- | --- | --- |
| `mika_run_task` | `goal` (required), `conversation`, `"request_id"` (optional) | Give a thing to MAX and return the task number `task_id` immediately. Tasks are recorded in a conversation and can be seen in the conversation list on your phone. If you want to continue talking about the previous thing, bring the `conversation` returned from the previous mission. |
| `mika_task_status` | `task_id` | The current status of the task, the latest progress, what you are waiting for, and the answer when it is completed. |
| `mika_wait_task` | `task_id`, `timeout_s` (optional, default 30, maximum 50) | Wait until the status changes (such as starting to wait for your answer, finishing) or the time is up, and then return to the status. It does not matter if the progress description changes, and we will not go back step by step. |
| `mika_answer` | `task_id`, `text` | Answer the question MAX asked in this quest. |
| `mika_steer_task` | `task_id`, `text` | Append requirements (up to 4000 characters) to the running task, preserving the task ID and context. Returning accepted and message_id does not mean that it has been executed. |
| `mika_cancel_task` | `task_id` | Stop this task. |
| `mika_list_tasks` | `limit` (optional, default 10) | The most recent tasks handed over by the computer, the new ones first. |

The statuses are as follows:

- `starting`: Just handed over the phone, it hasn’t started yet.
- `running`: In progress, with the latest progress notes.
- `queued`: It has not started yet, it is behind the previous task (the tasks in progress at the same time are full, or there are already tasks being done in this conversation), it will start automatically when it is your turn; you can only wait or stop it.
- `paused`: Waiting for a condition, such as the phone is locked, and will automatically continue after unlocking.
- `waiting_for_answer`: MAX asked a question and answered with `mika_answer` (you can also answer on your mobile phone). If no one answers after waiting for too long, MAX will treat it as if there is no answer and continue.
- `waiting_on_phone`: This step can only be handled by people on the mobile phone, such as a step that is left to you to do by yourself. The computer cannot answer the question and can only wait or stop the task; notifications will pop up on the phone as usual.
- `done`: Finished, with answer; `verified` means the answer has been checked.
- `failed`: Not done, with reasons.
- `cancelled`: Stopped.

Phones that support task recovery will list `"request_id"` in the input structure of `mika_run_task`. The caller can first generate and save a lowercase UUID and use it to call `mika_task_status` after discarding the receipt. The same number, target and dialogue parameters can only be started once. Changing targets or dialogues requires a new number. The final state can still be read after the process is restarted, and unfinished tasks will be reported `failed` and `failure_kind=interrupted`. Closed records are retained for 30 days, up to the most recent 1,000 records.

Suggested usage: `mika_run_task` → repeat `mika_wait_task` → encounter `waiting_for_answer` with `mika_answer` → until `done` / `failed` / `cancelled`.

After adding the request, use `mika_task_status` to view the destination of the corresponding `message_id` in `steers`: `received` has been received, `joined` has been added to the context, `not_applied` has not been used before ending or canceling. The action being executed will be completed first, and appending will not undo what has been done. Queuing/pausing, waiting for answer/approval/takeover and final status are all refused to add; remote interruption that is not consumed at the end will not open another task. Do not automatically resend if the response is lost. The old APK tool list does not have `mika_steer_task`, and you need to upgrade your phone App.

## Remotely brighten and unlock the screen

Turn on "Allow remote screen lighting and unlocking" in the phone's Settings › Connect to Computer › Advanced Settings. It is turned off by default. Clients connected through the self-hosted gateway must also turn on "Allow wake-up and unlocking via gateway" on the remote page (off by default), otherwise these three tools will not be visible. A lock screen without a password does not require filling in credentials; PIN or the password must be entered twice and saved in the "Lock Screen Credentials" on this page, and the computer cannot set or read it.

| Tools | Parameters | What to do |
| --- | --- | --- |
| `mika_device_state` | None | Read the bright screen, lock screen, mobile assistant status, and whether to allow remote unlocking. |
| `mika_wake_device` | None | Only wakes up the main screen and does not automatically authenticate. |
| `mika_unlock_device` | None | Wake up and unlock the sliding lock screen, or authenticate with the correct PIN/ password saved on your phone. |

Call `mika_unlock_device` first, return `status: unlocked` and `device.ready: true` before dispatching the task; tasks that are `paused` due to lock screen will automatically continue after the system confirms the unlock. `mika_wake_device` and `awake` only means that the screen has been turned on, but does not mean that it has been unlocked.

- PIN supports 4–16 digits; password supports 4–64 digits of English letters, numbers, spaces, and common ASCII symbols. Pattern lock screen, SIM PIN, unrecognized manufacturer credentials page does not enter, returns `unsupported_keyguard`.
- Entering the PIN/ password requires Android 13 and above: the button will only be sent to the system lock screen. If there are other windows above the lock screen (App displayed on the lock screen, incoming calls, etc.), the system will reject it, and the credentials will not be entered into other App. Android 12 can only unlock swipe or passwordless screen lock.
- It is necessary to complete the mobile phone operation settings first, so that the built-in mobile assistant and accessibility services can run normally. Some mobile phones also need to turn on the switch to allow analog input in the developer options.
- Credentials are encrypted and stored locally and are not sent to models, computers or logs. The interface rejects any parameters, including `pin`, `password`, etc.
- Persist the placeholder before submitting the credentials. After failure, timeout, cancellation or process interruption, subsequent attempts will return `attempt_blocked`. Please check and re-save the credentials on your phone; turning the switch off or restarting App will not clear this protection.
- `disabled` means that it is not allowed on the phone; `helper_unavailable` means that the mobile assistant is not connected; `credential_required` means that the credentials need to be saved on the phone; `unlock_failed` means that the system has not confirmed the unlocking and will not regard successful key injection as successful unlocking.
- Remote boot MAX before first unlock after reboot is not supported. After restarting, please unlock it yourself first. The system lock screen configuration is not changed here, and the payment or confirmation in the task is not released.

## Safety

- **Close by default**, monitor only after turning it on; stop immediately after turning it off.
- **USB method only monitors on the local machine (127.0.0.1)**. Wi-Fi cannot be connected to other networks. The computer forwards it through the port of adb. Other App on the mobile phone can also connect to the local port, so the token is still required, and the token of USB only recognizes connections from the local machine.
- **Only the computer can open the USB mode and get its token**: The service of MAX only accepts callers with `INTERACT_ACROSS_USERS_FULL` permissions, adb shell have it, but ordinary App cannot get it (this permission cannot be granted to other App using adb). The token is written in the external file directory of MAX (`/sdcard/Android/data/com.hmx.assistant/files/mcp-usb.json`). Starting from Android 11, other App cannot read this directory, only MAX and adb shell can read it.
- **Every request comes with a token**. The token is a 32-byte random number that is compared in constant time; if the same address is incorrect five times within a minute, it will be blocked for one minute.
- **Do not accept requests from browsers**: Request headers with `Origin` will be rejected. Web pages cannot access this port through your browser.
- **Only accept private networks**: Both ends must be LAN, private [[0]]] network or the address of this machine. The connection from the public network address will be disconnected on the spot.
- **Spending money and confirmation can only be done on the mobile phone**: Among the tasks assigned by the computer, payment and operations that require your consent will never be executed, regardless of whether the "autonomous mode" is turned on or not; the step that is left to you to handle can only be processed on the mobile phone. `mika_answer` can only answer questions, not these.
- **Only touch tasks handed over by the computer**: The computer cannot see or stop the tasks you initiate on your mobile phone; the conversation numbers opened by the computer have a fixed prefix and cannot connect to the conversations on your mobile phone.
- The record of each run indicates that it was initiated by the computer (MCP).
- The transmission is in clear text HTTP, which is only suitable for use in networks you trust; do not send the token to others, and "change it" if you suspect it has been leaked.

## When no longer needed

- **No address in the list**: The phone is not connected to Wi-Fi, nor is it connected to the private VPN network.
- **Status reads "Failed to open"**: The port may be occupied by other App; turn it off and try opening it again.
- **USB script prompt file does not exist**: Open MAX first, wait a few seconds and try again; if it still does not exist, the MAX version on the mobile phone does not have this function.
- **Unable to connect via USB** (`curl` reports that the connection is refused or disconnected): Run `adb forward tcp:8765 tcp:8765` again; if the phone has been restarted, run the open command again.
- **Port 8765 on the computer is occupied by another program** (forwarding report `cannot bind`, or content other than MAX is returned after connection): Change a free port on the computer, such as `adb forward tcp:18765 tcp:8765`, and then change the address in the configuration to `http://127.0.0.1:18765/mcp`. There is no need to change it on the mobile phone.
- **Return 429**: The wrong token with the same address has been tried too many times, please wait a minute and try again. After USB, all the local ports on the mobile phone are considered to have the same address.
- **Computer cannot connect**: Make sure both sides are on the same network; some Wi-Fi (such as guest network) do not allow devices to access each other.
- **The task did not start** (an error will be reported when submitting the task, or it will become `failed` after two minutes): Open MAX on your phone and try again. Android sometimes doesn't let App in the background start working on its own, but it will be fine after opening MAX.
- **The task has always been `paused`**: Most likely the phone screen is locked. Unlock the phone first, or call `mika_unlock_device` when the phone has allowed remote unlocking; just calling the bright screen may not unlock the screen.
