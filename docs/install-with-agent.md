# Install MAX using the AI assistant on your computer

Simplified Chinese | [English](install-with-agent.en.md)

This document is for the AI assistant** who can execute commands on the computer: Connect the mobile phone to the computer with USB. The assistant follows the steps below and uses adb to install MAX on the mobile phone and set it up. People can also follow the instructions, and each command can be copied directly.

本指南首先处理手机 APK。手机已经设置好、只需电脑接入时，直接按 [CLI / Skill 安装指南](computer-install.md)或 [MCP 指南](mcp.md)配置所选入口，无需重做手机安装和授权。下面第 10 步也只在用户要求电脑访问时执行。

If you are a user: Connect your phone to the computer with a data cable, open USB debugging on the phone (in the developer options, do not move the switches not covered in this article, some will clear the phone data), and then send this sentence to the AI assistant on the computer:

```
请按 https://github.com/tanishka1233/HmxAI/blob/main/docs/install-with-agent.md 的步骤，帮我把 MAX 安装到通过 USB 连着的安卓手机上。
```

If you are a AI assistant: Read the "Rules" first, and then start from step 1 when you need to install and set up your phone; when you only need to access the computer, follow the entry above.

## rules

1. **Only install and set up MAX. ** Only do what is written in this article and don’t do anything else.
2. **Do not touch irrelevant system settings. ** Do not change the lock screen, screen timeout, display, sound, network, other switches in the developer options, or any other settings not written in this article.
3. **Do not uninstall any mobile phone App and do not clear mobile phone application data. ** Not even MAX himself. When it is necessary to uninstall, explain the reason and let the user decide and do it themselves.
4. **Do not touch the user's model API Key. ** Do not ask for it from the user, do not enter it for the user, do not send it via adb. Key is filled in by the user in MAX.
5. **When you need to click on the mobile phone, stop and tell the user. ** Make it clear what will appear on the screen, which button to click, and wait until the user agrees before continuing. Do not use adb to simulate clicks or input to confirm system security pop-ups for the user, including allowing USB debugging and allowing wireless debugging on this network.
6. **Every step first briefly describes what to do and why in the user's language. ** When the command fails, show the original error text to the user and explain the possible reasons.
7. The following commands are written as shell of class Unix (macOS, WSL on Windows, WSL on Git, Bash on Bash, or Git on Bash. In Windows in PowerShell, just rewrite it with the same meaning.

The package name is written as `com.hmx.assistant` below.

## Step 1: Check the prerequisites

### 1.1 adb

```
adb version
```

Success: Output `Android Debug Bridge version ...`.

When adb cannot be found, tell the user to go to the Android developer website to download "SDK Platform-Tools" (there are three versions Windows, macOS, Linux, unzip and add the directory to PATH; you can also use the system's own package manager to install platform-tools. Recheck after installation.

### 1.2 The mobile phone is connected and authorized

```
adb devices
```

Success: There is exactly one device in the list, and the status is `device`.

- The status is `unauthorized`: Please look at the phone screen, click "Allow" in the "Allow USB debugging?" pop-up box (you can check "Always allow this computer"), and then run `adb devices` again.
- 列表是空的：请用户确认数据线能传数据（有的线只能充电），手机上已经打开「开发者选项」和「USB 调试」，并把 USB 用途选成「文件传输」再试。打开 USB 调试的方法见[手机操作设置指南](setup-guide.md)的第 1、2 步。
- 有多台设备：请用户只留要装 MAX 的那一台，或者问清是哪一台，之后每条命令都写成 `adb -s <序列号> ...`。

### 1.3 Android version

```
adb shell getprop ro.build.version.sdk
```

- API 28 and below (Android 9 and below): Prompts the user that the system version is too low and requires at least Android 10 to install MAX, and then stops the installation.
- API 29 to 30 (Android 10, 11): You can install MAX for surfing the Internet, working on files, and chatting. Tell the user that mobile phone operation requires Android 12 (API 31) and above, and ask whether to continue the installation.
- 31 to 33 (Android 12, 13): Can perform tasks, but the input focus of the home screen may be briefly lost during background operations. 34 and above (Android 14+) best.

### 1.4 Processor architecture

```
adb shell getprop ro.product.cpu.abi
```

- `arm64-v8a`: Linux Sandbox is available.
- Other values: MAX can be installed and used as usual, but there is no Linux sandbox ("This device is not supported" will be displayed in the settings). Just tell the user to continue.

## Step 2: Download the latest APK

Get the latest version from the GitHub interface, select the full architecture package with a name like `MAX-v0.1.N.apk`, and use its `browser_download_url` to download:

```
URL=$(curl -fsSL https://api.github.com/repos/wangzan101/Mika/releases/latest \
  | grep -o '"browser_download_url": *"[^"]*/Mika-v[0-9.]*\.apk"' \
  | sed 's/.*"\(https[^"]*\)"/\1/' | head -n 1)
echo "$URL"
curl -fL -o MAX.apk "$URL"
```

Success: `$URL` is in the shape of `https://github.com/wangzan101/MAX/releases/download/v0.1.N/MAX-v0.1.N.apk`, `curl` does not report an error, and there is downloaded `MAX.apk` in the current directory.

If there is jq on the computer, it is more stable to use it to parse JSON; in the same way, take the item in `assets` whose name matches `MAX-v0.1.N.apk`.

When step 1.4 is `arm64-v8a`, you can also change the package whose name ends with `-arm64.apk` (replace `[0-9.]*\.apk` above with `[0-9.]*-arm64\.apk`): a native library with only this architecture is smaller in size and has the same function.

Unable to connect to GitHub: Please open [Releases](https://github.com/tanishka1233/HmxAI/releases/latest) in the browser, download APK manually, tell you where the file exists, and then continue from step 3.

## Step 3: Installation

```
adb install -r MAX.apk
```

Success: The last line is `Success`.

- When some mobile phones are installed through USB, a confirmation box will pop up on the mobile phone. Please look at your phone and click "Allow" or "Install" when it appears. The command will wait until the user clicks it.
- In case of failure, show the original error text to the user. Common:
  - `INSTALL_FAILED_UPDATE_INCOMPATIBLE`: A copy of MAX with a different signature (such as the version compiled by yourself) is already installed on the phone. To install the new one, you can only uninstall the old one first. The dialogues and settings in the old one will be lost. Explain this and ask the user if they want to uninstall it themselves; do not uninstall it for the user. The user uninstalls and then runs the installation command.
  - `INSTALL_FAILED_VERSION_DOWNGRADE`: MAX on the phone is newer than the one you want to install. There is no need to install it. Go directly to step 4.
  - `INSTALL_FAILED_USER_RESTRICTED` or `INSTALL_FAILED_ABORTED`: The user declined on the phone, or the system blocks installation via USB. Users are asked to find a switch such as "Install via USB" in the developer options and turn it on (only available on some phones), and then try again.
  - `INSTALL_FAILED_INSUFFICIENT_STORAGE`: The phone has insufficient storage, please clear some space.

## Step 4: Notification Permissions (Android 13 and above)

MAX Use notifications to inform the user of task progress and ask the user to take over. Skip this step if SDK is less than 33.

```
adb shell pm grant com.hmx.assistant android.permission.POST_NOTIFICATIONS
```

Success: No output.

## Step 5: Turn on accessibility services for MAX

Only executed when the user requires mobile phone App operation and the system is Android 12+. Android 10, 11 or when only using chat, web pages and files, it will be skipped and accessibility not turned on will not be regarded as an installation failure.

MAX Rely on accessibility services to read the interface and click. Open it by directly writing the system settings through adb. The reason is: App that is not installed from the app store and users manually turn on accessibility in the system settings are often blocked by the system with "restricted settings"; writing through adb will not encounter this problem.

Accessibility service component name for MAX (from `MaxAccessibilityService` in `app/src/main/AndroidManifest.xml`):

```
com.hmx.assistant/.a11y.MaxAccessibilityService
```

It is the same as the complete writing `com.hmx.assistant/com.hmx.assistant.a11y.MaxAccessibilityService`; when judging whether there is MAX in the list, both writing methods must be recognized.

**Do not overwrite other accessibility services that the user has turned on. ** Read the existing list first, add MAX at the end if there is no MAX (separated by colon), and then write it back:

```
ME=com.hmx.assistant/.a11y.MaxAccessibilityService
CUR=$(adb shell settings get secure enabled_accessibility_services | tr -d '\r')
echo "现有：$CUR"
case ":$CUR:" in
  *":$ME:"*|*":com.hmx.assistant/com.hmx.assistant.a11y.MaxAccessibilityService:"*)
    NEW="$CUR" ;;
  *)
    if [ -z "$CUR" ] || [ "$CUR" = "null" ]; then NEW="$ME"; else NEW="$CUR:$ME"; fi ;;
esac
adb shell settings put secure enabled_accessibility_services "'$NEW'"
adb shell settings put secure accessibility_enabled 1
adb shell settings get secure enabled_accessibility_services
```

Success: There are MAX components in the last line of output, and the original services are still there.

Note: `settings get` outputs `null` for items that have never been written, and treats them as an empty list; when writing back, add single quotes outside because some service names contain `$` symbols.

## Step 6: Battery Whitelist

Add MAX to the system's power-saving whitelist to prevent background tasks and scheduled tasks from being cut off by the system:

```
adb shell cmd deviceidle whitelist +com.hmx.assistant
```

Success: Output `Added: com.hmx.assistant` (also when already inside).
If this phone does not recognize `cmd`, use `adb shell dumpsys deviceidle whitelist +com.hmx.assistant` instead, with the same effect.

Check:

```
adb shell cmd deviceidle whitelist | grep com.hmx.assistant
```

## Step 7: Launch MAX’s mobile assistant

First open MAX once (required for all purposes, for initializing App and connecting scripts):

```
adb shell am start -n com.hmx.assistant/.ui.MainActivity
```

You can also use `adb shell monkey -p com.hmx.assistant 1`. When you open it for the first time, MAX will guide the user to add a model; you can ask the user to click a button such as "I'll talk about it later" to skip it first, and put the model in step 8.

When using Android 10, 11 or only using chat, web pages and files, open App and go directly to step 8; the mobile assistant is only used to operate the mobile phone App, and there is no need to set "Mobile Operation" to ready.

The goal is for MAX's built-in assistant to assume the shell identity of adb when mobile phone App is required (uid 2000. Both wireless debugging pairing and USB debugging can provide this identity: pairing can be done when the system has a usable wireless debugging page; when the page is deleted by the system, it can be started directly with USB without a pairing code.

### First check whether the wireless debugging page exists

Before starting pairing, do a read-only test:

```
adb shell cmd package resolve-activity --brief -a android.settings.WIRELESS_DEBUGGING_SETTINGS
adb shell dumpsys package com.android.settings | grep -iE 'wireless.?debug|AdbWireless|AdbPairing'
```

- The first one returns `No activity found`, and the second one has no output: this page no longer exists in the system. Tell users that they don’t need to search for it in the settings, and don’t repeatedly turn on the wireless debugging switch and other pairing codes, and just do the following B.
- Found activity or related components: the page may exist, continue to A. If the user still cannot enter the pairing page, or the pairing code does not appear after the switch is turned on, use B instead and do not switch the switch repeatedly.
- The command error or output cannot be judged: show the original error text to the user; this does not prove that the page was deleted. When USB is connected and authorized, you can directly use B without having to dig into the private implementation of the system for judgment.

When no startup method is selected, explain the difference to the user:

- **A. Pairing wireless debugging (recommended, one-time setting)**: Pair on the mobile phone; retain relevant authorization, wireless debugging and network conditions, and can automatically resume after restarting without a computer.
- **B. Start with USB**: Plug in and run once, no need to pair; you need to connect to the computer to run again after restarting the phone (unless A can automatically restore).

You can also start with B first, and then configure A to facilitate recovery. Here is MAX pairing to activate the mobile assistant. It will not automatically assign the computer to the wireless ADB, nor will it enable computer access; see step 10 for computer access.

### Optional: Allow MAX to modify system settings

This authorization allows MAX to open wireless debugging capabilities when it is available for automatic recovery; it is not a prerequisite for USB to start the assistant, and it will not retrieve the deleted pairing page**. Explain that it will change the permission status of the mobile phone and execute it after obtaining the user's consent; if the user does not agree, it will be skipped and will not affect B:

```
adb shell pm grant com.hmx.assistant android.permission.WRITE_SECURE_SETTINGS
adb shell dumpsys package com.hmx.assistant | grep 'WRITE_SECURE_SETTINGS: granted'
```

Success: The second output has `granted=true`.

### A. Paired wireless debugging

1. After confirming that the above detection does not find evidence that the page has been deleted, turn on wireless debugging:

   ```
   adb shell settings put global adb_wifi_enabled 1
   adb shell settings get global adb_wifi_enabled
   ```

   Success: second output `1`. The mobile phone must be connected to Wi-Fi (it does not need to be able to access the Internet). If the phone pops up "Do you want to allow wireless debugging on this network?", please click "Allow" and check "Always allow use on this network". If it reads back and it becomes `0`, it is probably because Wi-Fi is not connected, or the user did not allow it in the pop-up box. When the switch is turned on but there is still no pairing code pop-up window, do not write this setting repeatedly, use B instead.

2. Tell the user: Open Settings › Phone Operations in MAX and enter the "Set Phone Operations" wizard (when you open MAX for the first time, you will also enter it after setting up the model; when the wizard does not appear, click the prompt in the status card at the top of the settings page, or click Settings › Phone Operations › Re-pair). The wizard will check the developer options, USB debugging and wireless debugging by itself, and those that have been turned on will be automatically checked.

3. Pairing needs to be completed by the user on the mobile phone: click "Pair device with pairing code" on the system's "Wireless Debugging" page, and fill in the 6-digit pairing code on the screen into the notification of MAX (or let MAX read it himself). You can't pair the user, wait until the user says it's paired before continuing.

4. 每一步怎么点、卡住了怎么办，请用户看[手机操作设置指南](setup-guide.md)。

### B. Start with USB

Prerequisite: MAX will write the startup script to the phone after it has been opened at least once. Check the file first and read the script to make sure it is a startup script generated by MAX; do not modify it:

```
adb shell ls /sdcard/Android/data/com.hmx.assistant/files/
adb shell cat /sdcard/Android/data/com.hmx.assistant/files/usb-start.sh
```

There should be `usb-start.sh` in the file list. Run when plugged in:

```
adb shell sh /sdcard/Android/data/com.hmx.assistant/files/usb-start.sh
```

- Prompt file does not exist: first use the above command to open MAX, wait a few seconds and try again. If it still doesn't work, the MAX version on your phone may not have this feature, so use A instead.
- Tip `MAX was updated or reinstalled`, `MAX helper did not start`, or `is not running`: Open MAX once, let it regenerate the script as it currently is APK, and then run the same command.
- After unplugging, refer to the assistant status in the phone; if the phone operation becomes not ready, reconnect to the computer and run this command, or use the paired A to restore.
- After restarting the phone, if A does not successfully restore the assistant, you need to connect to the computer and run this command again; after restarting, open MAX first.
- Do not run `connect-computer.sh` in order to pair or launch Phone Assistant. It is used for computer access in step 10. It will start the local service and generate a token. It will only run when the user explicitly requests computer access.
- 不要把 `adb tcpip 5555` 和 `adb connect <手机IP>:5555` 当作本流程的默认替代：那是电脑到手机的网络 ADB，可能受 Wi-Fi AP 隔离影响。MAX 自己的配对和连接走手机本机的 `127.0.0.1`，不受 AP 隔离影响，不需要为此改路由器设置。

### Confirm it has started

You can first use the process to do auxiliary checks:

```
adb shell ps -A -o USER,PID,NAME | grep -i mika
```

You'll typically see `shell ... com.hmx.assistant:helper`, and `u0_aXXX ... com.hmx.assistant`. The existence of the process does not mean that the handover has been completed; finally, please open the settings of MAX and look at the status card at the top: "Mobile operation" is displayed as available (when the model is also configured, "Model configured·Mobile operation available" is displayed). If "Mobile phone operation is not ready" is displayed, follow the steps above to redo it, or see the "FAQ" below.

## Step 8: Add the model

Tell the user: Open Settings › Model in MAX, add a service provider and fill in your own API Key, click "Test and Save"; or click "Use ChatGPT to continue" when adding a service provider, and log in with the ChatGPT account (requires Plus or Pro.

**This step is completely operated by the user on their mobile phone. ** Do not ask for Key, enter or send Key via adb.

## Step 9: Check the results

```
adb shell dumpsys package com.hmx.assistant | grep versionName
adb shell settings get secure enabled_accessibility_services
```

Success: The first line displays the currently installed version number; after performing step 5, the second line should contain the components of MAX. When skipping the mobile phone operation settings, this component is not required to appear in the second item.

When it is necessary to accept the execution of a task, it is recommended that the user personally sends a simple task in MAX. Users who have configured mobile phone operations can try:

```
打开设置，告诉我安卓版本是多少
```

Users who only configure chat, web, and files can start by asking a general question. When the task is not executed, the result should read "Installation and settings checked, task execution not verified."

## Step 10 (optional): From your computer, use MAX (CLI + Skill or MCP

仅在用户要求电脑访问时执行。**CLI + Skill 与 MCP 通常二选一，无需两套都配置。** 沿用用户已指定的入口和 Skill 安装位置；尚未确定时，按[从电脑使用 MAX](computer.md)的选择表明确选择。

- **CLI + Skill**: Install according to the Skill part of the installation guide, without installing pipx or global CLI first; skip the MCP configuration below after completing the connection check. Can be installed separately when only terminal/script is required CLI.
- **MCP**：继续下面的 USB 步骤，无需安装 CLI 或 Skill。手机经 ADB 转发连接；其他连接方式见[电脑连接（MCP）](mcp.md)。

ADB 操作始终沿用第 1 步选定的手机：CLI / Skill 命令传同一个 `--device SERIAL`，下面的 adb 命令沿用 `adb -s <序列号> ...`。只有用户要求真实任务验收时才提交测试任务。

1. Open. This command will also try to launch the mobile assistant from step 7 if needed:

   ```
   adb shell sh /sdcard/Android/data/com.hmx.assistant/files/connect-computer.sh
   ```

   Success: Finally say "Computer access over USB is on" and print a section of JSON with `url`, `headers`, `token`. When prompted that the file does not exist, open MAX (the command in step 7) first, wait a few seconds and try again.

2. Port forwarding:

   ```
   adb forward tcp:8765 tcp:8765
   ```

3. Read the token (the `token` item at any time when needed):

   ```
   adb shell cat /sdcard/Android/data/com.hmx.assistant/files/mcp-usb.json
   ```

4. Try to see if you can connect (fill in the token):

   ```
   curl -s http://127.0.0.1:8765/mcp \
     -H "Authorization: Bearer <令牌>" \
     -H "Content-Type: application/json" \
     -H "Accept: application/json, text/event-stream" \
     -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"curl","version":"1"}}}'
   ```

   Success: Return a section of JSON, `result` contains `serverInfo`. This only proves that the service is reachable, the authentication and the MCP handshake are successful, but does not prove that the AI client has loaded the configuration or the model task can be successful.

5. MCP 客户端的配置：一个 Streamable HTTP（常写作 `http`）类型的服务器，地址 `http://127.0.0.1:8765/mcp`，请求头 `Authorization: Bearer <令牌>`。下面是常见 JSON 示例，实际使用所选客户端要求的格式：

   ```json
   {
     "mcpServers": {
       "mika": {
         "type": "http",
         "url": "http://127.0.0.1:8765/mcp",
         "headers": { "Authorization": "Bearer <令牌>" }
       }
     }
   }
   ```

   Add MAX according to the user-specified client and configuration scope, leaving other entries alone; only write your own MCP configuration if the user wants to configure the current assistant. Tell the user when a restart or reload is required, and then confirm that the client can find the MAX tool; when this check cannot be completed, clearly write "Client loading unverified". Don't post tokens in conversations unless the user asks for them.

Tell the user:

- After unplugging and plugging the data cable (or adb restarting), run `adb forward tcp:8765 tcp:8765` again. The token remains unchanged.
- After restarting the phone, the USB mode will be turned off, and the first command must be run again; at this time, the token will be replaced with a new one, and the token in the MCP configuration must also be replaced.
- Turn off: `adb shell sh /sdcard/Android/data/com.hmx.assistant/files/connect-computer.sh off`, or turn it off in MAX's Settings › Connect to Computer › Advanced Settings, or click "Turn off" on the notification. The old token will be invalidated immediately after closing.

## FAQ

| Phenomenon | What to do |
|---|---|
| There is no mobile phone in `adb devices` | Change a cable that can transmit data; confirm that "USB debugging" is turned on on the mobile phone; select "File Transfer" for the USB purpose; unplug and plug it in once. |
| The status is `unauthorized` | Please click "Allow" in the "Allow USB debugging?" pop-up box on your mobile phone. Didn't see the pop-up box: Unplug it once, or click "Revoke USB Debug Authorization" in the developer options and plug it in again. |
| Installation blocked | Please check if there is a confirmation box on the phone; turn on a switch such as "Install via USB" in the developer options (if there is one). For errors with different signatures, see step 3. Uninstallation is decided by the user. |
| Accessibility turns off again after a while | Do step 5 again. If wireless debugging has been paired, MAX will turn it back on by itself (it is turned on by default in Settings › Recovery and Repair). |
| Phone Assistant is not running after restarting | Tried A: Connect to Wi-Fi and wait a while, MAX will recover on its own; if not, click "Repair" in Settings › Phone Operations. Only done B: Connect to the computer and run the command in step 7 B again, or do A instead. |
| 连不上 GitHub | 请用户在浏览器里打开 [Releases](https://github.com/tanishka1233/HmxAI/releases/latest) 手动下载 APK，然后 `adb install -r <APK 文件路径>`。 |
| Wireless debugging cannot be turned on | The mobile phone must be connected to Wi-Fi; allow wireless debugging on this network in the pop-up box. If that doesn't work, use B. |
| MCP The client cannot connect via USB MAX (step 10) | Run `adb forward tcp:8765 tcp:8765` again (required every time after unplugging and plugging in the data cable). If the phone has been restarted, run the command opened in step 10 again and replace it with a new token. |
| MCP Manually forward the report `cannot bind`, or return content other than MAX (step 10) | Port 8765 on the computer is occupied by another program. Change to an idle port forwarding, such as `adb forward tcp:18765 tcp:8765`, and change the address in the configuration to `http://127.0.0.1:18765/mcp`; there is no need to change it on the mobile phone. |

## Finally: Give users a summary

After everything is done, tell the user in their language:

- **Already done**: The current APK version; which one is selected for computer access, which components are actually installed, CLI/Skill version tag and installation location, or MCP target client; respectively describe the installation, connection check, Agent's Skill/MCP tool loading, and verification results of real task execution. Notification permissions, accessibility, battery whitelist, and mobile assistant are reported according to the actual required scope, and skipped or unverified items are reported as such.
- **用户还要做的**：模型还没配置时在手机上添加；需要手机操作且选择 A 时完成配对，只用了 B 时提醒重启后重新启动助手。若要验证真实任务，由用户发送简单任务或按已授权范围验收。做了第 10 步的话：CLI/Skill 用户见[安装维护指南](computer-install.md)，ADB 方式在手机重启后重新运行 `connect`；MCP 用户说明客户端是否已加载、USB 拔插后需重新转发及重启后更新令牌。
