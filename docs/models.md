# Models and Login

Simplified Chinese | [English](models.en.md)

MAX Without a model, use the model service provider of your choice: fill in API Key, or log in with your account. The main model must support tool calls.

## Add model

Open "Model" in settings (you will also be guided when opening App for the first time). It has built-in presets for a number of common service providers. For the list, see "Supported Model Service Providers" in [README](readme/README.zh-CN.md); for other service providers, select "Custom", OpenAI compatible, Anthropic, Gemini, OpenAI Responses interfaces can all be connected.

1. Add a service provider: Select a default, or select "Custom" to fill in the interface address; fill in API Key. Ollama, LM Studio For services running on your own machine, the address is pre-filled with the default port. Just change it to the address of that machine. Key does not need to be filled in.
2. Click "Test and Save", MAX to read and save the service provider's model list. When there is no main model (first time to use, first connection), let the recommended model (use it if you fill in the model name by hand) try to call the tool once, and set it as the main model only if it passes; if it fails, the service provider will still save it, explain the reason and give "select the main model". If the service provider does not have a model list, you can manually fill in the model ID in the document, and then click "Don't test, save directly". When selecting the main model later, MAX first let the selected model try to call the tool once, and then change it if it passes. If it fails, the original main model will remain unchanged; if it is already the main model, it will not be tested again; when it is changed from "Only for reading" to the main model, it will be retested. Selecting the image view, lightweight model and backup from the list does not attempt to call; the manually filled model name (any use, any backup, including manually filled in the service provider details "Use") will be tried to call once before it will take effect. The image view model only responds and it will be considered passed; the backup of the main model selected from the service provider that skipped the test will also be tried to call first. Set the model group as the main model, and automatically select the main model when logging in with an account, without trying to call it.
3. The main model must support tool calls. Optional: picture-reading model (understand the interface, look at pictures to find buttons), lightweight model (cheap and fast is enough, handles trivial matters such as judging the ending, retrieving memories, etc.), speech-to-text (see below).

When using speech synthesis, go to the service provider details, click the model, and turn on "For reading only". A model marked as reading only only appears in the "Sound Model" and is no longer used for dialogue; when it is being used by the main model or backup, it will first confirm which uses it wants to clear. Enter "Sound Model" to select the service provider, model and tone, and then click "Say a Test" to listen. To change back to dialogue use, go to the same service provider details to open the model, click "Use → Main Model" and other uses, or turn off "Only for reading"; when the sound model is using it, it will prompt that the sound model has been cancelled.

