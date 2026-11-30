# Set up phone operation: step by step

Simplified Chinese | [English](setup-guide.en.md)

This guide walks you through "setting up phone operations" in MAX. No need to be technical, just follow these instructions, it takes about 3 to 5 minutes.

## Learn about it first

- **What you need**: A mobile phone with Android 12 and above (Android 11 can install MAX, but cannot operate App; Android 14 and above is recommended), connected to any Wi-Fi (it doesn’t need to be able to access the Internet, just be connected).
- **Why this step**: MAX Click App on an invisible "background screen" for you, and you can still use your own screen. To do this, MAX need to borrow the "wireless debugging" that comes with Android to activate a built-in assistant.
- **All done on your mobile phone**: No computer or data cable required.
- **Only do it once**: After pairing once, MAX will connect by itself; even if the system turns off wireless debugging in the future, MAX will turn it back on with your permission.
- **Can be used without setting up**: Searching information on the Internet, processing files, and chatting will not be affected; it is only needed when operating the mobile phone App.

> The path written below is based on the original Android system. Some mobile phone menus have different names or locations. If you can't find it, you can search for keywords in the search box at the top of the system settings (such as "version number", "developer options" and "wireless debugging").

## Where to open the wizard

- When you open MAX for the first time, the last step after configuring the model is to "set up mobile phone operation".
- It doesn't matter if you clicked "I'll talk about it later" at that time: open the settings of MAX and click on the prompt in the status card to enter; or go to Settings › Phone Operations › Re-pairing.
- When the task requires the use of a mobile phone but has not been set up, a line of prompts will also appear in the dialogue, just click "Go to settings".

The guide is a numbered list of six steps. **It will automatically check after completing one step**. MAX will check the system switch by itself. Generally, there is no need to click "Next". The current step will light up with a button. Clicking it will jump directly to the corresponding settings page in the system; when finished, just press the return key to return to MAX.

Some mobile phones cannot read these switches, or cannot read them accurately: they are obviously turned on, but MAX still stops at this step. At this time, just click "I have opened it, next step" below this step to continue. The wizard will not get you stuck. In the end, the pairing and connection are successful: if it is connected, it is set up. You can click on the steps that have been checked to go back and redo them.

<!-- 截图：「设置手机操作」向导的六步清单 -->

---

## Step 1: Open Developer Options

**In MAX**: Click "Open About Phone".

**In the system**:

1. Go to Settings › About Phone.
2. Scroll down all the way and find "Version Number".
3. **Click "Version Number" 7 times in quick succession**. In the middle, you will be prompted "Click a few more times to enter developer mode"; if the phone has a lock screen password, you will be asked to enter the password once.
4. It would be nice to see "You are in developer mode" (or similar prompt).

<!-- 截图：关于手机页面里的「版本号」 -->

**How ​​to know if it is successful**: Go back to MAX, step 1 shows "Opened" and check it.

**FAQ**:

- Can't find "version number": Some mobile phones put it in "Software Information" or "Version Information" in "About Phone". You can also search for "version number" in settings.
- No response after clicking: Click continuously and don’t pause for too long.
- Prompt "Already in developer mode": It means it has been opened before, just return to MAX.
- It's obviously opened, but MAX still stops at this step: click "I've opened it, next step" to continue.

## Step 2: Turn on USB debugging

> Note: In the developer options, do not touch any switches that are not covered in this guide. When setting up, you only need to turn on "USB Debugging" in this step and "Wireless Debugging" in step 4. Some switches will clear phone data, such as "Start device with 16KB page size". Turning it on on some phones will require clearing all data. When you see a prompt asking to clear data, reformat, or restore factory settings, click "Cancel" instead of "Clear All Data."

**In MAX**: Click "Open Developer Options".

**In the system**:

1. Go to Settings › System › Developer Options (MAX will take you directly there).
2. Scroll down to find "USB Debugging" and turn on the switch.
3. When the message "Allow USB debugging?" pops up, click "OK".

<!-- 截图：开发者选项里的「USB 调试」开关 -->

**No need to plug in data cable**. The purpose of turning it on is: after pairing, Wi-Fi, MAX can continue to operate the phone even if Wi-Fi is disconnected.

**How ​​to know if it is successful**: Go back to MAX and check step 2.

**FAQ**:

