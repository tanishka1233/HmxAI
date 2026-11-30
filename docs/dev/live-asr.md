# Qianwen real-time speech recognition: self-built service and Alibaba Cloud Bailian

This document is divided into two parts:

- **Want to deploy the identification service yourself** (This is where the "Deployment Instructions" on the settings page opens): See "How to deploy a self-built service" below.
- **Want to understand or modify the implementation of App**: Look back from "Entrance and Configuration".

## How to deploy self-built services

App There is only one requirement for self-built services: say the WebSocket message in the section "Messages about self-built services", and the mobile phone can be connected (usually a machine with a graphics card in the LAN). No account or key is required.

### Supported models

| Model | How to deploy |
|---|---|
| Fun-ASR-Nano (`FunAudioLLM/Fun-ASR-Nano-2512`) | Use the real-time service that comes with the Fun-ASR warehouse, available out of the box |
| Qwen3-ASR (`Qwen/Qwen3-ASR-1.7B`) | There is no ready-made service with the same protocol, so you need to put a front-end layer in front of vLLM |

The two filling methods in App are the same: fill in "Host:Port" in the self-created tab, and click "Connect and Use". App Regardless of which model is on the other side, the interface is called "Qianwen (self-built)".

### Fun-ASR-Nano

用 [Fun-ASR 仓库](https://github.com/FunAudioLLM/Fun-ASR)里的 serve_realtime_ws.py 起服务，环境照它的 docs/realtime_demo.md 装。默认端口 10095，App 里只填主机时会自动补上这个端口。

### Qwen3-ASR + vLLM

It is divided into three steps: vLLM hosting model, change a dialogue template, and put a front-end layer saying App the front end of the set of messages. The parameters below were run on vLLM 0.25.1.

**Step 1: Build the model**

```sh
vllm serve Qwen/Qwen3-ASR-1.7B --host 127.0.0.1 --port 10098 \
  --max-model-len 4096 --gpu-memory-utilization 0.2 --chat-template chat_template.jinja
```

- `--max-model-len`: Defaults to 65536 when not added. If the video memory quota is small, it cannot be used. 4096 can play about 5 minutes of audio (about 13 token per second), and a maximum of 60 seconds is enough for a paragraph.
- `--gpu-memory-utilization`: The weight accounts for approximately 4 GB of video memory, and the rest is cache for concurrent requests, which is determined by the size of the graphics card.
- Only monitor the local machine; the external one is the front end of the third step.

**Step 2: Let the conversation template support "What does the reply start with"**

`chat_template.jinja` is the dialogue template that comes with the model (the content of chat_template.json in the weight directory) with two additions: in the loop that collects system text, the text of the assistant message is also collected; when there is a assistant message at the end, write it as it is at the beginning of the reply without adding a terminator.

```jinja
{%- elif m.role == "assistant" -%}
  {%- set ns.has_prefix = true -%}
  {%- set ns.prefix = ns.prefix + m.content -%}
{# …system、user 两段照模型自带的写… #}
{%- if ns.has_prefix -%}
{{- "<|im_start|>assistant\n" + ns.prefix -}}
{%- elif add_generation_prompt -%}
{{- "<|im_start|>assistant\n" -}}
{%- endif -%}
```

The request body contains `"add_generation_prompt": false, "continue_final_message": true`, and the last message contains the beginning text of assistant. Only the words following it are returned.

**Step 3: Write the front end**

The front end tells App the set of "messages from self-built services", and calls the dialogue completion interface (/v1/chat/completions to vLLM, and puts the entire audio segment into a user message). It does these things:

1. **Sentence segmentation**: Use streaming VAD to cut out speech segments. Put `sentences` after finishing a paragraph (pause, receiving `STOP`, or no pause for 60 seconds).
2. **Preview** (approximately one copy per second `partial`): Resend the entire audio segment from this segment to this moment; remove about 5 token at the end of the previous result as the beginning of the reply, and the model only writes the following; the first two copies of each segment do not have a beginning. This is the official SDK flow solution of the model, and the previous words will not change back and forth. `partial_start_ms` remains as the starting point of this paragraph.
3. **Final draft**: After the end of the paragraph without the beginning, re-examine the entire paragraph once, and use the result this time.
4. **Language**: The model's reply starts with "language language name" plus `<asr_text>` tag, which should be removed; if the language name is None, it means that it did not hear the words, so leave it blank. First let the model determine the language by itself. If it is different from the one specified by `LANGUAGE:`, put the language tag at the beginning of the reply and reinterpret it (the language is forced from the beginning, and silence will be interpreted as modal particles).
5. **Hot words**: `HOTWORDS:` words are put into system messages.
6. **Don’t stutter**: "Because because because" is what the speaker really said, and it should be kept as it is; the same paragraph should be repeated dozens of times before the model is spinning.
7. **Still protocol**: `START` can be started repeatedly; `LANGUAGE:` and `HOTWORDS:` may come before and after `START`; `STOP` that has not sent audio will only reply `stopped`; when the model service is unavailable, disconnect directly, do not let App wait until timeout.

**Why not just use the ready-made interface**

| Ready-made interface | Tested problems |
|---|---|
| vLLM The built-in real-time interface (/v1/realtime, the model structure is changed to Qwen3ASRRealtimeGeneration) | Fixed 5-second segment, each segment is solved separately, no text is included, and the language cannot be specified: a word is only produced once every 5 seconds, and the words are broken and repeated at the seams. The real-person reading is about 30% wrong. 2026-11-18 Checked the source code of vLLM trunk, the segmentation and decoding methods have not changed. |
| vLLM's transcription interface (/v1/audio/transcriptions) | Cut the audio by 30 seconds and then splice it together. There will be extra punctuation marks at the splicing point. |
| The streaming interface of the official package qwen-asr (streaming_transcribe, etc.) | is the Python interface within the process. Without WebSocket, there is no statement. The thin conversion can be connected, and the final result is accurate, but the audio only increases but does not decrease. If the context length is exceeded for several minutes, an error will be reported (a 5-minute recording cannot be completed when the context is set to 4096); silence will be decoded into modal particles when the language is specified; the default is 2 seconds for a preview; the package (0.0.6) locks vLLM at 0.14.0. |

**Actual measurement**

The same batch of recordings, the same client, Fun-ASR-Nano real-time service and the above Qwen3-ASR front-end comparison (clear reading, spoken reading, multi-person chat, several paragraphs each, each paragraph 30 to 50 seconds):

| | Fun-ASR-Nano | Qwen3-ASR Frontend |
|---|---|---|
| The end result of clear reading | no typos | no typos |
| Preview is later than audio | 0.3 seconds plus or minus | 0.1 seconds plus or minus |
| Preview and rewrite the previous text | Up to ten times per paragraph | Up to once per paragraph |

## Entry and configuration

Settings › Model › Speech-to-Text In the "Speech-to-Text Speech Service" group, the line below the bean bag is "Qianwen Real-time Speech Recognition". Its settings page (`app/voice/ui/LiveSpeechSetup.kt`) has three tabs side by side on the top: "Self-built", "Bai Lian·Beijing", "Bai Lian·Singapore", each managing its own settings. When opened, it stops at the one currently being used (or last used) (`FunAsrTab.of`). The progress setting page of the expiration point has not been set; after setting it, click the circle and use the last one (`SpeechSettings.lastLive`: a self-built address, or a model and business space in a certain region of Bailian; if it is no longer used, go to the setting page), and go to "Settings" on the right to change it. The second line on the line writes which one is being used, such as "Self-built · 192.168.1.10:10095" "Bailian·Beijing · fun-asr-realtime".

- **Self-built**: The page states that Fun-ASR-Nano and Qwen3-ASR are supported, and the "Deployment Instructions" line opens this document (`FunAsrProtocol.DEPLOY_GUIDE`). Fill in the service address. When only "host" or "host:port" is written, press `ws://` to complete it. If no port is written, 10095 (Fun-ASR is the default port of serve_realtime_ws.py in the warehouse); replace `http(s)://` with `ws(s)://`, and addresses with account passwords will not be accepted (`FunAsrProtocol.normalize`). The address is not a key, it exists in the selection JSON (`SpeechChoice.FunAsr`), record another copy (`SpeechSettings.funAsrUrl`), and prefill it when you change it to another one and come back.
- **百炼·北京 / 百炼·新加坡**：北京和新加坡的 API Key 不通用，每个地域各存一份 Key、上次的模型和业务空间 ID。Key 用 `KeyCipher` 加密单独存（和豆包凭据同一个 Keystore alias、不同的键），不回填；已存时留空沿用，只换模型或业务空间。模型列出 `fun-asr-realtime`（默认）、`paraformer-realtime-v2`、`qwen-audio-3.1-asr-flash-message`，也能手填同一套 run-task 协议的别的模型（只收字母、数字和 `.-_`）。业务空间 ID 可选：填了连它的专属接入点 `wss://<业务空间>.<地域>.maas.aliyuncs.com/api-ws/v1/inference`（地域段是 `cn-beijing` 或 `ap-southeast-1`，文档推荐），不填连通用接入点 `dashscope.aliyuncs.com` / `dashscope-intl.aliyuncs.com`（仍可用）；ID 去掉空白转小写，没带 `llm-` 前缀时补上（控制台里的 ID 以它开头），只收字母、数字和连字符（拼进主机名，`BailianProtocol.workspace`），页上写出这次会连的地址。选择 JSON 只有模型、地域和业务空间 ID（`SpeechChoice.Bailian`）。删除某个地域的 Key 时，正在用这个地域就关掉语音输入。

The three tabs have a "recognition language" group (`AsrLanguage`): automatic (default, not specified, judged by the service itself), Chinese, English, Japanese, Cantonese, and Korean. Each tab has one copy and is stored in the `language` of the selection JSON (unknown codes are treated as automatic, so that the entire selection is not invalidated). Which languages ​​the self-built service recognizes depends on the model it runs on (Fun-ASR-Nano only Chinese, English, Japanese and Chinese dialects, multilingual versions and Qwen3-ASR more).

For the "Connect and Use" of the three tabs, try connecting once (`probeLiveAsr`): connect, send the opening message, the server responds with "Start" (the address, authentication, and model are all recognized) and it succeeds, and then sends the closing message to disconnect, then save and use. The trial connection does not send audio and does not generate recognition time; it does not wait for the final response of the server to the air recognition. When there is no connection, write the reason on the page (`SpeechOptions.probeFailure`: Key rejected, the service rejected the request (with only error code), unable to connect), and the original words of the server are not displayed.

## real time path

`SpeechChoice.FunAsr` / `SpeechChoice.Bailian` → `SpeechResolver` → `VoiceInput` (Bailian selects Key by region and determines access points by business space) → `LiveSpeech` (`app/voice/LiveAsr.kt`). The dialog page input box and the floating capsule share the same entrance, and their destination after release is the same as in other engines: filling in the input box is sent by the user, and the capsule is sent directly to the thing it is facing. Therefore, the `Final` handed over must be the full text spoken by the server, and cannot be the intermediate result that has been confiscated.

- Both are "text control messages + binary PCM audio": `LiveAsrProtocol` only cares about what to send at the beginning, what to send at the end, and how to read the message on the server (read as `Started` / `Text(stable, tail)` / `Ended` / `None`, and the server throws `LiveAsrError` when reporting an error, with only an error code); the final results of connection, upload, etc. are all in `LiveSpeech`.
- `LiveAsrTransport` is independent OkHttp WebSocket Client: does not follow redirects, does not set a timeout for reading, and the binary response is read as UTF-8 text; handshake 401/403 reports `ModelError.Auth`, 429 reports flow limit, and the rest is considered network failure, and does not bring out the original words of the server. The request headers are only those given to it (Bailian is `Authorization: Bearer <Key>`, self-built service does not have them).
- `PcmRecorder(streaming = true)` gives 16 kHz mono PCM16, 50 ms a piece, synthesizing 100 ms a pack (little endian). The server does not send audio until it returns "Start", and the recording during this period remains in the recorder's queue (up to about 5 seconds). There should be at least 50 ms between two packs of Bailian (the official example is based on real-time 100 ms for one pack, and the audio saved previously will catch up at twice the speed); there is no speed limit for self-built services.
- Each `Text` is a complete replacement without splicing; `stable` is a final sentence, `tail` is the sentence that is still changing, and the interface is drawn according to `Partial(stable, tail)`. When spelling sentences, fill in the spaces only if they are preceded and followed by Latin letters or numbers (`joinAsr`).
- Stop recording when you release it, send the remaining audio (less than one packet of tail is sent as usual) and then send the closing message. Wait until the server says it is finished before sending `Final`; disconnection, error or final result timeout (10 seconds) will be considered a failure, and the intermediate result will not be regarded as the final text. There is a 10-second wait for the handshake and the opening; there is no upper limit for the entire conversation (`SpeechSession.unlimited`): you can press and hold for as long as you like, there is no 60-second cap for holding and speaking, and there is no countdown. The recorder records while sending, and does not retain the entire recording (`PcmRecorder` of `unbounded`). When there are too many words, the previously completed sentences will be removed from the card, and the latest words will always be visible. The final result of the self-built service is that the server re-interprets the entire last paragraph (after the last pause). The server can output up to 512 token at a time. If you speak without pausing for a long time, the last paragraph may be truncated; if there is a pause of about 3 seconds in the middle, the sentence will be cut without being affected. Turn off events, recordings and connections when canceling, so late results no longer pop up.

### Messages from self-built services (`FunAsrProtocol`)

Text `START` → The server responds to `{"event":"started"}`; after that, the audio is sent when pressed, and the server responds to the full text `{"sentences":[{"text","start","end"}],"partial":"…","partial_start_ms","duration_ms","is_final":false}` about every half second (`sentences` is the sentence cut out by VAD, `partial` is the sentence being spoken, and each copy is a complete copy); text `STOP` → returns first `is_final` It is the final result of true (at this time `partial` and `sentences` are forwarded together), then returns to `{"event":"stopped"}`, and ends after receiving `stopped`. When no audio is sent, the server does not give a final result and directly returns `stopped`, assuming that the message was not heard clearly (empty string).

指定识别语言时，`START` 之前先发 `LANGUAGE:<中文语言名>`（中文、英文、日文、粤语、韩文；Fun-ASR 的服务端把它拼进提示词「语音转写成…」），服务端回 `language_set`；自动时不发。`hotwords_set`、`language_set` 等确认不改文字。每次按住说话用一个新连接。Fun-ASR 的服务端模型串行解码，多人同时用会排队。

**How ​​to preview long sentences (`PartialStitch`)**

When Fun-ASR has a long sentence and there is no pause in the middle (VAD has not yet cut a sentence), it only uses the last 15 seconds (server parameters `--partial-window-sec`) to solve `partial`. The previous words will fall out of `partial`, and the whole paragraph will be put into `sentences` after the paragraph is finished. So when `partial_start_ms` becomes larger but `sentences` does not change, App connects parts of `partial` into the full text up to this moment:

1. Find where the beginning of the new copy falls among the displayed words: only compare letters and numbers, match the first 12 words one by one, and count the most matches, allowing individual words to be rewritten; if less than half or less than 3 words match, estimate in proportion to time.
2. The first 8 characters of the overlapping section will be used as shown (the beginning of the new one is at the front of the window, and the previous text is cut off, which is most likely to be misunderstood or duplicated). The next two copies will be replaced with new ones when two consecutive words are the same. Don't change in the middle of the English word; if you can't find the same one, replace the whole copy from the beginning of the window.
3. When the server puts this paragraph into `sentences`, it discards the retained words and uses the server's sentence instead.

This only affects the preview when pressed, the final text only uses the final result of the server.

### News from Bai Lian (`BailianProtocol`)

After connecting, send `run-task` (`header.action/task_id/streaming=duplex`, `payload.task_group=audio, task=asr, function=recognition, model, parameters{format=pcm, sample_rate=16000}, input{}`, task_id, each time generating a new 32-digit hexadecimal number), and wait for `task-started` before sending audio. In `result-generated`, pressing `sentence_id` in `payload.output.sentence` is a complete replacement of the same sentence. When `sentence_end` is true, the sentence is determined. After it is determined, the late intermediate result with the same number will not change it; if `heartbeat` is true, it will be skipped. After sending the audio, send `finish-task` (the same task_id) and wait for `task-finished` to end - if you don't wait, the last sentence will be lost. `task-failed` Only takes `error_code`, authentication and arrears (InvalidApiKey, AccessDenied, Arrearage, etc.) are reported as Key and are rejected. The general dictation message version (`qwen-audio-*`) does not give intermediate results by default, and adds `intermediate_result_enabled=true` to it at the beginning. This is the only difference based on the model name (without adding it, you cannot speak and produce words at the same time). When specifying the recognition language, `parameters.language_hints` only gives one language code (zh, en, ja, yue, ko; fun-asr-realtime only recognizes the first one), and does not pass it when it is automatic.

## Authentication and restrictions

`FunAsrProtocolTest`, `PartialStitchTest`, `BailianProtocolTest`, `LiveSpeechTest`, `LiveAsrTransportTest`, `LiveSpeechSettingsTest` Coverage: message samples from both companies (the self-built service sample is taken from the response of the real service, including the entire response of a non-stop speech of more than 40 seconds `app/src/test/resources/voice/funasr-long-utterance.jsonl`: Preview removes punctuation and each copy is the beginning of the final result), address normalization, no audio is sent before confirmation, whole copy replacement, tail package, only given after the end event `Final`, disconnection and timeout failure, cancellation, try connection, request header, handshake rejection without original words, Key encrypted access and deletion, select read and write and bad data return automatically, "deployment instructions" point to the documentation in the warehouse, and the settings page. WebSocket Test only connected to this machine MockWebServer.

```sh
./gradlew :app:testDebugUnitTest --tests 'com.hmx.assistant.voice.*'
```

It has been verified on a real machine: self-built (Fun-ASR-Nano real-time service in LAN), press and hold to speak while speaking, and then release the text to enter the input box; Bailian Beijing fills in Key and business space ID and then tries to connect, and press and hold to speak and the same comes out. Bailian's charges, delays and accuracy are subject to the actual account.

## material

2026-11-07 Check:

- [Fun-ASR 仓库](https://github.com/FunAudioLLM/Fun-ASR)（serve_realtime_ws.py、docs/realtime_demo.md）
- [Qwen3-ASR 仓库](https://github.com/QwenLM/Qwen3-ASR)（流式示例 examples/example_qwen3_asr_vllm_streaming.py；2026-11-18 核对）
- [百炼实时语音识别](https://help.aliyun.com/zh/model-studio/real-time-speech-recognition-user-guide)、[Fun-ASR 实时语音识别 WebSocket API](https://help.aliyun.com/zh/model-studio/fun-asr-realtime-websocket-api)