前三个用途分别是：**主模型**（办事，要支持工具调用）、**看图模型**（描述界面、看图定位；新装默认不用，可选「用主模型」）、**轻量模型**（判断结局、提取记忆、理解意图等小事，默认用主模型）。「测试并保存」具体怎么试、模型列表上的能力标签怎么来，见[贡献指南里的模型配置细节](../.github/CONTRIBUTING.zh-CN.md#模型配置细节)。

Whether the model can view pictures: If the service provider's model list is written, it will be viewed. If it is not written (many transfers and self-built services do not write it), the default value will be used. The custom service provider will treat it as invisible by default. Click on a model in the service provider details. There is a "can view pictures" switch under the panel. You have the final say, and you can change the list. When the main model can view pictures, you can directly attach screenshots to it for viewing. There is no need to adjust the image viewing model again; the model you select for viewing pictures is the main model (or select "Use Master Model"). You have said that the main model can view images, and it will be restored after changing it.

### OpenDesign Go

订阅 [OpenDesign Go](https://go.open-design.ai/)，按[API 接入说明](https://open-design.ai/help/cloud-api/)创建工作区 Key。在 MAX 添加 **OpenDesign Go** 预设，填写这把 Key，点「测试并保存」。预设使用 Chat Completions，地址为 `https://amr-link.open-design.ai/v1`；MAX 会读取这把 Key 可用的模型。手填模型名时使用目录里的准确 ID，主模型须支持工具调用。看图能力取决于具体模型，屏幕任务请配置合适的视觉模型。

## View task costs

When using DeepSeek official API, you can turn on "Show task cost" in **Settings › Task Run**. After the new task is completed, the RMB estimate will be displayed next to the Token number. MAX Based on the official price list and the recorded model usage in this round, the peak and valley price ranges will be displayed during possible peak hours on weekdays. When part of the request cannot be estimated, "Partial" will be marked next to the amount. The actual deduction will be based on the DeepSeek bill.

## Jev Decision model (optional)

Configure it separately in "Settings › Model › Decision Model · Jev". It is turned off by default and does not change the selection of the main model, graph model or lightweight model.

| Service provider | Complete request address | Default model ID |
|---|---|---|
| TypeSafe | `https://api.typesafe.ai/v1/systemone` | `jev-1.14.0` |
| OpenRouter | `https://openrouter.ai/api/v1/systemone` | `typesafe/jev-1.14` |
| Custom | Complete System One Compatible interface address | Fill in by service provider |

Fill in the API Key of this service provider, turn on the switch and click "Save" to take effect from the next task. Refill the corresponding Key when switching service provider defaults. "Test connection" only sends fixed greetings for classification, does not send chats or screens, and does not save or open configurations; this test may also be included in the service provider's usage. Custom addresses must use HTTPS, local and LAN services allow HTTP; the chat interface `/chat/completions` cannot be used directly here.

When enabled, Jev is used for intention judgment (discussion, reading, execution) at the chat entrance, and for historical route selection when experience playback is enabled. Intent judgment will send this request and a small number of recent conversations; route selection will send the request, candidate route templates and parameters extracted from the original conversation. API Key and configuration are saved encrypted on the phone. The main model is still responsible for planning, text generation and tool invocation. Jev does not directly operate the mobile phone, nor does it replace the confirmation level.

If there are no suitable candidates, parameters cannot be extracted uniquely, there is insufficient probability, interface errors or timeouts occur, the original model process will be returned. Jev When you explicitly choose not to reuse the route, the playback will be skipped and the main model will continue planning. After closing and saving, new tasks no longer call Jev; already started tasks use the configuration at startup. The usage page logs these requests by model name; `jev_intent` / `jev_route` in the run log indicates whether decision, skip playback, or rollback was used. This version does not have access to images, Box positioning, step-by-step interface action selection, or memory generation.

## speech to text

For the fourth purpose of pressing and holding to speak, select it in "Settings › Model › Voice Input". By default, the phone's built-in speech recognition is used to produce words while speaking, free of charge. If you don’t have a mobile phone, or you can’t recognize it accurately, you can choose the voice model of the service provider: after you finish speaking, convert it into words, and use your credit. Only the names of the voice models are listed in the list. For those that are not listed, you can manually fill in the model name under each company. When choosing, I will first try to mute a short period of time, and then select it if it works. If it doesn't work, I will tell you the reason on the spot. If the built-in recognition on the phone does not respond after pressing and holding it, MAX will prompt you to come here to choose one, and you will not switch to a model that costs money.

### Offline voice package

If your phone doesn’t have built-in recognition and you don’t want to use the service provider’s voice model, you can download an offline voice package: the recognition is done on your phone, and you can press and hold to speak even when you’re not connected to the Internet. Your voice doesn’t leave your phone, and you don’t spend credit.

- **Where**: "Settings › Model › Voice Input › Offline Voice Pack". Each voice pack has a card with the recognized language, size and permission written on it; the one that recommends the interface language to you is listed first and is marked "Recommended". Only 64-bit ARM (arm64) mobile phones are supported. Other mobile phones will indicate that they are not supported.
- **Download**: Click "Download". The sources are the GitHub mirror you set in "About" (when it is open), the release page of MAX, and the original warehouse of the model (HuggingFace, fixed version); go to "Settings › Network Proxy". When using mobile data or hotspot, you will be asked first and indicate the size. You can cancel at any time and try again later.
- **Import from file**: When the phone is stationary or completely offline, click "Copy Download Address", download these files on the computer (type them into a zip, or select several files separately), copy them to the phone, and then click "Import from file" to select them.
- **Whether downloading or importing, each file must match the size and check value in App** before it can be installed; if it doesn't match, it will tell which file it is.
- **How much space**: SenseVoice Small About 240 MB, Dolphin Base About 104 MB, Whisper Base About 161 MB, Whisper Small About 375 MB; Please leave about 50 MB before downloading and importing. The voice package is not saved in the backup. You need to download it again after changing the phone or restoring from the backup. The previous selection will be retained and marked "requires download", and you can use it directly after downloading it.
- **How ​​to use it**: When "Auto" is selected for speech-to-text, if the built-in recognition of the phone is available, use it; only use the installed voice package if it is not available. Use the one recommended for this recognition language first. If not, use any of the installed ones. You can also select it directly in the list (marked "Local·Offline"), or put it at the end of the backup chain so that it can take over when the cloud model cannot be connected. Offline recognition is done after speaking, not while speaking.
- **Voice packets are not used for calls**: In-app calls and AI dictation for incoming and outgoing calls still use the original recognition method, and voice packets are not displayed in the selection list.
- **Traditional Chinese**: When selecting Traditional Chinese, the characters recognized are currently Simplified Chinese.
- When deleting a voice pack, it will return to "Auto" if it is currently selected for voice input.

## Log in with your account (no need to fill in Key)

At the top of the list of adding service providers is the group "Log in with account · No need to fill in Key". Click on one to read the instructions first, then log in in the browser. After logging in, return to MAX, where you can see the account number and available models, and you can directly set it as the main model.

- **ChatGPT** (Plus or Pro, use your package quota): Click "Use ChatGPT to continue" and log in in the browser.
- **xAI / Grok** (SuperGrok or X Premium + subscription): Open the xAI confirmation page in the browser, check the short code displayed on your phone and agree. This login borrows the public login entrance of the xAI official command line tool, and is not xAI specially opened for MAX. xAI may restrict this usage; some subscription files still cannot be called after logging in (prompt 403), then use xAI's API Key instead.
- **OpenRouter**: OpenRouter Official authorization for third-party applications. After agreeing OpenRouter give MAX a Key that belongs to you (named MAX), and the usage will be deducted from your OpenRouter balance; if you no longer want to use it, delete it on the OpenRouter page of Keys.

Logging out only clears the login information on this phone.

## View current limit

Open **Settings › Models › Token Usage**. The current quota is displayed by configured service provider at the top, and the historical Token usage recorded by the machine can be viewed by date at the bottom.

DeepSeek, Kimi and silicon-based flows display account balances. OpenRouter displays the current Key remaining amount that can be spent. Click this line to view the account balance in OpenRouter. ChatGPT and other service providers can click "Manage Usage" to open the official page. Click "Refresh" to re-query the current balance.

## thinking intensity

For models that use ChatGPT login, xAI login, or Responses interface, the "Thinking Intensity" can be adjusted under each purpose card; for models that are compatible with OpenAI, Anthropic, Messages, Gemini interface, the service provider can also adjust the model's gear when the service provider states the model's level in the model list. By default, the service provider's default value is used; when "Use Main Model" is selected, its strength will also be followed. If you explicitly select the same model, you can set it separately. The gears are given priority based on the list reported by the service provider (the model list of Anthropic states which gears are supported one by one, and models that can only be considered based on budget have no gears); if there is no report, only the Responses category provides manual options. The actual support situation is subject to the server. OpenAI compatible, Anthropic, Gemini do not guess. Higher intensities are generally slower and more draining token.

## Response speed

Open "Settings → Model → Service Provider", click OpenAI (API Key) or ChatGPT the specific model in the service provider, and select "Response Speed" in the "Use" panel. The server settings are inherited by default. You can also select Fast or Ultrafast. This setting is saved with the service provider and model and takes effect for each purpose using the model. Acceleration tiers are authorized by OpenAI on a per-model, project, or subscription basis and may increase API fees or plan usage. When the server rejects a certain gear, you can switch back to "default".

## Context windows and compression

Open "Context and Compression" under the Purpose card in "Settings > Model". If the window is left blank, the window of the selected model will be used, and if the compression trigger point is left blank, it will be automatically calculated; you can also fill in the token numbers separately. Trigger points are calculated based on the entire request, including system prompt words, tool definitions and messages. For example, when the window is filled with 1,000,000, the automatic trigger point is 967,000, or you can manually fill in 600,000 for early compression. Just write numbers when entering. The interface displays the allowable range and actual effective value. After compression, a margin will be left before triggering.

The settings are saved by service provider and model, and are shared among various uses using the same model, and will take effect next time the task is completed. "Reset" and save to restore automatically. If the model is reselected in the future and the window becomes smaller, the actual trigger point will be limited to the allowable range of the new window. Window coverage only affects the local budget, the server still has its own context cap.

## Run the model on your own computer or local area network

Select "Custom" when adding a service provider, and the interface address starts with `http://`, such as `http://192.168.1.10:11434/v1` (the phone and the computer are under the same Wi-Fi). The address of the local machine and the LAN will not be prompted; the address that is not encrypted and not in the LAN will be reminded: API Key and the conversation content may be seen by people on the same network. If you can use `https://`, use `https://`.

## network proxy

不想开全局 VPN、又需要代理才能连上模型服务时，在「设置 › 网络代理」填一个地址：`http://主机:端口` 或 `socks5://主机:端口`（`socks5h` 也行，域名都交给代理解析），需要账号密码时写成 `http://用户:密码@主机:端口`。地址加密保存在手机上，界面上只显示协议、主机和端口。

- Use this agent: adjust models (conversations, speech-to-text, connection tests), list models, query service provider quotas, exchange tokens when logging in with an account, download updates in App, built-in browser, and commands in "File and Computing Environment" (when the Internet is allowed there).
- Always directly connected: this phone and the addresses in the LAN (localhost, 127.x, 10.x, 172.16–31.x, 192.168.x, 100.64–127.x, `.local`, `.lan` ending names, machine names without dots), so local models such as Ollama, LM Studio are not affected.
- When the agent cannot be connected, or the agent rejects the account and password, it will be directly said that it is a problem with the agent. It will not be said that Key or the model is wrong.
- Proxies starting with `https://` (first establish an encrypted connection with the proxy itself) can only be used by the commands in "File and Computing Environment". MAX's own connection is still directly connected; if you want to use all proxies, please use `http://` or `socks5://`.
- The built-in browser requires the phone's WebView to support setting up a separate proxy before it can be used; the SOCKS proxy browser with an account and password cannot be used. In both cases, the line on the settings page will indicate browser direct connection.

## ChatGPT After changing the account, it prompts that the workspace does not have permission to access.

If the browser prompts "This application is only available to members of its workspace" and the diagnostic code is `3p_login_workspace_scope_denied`, first make sure that the originally authorized ChatGPT account and workspace are selected. This error means that the current login does not comply with the workspace scope registered by the application; do not rely solely on it to determine that the password is incorrect or the plan quota is exhausted.

MAX's ChatGPT "Logout" will retain the registered `client_id` for the same account to log in again. If you do want to switch to another account/workspace, logging out and logging in repeatedly may still retain the old binding. The connection can be re-established:

1. Return to MAX to cancel pending logins.
2. Note down the current selection of main model, graph model and lightweight model.
3. Open "Settings › Model › ChatGPT", click "Delete this service provider" at the bottom and confirm. It will delete the local credentials, model configuration and registration of the service provider ID, and the purpose of using it needs to be re-selected; chat records are retained. No need to uninstall MAX or clear the entire App data.
4. Re-add the ChatGPT service provider, click "Continue using ChatGPT", select the account and workspace to be used in the browser, and return to MAX after completing the authorization.
5. Re-select the model for each purpose and send a brief request for verification. Obtaining the model list can only prove the success of logging in/listing the model, and cannot replace the actual call test.

This path is used to change accounts/workspaces, not to bypass workspace access control. If the connection is still rejected after creating a new connection, please confirm that the account has access rights to the workspace, or contact the workspace administrator; provide the error code and MAX version when giving feedback, and cover up the email address, authorization code and token.