- Can't find "Developer Options": The original version of Android is in Settings › System; some phones are in "More Settings" and "Other Settings". Searching for "Developer Options" in settings is the fastest.
- Please **keep it on** USB for debugging in the future. After turning it off, the phone operation will stop.
- It's obviously opened, but MAX still stops at this step: click "I've opened it, next step" to continue.

## Step 3: Turn on accessibility for MAX (recommended to skip first)

**Suggestion: Just click "Skip (MAX will open by itself after pairing)"**, it is the button at the top of this step.

Why it is recommended to skip:

- After pairing is completed, MAX will turn on its accessibility service by itself ("Turn on accessibility for me" in Settings › Recovery and Repair is turned on by default), and you don't have to go to the system to find it.
- Opening it yourself can easily get stuck: If MAX is not installed from the app store (such as an installation package downloaded from the web), Android will mark accessibility as "restricted settings" and will not allow you to open it directly. If you open it yourself after pairing with MAX, you will not encounter this restriction.

There's only one price for skipping: you have to fill in a 6-digit pairing code yourself in the next step of pairing (it's very simple, see step 5).

<!-- 截图：无障碍一步的「跳过(配对后 MAX 会自己打开)」按钮 -->

**If you have already turned on accessibility**: This step will be automatically checked, and MAX will read the pairing code by itself during pairing, which saves trouble.

**If you must turn it on manually now**: Click "Go to Accessibility Settings", find MAX in the list, turn on the switch and confirm. If the switch is grayed out or prompts "Restricted Settings":

1. First go back to MAX and click "Can't open? First go to the application information to allow restricted settings" (or go to Settings › Applications › MAX yourself.
2. Click ⋮ (three dots) in the upper right corner of the "Application Information" page, select "Allow restricted settings", and follow the prompts to confirm.
3. Go back to accessibility settings and turn on MAX.

<!-- 截图：应用信息右上角 ⋮ 菜单里的「允许受限制的设置」 -->

> Note: ⋮ The "Allow restricted settings" in the menu will only appear after you have tried to open it once and have it blocked by the system.

If the system prompts "The application blocks the permission request" when opening: first close other App floating windows or bubbles (such as chat bubbles, floating balls) and try again.

## Step 4: Turn on wireless debugging

**First make sure your phone is connected to Wi-Fi** (you don’t need to be able to access the Internet).

**In MAX**: Click "Open Developer Options".

**In the system**:

1. Find "Wireless Debugging" in the developer options and turn on the **switch** on the right side of it.
2. When the system asks "Do you want to allow wireless debugging on this network?": **Check "Always allow use of this network"**, and then click "Allow". After checking it, you can turn on wireless debugging by yourself on Wi-Fi MAX in the future.

<!-- 截图：开发者选项里的「无线调试」 -->
<!-- 截图：「允许无线调试」弹框和「始终允许使用此网络」勾选框 -->

**How ​​to know if it is successful**: Go back to MAX and check step 4.

**FAQ**:

- After the switch is turned on, it turns off again: most likely it is not connected to Wi-Fi, or you did not click "Allow" in the pop-up box. Connect Wi-Fi and open it again.
- The switch is clearly on, but MAX still stops at this step: Some mobile phones cannot read this switch, click "I have already turned it on, next step" to continue.
- 开发者选项里根本没有「无线调试」：点这一步里的「找不到无线调试？」，改用电脑启动（见下文[另一种办法](#另一种办法用电脑启动usb-数据线)）。

## Step 5: Pair with code

**Let’s talk about the most error-prone point first**: The pairing code is only valid when the system’s pairing window is open. **As soon as the window is closed (switch to another App, press return, lock screen), this code will be invalid**. So please stay on the pairing window when filling in the code and do not switch to App.

**Before you start**: MAX At this step, you will be asked for permission to "send notifications", please click "Allow" - when there is no accessibility, the pairing code will be filled in the notification of MAX. When notifications are not turned on, the most conspicuous button in this step is to turn them on first:

- MAX is not allowed to send notifications: The wizard says "The pairing code needs to be filled in the notification. Please allow MAX to send notifications first." Click "Allow Notifications".
- It is allowed, but MAX's "Pairing" notifications are turned off: Click "Turn on "Pairing" notifications" and turn it on in the system's notification settings.
- The "pairing" notification has been adjusted not to pop up: the wizard will remind you, click "Open" and turn on "Pop up on screen"; it doesn't matter if you don't open it, you can still fill in the notification bar by pulling down.

**In MAX**: Click "Go to Wireless Debugging".

**In the system**:

1. MAX will take you to Developer Options and mark the "Wireless Debugging" line. **Click on the words "Wireless Debugging"** (not the switch) to enter its page.
2. Click "Pair device using pairing code".
3. A window pops up on the screen, which contains the **6-digit pairing code** and "IP address and port".

<!-- 截图：无线调试页面里的「使用配对码配对设备」 -->
<!-- 截图：显示 6 位配对码的配对窗口 -->

There are two situations below:

### Case A: Accessibility is already on - nothing to do

MAX's wizard will display a green prompt "Wait a few seconds after seeing the pairing code, MAX will read it out by itself and complete the pairing." Stop on the pairing window and wait a few seconds. MAX will read out the pairing code and complete the pairing, and the window will close by itself.

Some mobile phones will suspend the accessibility of MAX as soon as they enter the system settings. At this time, MAX cannot read the code. After waiting for a few seconds and no response, just pull down from the top of the screen and fill in the 6-digit number in the "Enter Pairing Code" in the notification bar MAX (the filling method is the same as the situation below B), and the pairing window will not close.

### Situation B: Accessibility is not enabled (step 3 is skipped) - fill in the code in the notification

This step in the wizard will draw three small steps: ① Click "Pair the device using the pairing code" ② A notification of MAX pops up at the top of the screen; if you don't see it, pull down the notification bar ③ Click "Fill in the pairing code" and enter the 6-digit number. Specifically:

1. **Don't leave the pairing window**, write down the 6 digits.
2. As soon as the pairing window comes out, a MAX notification "Enter pairing code" will pop up at the top of the screen. Below it says "Fill in the 6-digit number on the screen here without leaving the pairing window." If no one fills it, it will play again after a while, up to three times.
   - If the notification doesn't pop up, or it disappears after a flash: **Pull down from the top of the screen** to open the notification bar and you can see it. Pulling down the notification bar will not close the pairing window.
3. Click "Fill in the matching code" on the notification, and an input box with "6 digits" will appear.
4. Fill in the 6 digits and click Send (the arrow to the right of the input box). It doesn't matter if it has spaces, dashes, or full-width numbers.
5. The notification changes to "Pairing...", a few seconds later it changes to "Pairing successful", and disappears after a while.

<!-- 截图：通知栏里 MAX 的「输入配对码」通知和输入框 -->

**Tips**:

- Allow MAX to send notifications first. If not allowed, there will be a prompt and a "Allow Notification" button in the wizard.
- If an orange prompt appears in the wizard, notifications saying "Need for your processing" and "Task Result" will not pop up: this refers to notifications from future tasks and has nothing to do with pairing. You can click "Open", or you can leave it alone.
- The number you filled in was not a 6-digit number: the notification immediately said "You need to fill in a 6-digit number, fill it in again." The input box is still there and will not be used for testing.
- The code is incorrect or expired: The notification prompts "The pairing code is incorrect or expired: Click "Pair device with pairing code" again in the pairing window to get a new code and fill it in again." The input box is still there, fill it in directly after getting the new code. The same applies if the pairing window has been closed: Go back to "Wireless Debugging" and click "Pair Device Using Pairing Code" again, a **new** pairing code will appear, fill in the new one.
- Really can't find the notification: MAX There is "The notification didn't come out? Fill it in here" in the wizard. However, returning to MAX will close the pairing window, so you need to use **split screen**: while the pairing window is displayed, fill in MAX at the same time. In case MAX hasn't found the pairing window yet, it will ask for one more number - the string of numbers after the colon in the "IP address and port" in the pairing window.

**How ​​to know it is successful**: Return to MAX, step 5 displays "Paired".

There is no "next step" to this step: the match must actually be made. When neither notification nor automatic code reading works, use the above-mentioned "Notification didn't come out? Fill it in here."

## Step 6: Automatically connect

This step doesn't require you to do anything. After pairing, MAX will connect and be ready by itself, usually within a few seconds. When you see "Mobile phone operation has been set up", you are done.

<!-- 截图：向导显示「手机操作已经设置好了」 -->

If step 3 is skipped, MAX will turn on its accessibility service by itself. You can see that MAX is turned on in the system's accessibility settings.

MAX When looking for the wireless debugging port, first try the last connected port, the one provided by the system, and the one announced on the LAN; if it cannot be found (some routers block this kind of announcement), it will search for it on the phone itself, and the interface will display "Searching for the wireless debugging port on this machine..." for up to ten seconds. Only look for the phone itself, not other devices in the same Wi-Fi.

If it still cannot be found, the "Automatic Connection" step will show "Fill in the wireless debugging port": Open the "Wireless Debugging" page of the system, look at the "IP Address and Port" line, fill in the number after the colon (such as `41235` in `192.168.1.5:41235`), and click "Connect". After connecting, MAX will remember it; after turning off and on wireless debugging, the number will change. MAX Generally, you can find a new one by yourself. If you can't find it, just fill it in again.

When connecting or when the connection fails, there is "I'll talk later" at the bottom. You can leave at any time and continue from the settings later.

If the pairing or connection is unsuccessful, MAX will tell you what the problem is most likely to be in the previous step based on what it reads (for example, ""Wireless debugging" does not seem to be turned on", "This phone cannot read the "Wireless debugging" switch"), and give a button like "Return to "Turn on wireless debugging"", click it to go back and redo that step.

## Another way: start with computer (USB data cable)

If the wireless debugging pairing is unsuccessful (some manufacturers' systems do not have "wireless debugging" available at all), or if you want the AI assistant on your computer to set it up for you, you can use a computer with adb installed and start the same built-in assistant via the USB data cable. Wireless pairing and USB startup require the shell identity of adb; USB debugging can already provide this identity, so when the system deletes the "Wireless Debugging" entry, there is no need to look for the pairing page or pairing code, just go this way.

1. Open MAX once on your phone (MAX will prepare the startup files).
2. After completing steps 1 and 2 (developer options, USB debugging), connect to the computer with a data cable; click "Allow" when asking if you want to allow USB debugging on your phone. System security confirmation needs to be clicked by yourself, not by tools simulating clicks.
3. 在电脑上运行（连了多台设备时，改成 `adb -s <序列号> shell ...`）：

```
adb shell sh /sdcard/Android/data/com.hmx.assistant/files/usb-start.sh
```

When you see `MAX helper starting...`, go back to MAX, and "Mobile Operation" will show that it is ready. What really matters is that this command is run as adb as shell, not necessarily the computer: if there is already another channel on the phone that can run the adb command as shell, you can use it to run the same script. Most mobile phones can continue to be used after unplugging the data cable; some systems will stop the assistant when unplugging the cable, replug the data cable and run this command again to recover. The wizard will not always show this path: when needed, "Wireless debugging cannot be turned on on this phone? Use a computer to start it instead" will appear in the current step, with the same command and "Copy" button. The necessary situation is: the phone does not have wireless debugging, you clicked "Can't find wireless debugging?" in step 4, pairing or connection failed, or in steps 4 and 5 (when the pairing window has not been found), "automatic connection" stopped for about 45 seconds and there was no progress.

Things to know:

- **Run it again after restarting the phone. ** The assistant started in this way will disappear after restarting and will not come back on its own; when MAX has not been paired with wireless debugging and cannot get up by itself, "Mobile Assistant has stopped" will be displayed, and this command and the "Copy" button will be directly given in "Set Phone Operation", and you will not be asked to find wireless debugging again. After restarting, open MAX first (it will prepare the startup files again), and then run the same command.
- When the mobile phone has "wireless debugging" available, after pairing once (steps 4 and 5), MAX can connect back by itself after restarting, without having to connect to the computer. If the phone does not have it, you can only run the command after restarting each time.
- After starting with this path, steps 4 and 5 in the wizard will be marked as "skipped"; when the assistant is connected, it will not prompt you to turn on wireless debugging.
- When prompted with `MAX helper did not start` or `is not running`, open MAX once before running the same command.
- MAX After updating, you must open MAX first and then run it.
- The file used for startup only contains a one-time password when the assistant is not connected, and it is invalid after being used once; when the assistant is connected, the file only has the sentence "already running".

## Phones with root: Launch with root

When the phone is root (can find `su`), you can directly use root to start the same built-in assistant without pairing or using a computer. MAX Only when `su` is detected will the Root entry appear in Settings › Advanced & Others:

1. Go to Settings › Advanced & Others › Root, click on the line "Launch Mobile Assistant with root" and explicitly allow MAX to use root.
2. When the system pops up root authorization request, allow MAX.
3. "Mobile operation" shows that it is ready. After authorization Root starts without switch, it will be automatically used first.

Things to know:

- **It will recover by itself after restarting. ** When the phone restarts and the assistant is stopped, MAX will start it by itself using root without pairing or computer.
- **The assistant's permissions remain unchanged. ** The assistant started with root still runs in the same restricted identity as wireless debugging and computer startup, and MAX can do the same things as the other two methods.
- **Does not suddenly ask for authorization when opening App. ** You need to confirm it yourself for the first time; when you refuse or no one responds, MAX will not pop up the box repeatedly. Root will explain in the settings, click on that line and ask again.
- ** Fallback when authorization is revoked or root is unavailable. ** When it has been paired for wireless debugging or has been started with USB, it will still be started and restored in the original way; otherwise the Root setting will indicate that re-authorization or a different startup method is required.
- Some root managers do not allow ordinary App to see `su` by default: if you cannot see this entry, first allow MAX in the root manager.
- **Root command (optional, turned off by default)**: There is also "Allow MAX to execute root commands" on the same page. After opening and confirming the risk, if what you want it to do really requires root (such as reading other App data, organizing system files), MAX can use root to run the command. Root Commands can modify or delete anything on the phone: in query mode, every command that will modify or delete something will first show you the complete command on the confirmation card, and then run it after you agree; read-only commands (listing directories, viewing files, and checking databases) are run directly. Don't open it if you don't need it.

---

## After setting up

- **USB Please keep debugging on**. Mobile phone operation will stop after turning it off.
- **Wireless debugging may be turned off by the system**: Android will turn it off after disconnecting Wi-Fi, changing Wi-Fi, and restarting the phone. This is normal. MAX You don't need it at ordinary times. You only need to keep it on when you restart the built-in assistant (such as restarting the phone, MAX after updating). "Automatically turn on wireless debugging" and "Automatically restore after restart" in Settings › Recovery and Repair are turned on by default. MAX will turn it back on for you when Wi-Fi is connected, without having to enter the pairing code.
- **First time to a new Wi-Fi**: The system has not yet allowed wireless debugging on this network, MAX cannot open it. At this time, please open "Wireless Debugging" by yourself, check "Always allow use of this network" in the pop-up box, and click "Allow". You don't have to worry about this Wi-Fi in the future.
- **Want to do it all over again**: Settings › Phone operations › Re-pairing.
- **No longer want to use it**: Settings › Phone operations › Unpairing. You can also go to the system's Wireless Debugging › Paired Devices and delete MAX.

## Encountered a problem

| Phenomenon | What to do |
|---|---|
| "Developer Options" not found | Do step 1 first (click "Build Number" 7 times in "About Phone"). After opening, the original version of Android is in Settings › System › Developer Options; other phones may be in "More Settings" and other places, search for "Developer Options" in the settings. |
| Can't find "Version Number" | Scroll down in "About Phone"; some phones are in "Software Information" and "Version Information". Or search for "version number" in settings. |
| After turning on the wireless debugging switch, turn it off | Confirm that it is connected to Wi-Fi; click "Allow" in the inquiry box that pops up when it is turned on, and check "Always allow use of this network". After changing Wi-Fi, allow it again on the new network. |
| I don’t see the pairing notification of MAX | First make sure you allow MAX to send notifications and that the "pairing" notification is not turned off (the wizard will prompt and give a button); pull down the notification bar from the top of the screen to find it; if you still don't see it, use "Notification didn't come out? Fill in here" in the wizard to match the split screen. |
| The pairing notification only appears in the notification bar and does not pop up at the top of the screen | The "pairing" notification has been adjusted not to pop up. Click "Open" in the wizard and turn on "Pop on screen" in the system settings; you can also pull down the notification bar to fill it in without turning it on. |
| Prompt "The pairing code is incorrect or expired" | The code will be changed every time the pairing window is opened. Return to "Wireless Debugging", click "Pair Device Using Pairing Code" again, and fill in the new 6-digit number. |
| Prompt "The pairing window is closed" | The pairing window should always be open when filling in the code: do not switch to App, do not press return, and do not lock the screen. Reopen the pairing window and fill it out again. |
| Pairing was successful, but "Automatic Connection" failed | Make sure "Wireless Debugging" is still on and the phone is connected Wi-Fi, and then click "Retry". If it still doesn't work, click "Repair". When the wizard points out a potentially problematic step, click "Back to "..." to go back and redo it. |
| It keeps stuck at "Automatic Connection"/Cannot find the wireless debugging port | Turn off and on "Wireless Debugging" and click "Retry"; use a mobile hotspot or Wi-Fi at home (some routers prevent devices from discovering each other); or fill in the "Fill in the wireless debugging port" with the number after the colon of the "IP address and port" on the "Wireless Debugging" page, and click "Connect". |
| The switch is clearly turned on, but the wizard still stops at that step | Some mobile phones cannot read the switch accurately, so click "I have already turned it on, next step" to continue; in the end, the pairing and connection will be successful. |
| Prompt "This Wi-Fi does not allow wireless debugging yet" | Open "Wireless Debugging" personally, check "Always allow use of this network" in the pop-up box and click "Allow". |
| Prompt "Not connected to Wi-Fi" | Connect to any Wi-Fi (you don't need to be able to access the Internet), MAX will recover by itself. |
| Prompt "Pairing failed" | Pair again. Turn on "Disable adb authorization timeout function" in the developer options so that it will no longer expire in the future. |
| Prompt "Mobile Assistant has stopped" | The assistant is started with the USB start command and will not come back after the phone is restarted. Open MAX first, and then run `adb shell sh /sdcard/Android/data/com.hmx.assistant/files/usb-start.sh` (you can copy it in "Set Phone Operations"). When the mobile phone has "wireless debugging" available, it can also be paired once, and it will automatically resume after restarting. |
| Prompt "root Authorization denied" or "root No response" | Go to Settings › Advanced and Others › Root, click the line "Start Mobile Assistant with root" and request again, and allow MAX in the authorization request that pops up. Root Paired wireless debugging will continue to be used when startup is unavailable. |
| Prompt "root is no longer available" | `su` cannot be found on the phone. Use wireless debugging pairing or computer startup instead; MAX will fall back to wireless debugging when paired. |
| The switch of MAX in Accessibility is gray/prompts "Restricted Settings" | Recommended approach: Skip this step, MAX will turn on by itself after pairing. If you want to open it manually: first try to open it once but it is blocked, then go to Settings › Applications › MAX, in the upper right corner ⋮ › Allow restricted settings, and then go back to Accessibility Settings to open MAX. |
| Accessibility is still not turned on after pairing | Confirm that "Turn on accessibility for me" in Settings › Recovery and Repair is turned on, wait a few seconds; if it still doesn't work, press the previous line to turn it on manually. |
| When turning on accessibility, it prompts "The application blocks the permission request" | First close other App floating windows or bubbles (chat bubbles, floating balls, etc.), then go back to the accessibility settings and turn on MAX. |
| Stuck, none of the above can match | Click "Copy Diagnostic Information" at the bottom of the wizard (it's also in the step where the error occurred when it failed; it can also be found in About MAX › Feedback Questions), take a look at the content and click "Copy" or "Share" to send it to the author (WeChat or GitHub for questions). It contains the version, model, status of each step and the cause of the latest error, excluding API Key, chat content and screen content. |

## It’s set up but it doesn’t work: run a compatibility self-check

Pairing and connection are successful, but the task cannot be opened App, cannot be clicked, and gets stuck after a while? Open Settings › Recovery & Repair › **Compatibility Self-Test**, click "Start Self-Test". For about 1 minute, MAX opens its own test page and system settings on its own virtual screen (only viewing), tries to read the screen, click, type, scroll and return, and then checks the built-in browser and sandbox; it will not operate your other App, does not change settings, and is not connected to the Internet. Please stay on this page while checking.

Each item will be marked as passed, partially available, failed or skipped. If not passed, the reason and next step will be given. After running, click "Go to GitHub Feedback": the report will be copied, and the new question page of "Model Compatibility Feedback" will be opened. Paste the report into the "Self-Test Report" column and submit it again. The report only contains the model, system version and the results of each item. It does not include the account number, App list and your content. You can read it before sending it out.
