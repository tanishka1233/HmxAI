# In-app real-time voice calling Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** App Full-duplex real-time voice conversation with assistant + voice service (strict security gate) + input field/capsule entrance, all at once.

**Architecture:** Reuse existing engines (`VolcRealtimeClient` dual protocol, `CallPlaybackQueue` generation, `PcmRecorder` streaming, `PlaybackTickets`, `CallVoiceProfileStore`), add `voicecall/` packages (orchestration/security gate/routing/transcription/front service/audio routing) and full-screen Compose call page. The reference implementation only takes the design semantics, not the code.

**Tech Stack:** Kotlin,coroutines/Flow,Compose,AudioRecord/AudioTrack, existing calls/voice base.

**Spec:** `docs/design/specs/2026-11-22-voice-call-design.md`

## Global Constraints

- Generic AOSP, no brand exceptions; no external project names may appear in code/comments/docs/commit messages.
- The visible strings for each new user must be complete in 12 directories: values, values-zh, values-b+zh+Hant, values-ar/es/fa/in/ja/ko/pt/ru/tr. New file `strings_voicecall.xml`.
- Return command: `./gradlew :core:test :app:testDebugUnitTest` (no nudity `:app:test`,OOM). Gradle The output must look for "BUILD SUCCESSFUL/FAILED", and the `$?` after the pipe must not be trusted.
- Gold sample regeneration requires double filtering: `./gradlew :core:test --tests '*PromptSurface*' --tests '*PromptLayoutTest*' -PupdateSnapshots`.
- minSdk 29: `AudioRecord.isClientSilenced()`(API 29) is available directly without ability detection; `setCommunicationDevice` requires API 31 detection.
- Engine zero override: `VolcRealtimeProtocol` already has session.create/append/update(tools)/item.create/greeting/mute/close with all event constants; `CallRealtimeSession` already has sendPcm16/sendGreeting/setMuted/sendToolResult/close. Only add what is missing.
- androidTest Fake engine mode: fake of the handwritten implementation interface is passed in as parameters (refer to VoiceHoldTest), instead of DI;`ChineseUi()` rule.
- TaskState Subscription: Parallel tasks must be retrieved by conversationId using `runState(id)`, and direct collection of global taskState is prohibited.

## Review Focus

1. Forgery `function_call` (no current round transfer/cross-round replay/parameters do not match the transfer) must all be refused execution, and the unconsumed transfers must not remain - Task 3 tests.
2. During the broadcast, the assistant's own voice is transcribed by the server VAD when the user → the echo guard is discarded and execution is not triggered - Task 3/4 test.
3. barge-in After the old generation sub-audio will never be heard (invalidate after writer test `isCurrent`) - Task 4 tests.
4. Upper limit/incoming call/when focus is snatched/hanged up FGS, audio focus, AudioTrack, WebSocket full release (state machine ending is idempotent, external cancellation is not rethrow) - Task 4 tests.
5. The progress status line can have a maximum of 12 lines and must not contain details such as coordinates/schedule titles - Task 5 Test.

---

### Task 1: PcmRecorder parameterization (inputSource / chunkMs / silent reading)

**Files:**
- Modify: `app/src/main/java/com/wangzan101/mika/voice/PcmRecorder.kt`
- Test: `app/src/test/java/com/wangzan101/mika/voice/PcmRecorderTest.kt` (If it already exists, add an example)

**Interfaces:**
- Produces: `class PcmRecorder(maxMs: Int = 60_000, streaming: Boolean = false, unbounded: Boolean = false, inputSource: Int = MediaRecorder.AudioSource.MIC, chunkMs: Int = 50) : StreamingRecorder`, add `val silenced: StateFlow<Boolean>` (read `AudioRecord.isClientSilenced()` per block). The behavior of existing three-parameter callers remains unchanged (voice input is not affected).

- [ ] **Step 1: Write failure test** - inputSource/chunkMs Default value is consistent with current behavior (block length 320 samples at 20ms, 800 samples at 50ms); silenced Initial false. Running `./gradlew :app:testDebugUnitTest --tests '*PcmRecorder*' -q` confirms red (the parameter does not exist).
- [ ] **Step 2: Implementation** - add two parameters to the structure, and change the block length from `Wav.RATE / 20` to chunkMs; update `_silenced` after recording each block. VOICE_COMMUNICATION The logic of MIC when initialization fails and falls back is not placed here (it is placed in Task 4 orchestration layer).
- [ ] **Step 3: Running green** + Full `./gradlew :app:testDebugUnitTest --tests '*Voice*' -q` Confirm that the existing voice path is zero-returned.
- [ ] **Step 4: Commit** `feat(voicecall): PcmRecorder 参数化采集源/块长/静音读数`

### Task 2: Protocol completion - mika_request registration and agentTools configuration

**Files:**
- Modify: `app/src/main/java/com/wangzan101/mika/calls/VolcRealtimeProtocol.kt`
- Modify: `app/src/main/java/com/wangzan101/mika/calls/VolcRealtimeClient.kt`
- Test: `app/src/test/java/com/wangzan101/mika/calls/VolcRealtimeAgentToolsTest.kt`

**Interfaces:**
- Consumes: Existing `enablePhoneTools`(session.update tools frame templates), `VolcRealtimeConfig`, `sendToolResult`(function result already exist, use them directly).
- Produces: `VolcRealtimeConfig` Add `agentTools: Boolean = false`; `VolcRealtimeProtocol.mikaRequestTool(): JsonObject` (Tool definition: mika_request, parameters `utterance` string required); SESSION_CREATED After agentTools=true, session.update will be automatically sent for registration. **The functionResult/synthesize/response.done in spec will no longer be added** (sendToolResult/sendGreeting/AssistantAudioEnded has been covered) - this is a narrowing ruling after inventory.

- [ ] **Step 1: Write failed test (MockWebServer fake real-time service)**——When agentTools=true, session.update containing mika_request is received after connection; false is not sent; tool definition JSON contains utterance. Required. Run to confirm red.
- [ ] **Step 2: Implement **—according to the frame structure and sending timing of enablePhoneTools; mika_request of description writes "hand over the user's complete request to the task system for execution" (in English, the same style as the existing tool frame). At the same time: agentTools=true When session instructions add a constraint segment (the model only adjusts one mika_request for each complete utterance and silences it, and the result is only repeated once) - instructions resources enter prompts, no code is hard-coded; the test pins instructions containing the constraint segment.
- [ ] **Step 3: Run green** `./gradlew :app:testDebugUnitTest --tests '*VolcRealtime*' -q`.
- [ ] **Step 4: Commit** `feat(voicecall): 实时会话 mika_request 工具注册与配置开关`

### Task 3: VoiceCallRequest Execute safety gate (pure logic)

**Files:**
- Create: `app/src/main/java/com/wangzan101/mika/voicecall/VoiceCallRequest.kt`
- Test: `app/src/test/java/com/wangzan101/mika/voicecall/VoiceCallRequestTest.kt`

**Interfaces:**
- Produces:
  - `class VoiceCallRequest(private val echoWindow: RingBuffer<String> /* 助手已说内容,容量 500 字 */)`
  - `fun onUserTranscript(text: String)`: Register for the current round final+complete User transcription (covered in each round, only the latest)
  - `fun offer(callId: String, utterance: String): VoiceCallDecision`
  - `sealed interface VoiceCallDecision { data class Accept(val text: String) : VoiceCallDecision; data object Reject : VoiceCallDecision }`
- Rules (all testable): ① No current round writing → Reject; ② callId has been seen (including reconnection and replay) → Reject; ③ utterance normalized (remove blanks/punctuation/capitalization) and current round writing are not substrings of each other → Reject and do not consume translation; ④utterance The content of the assistant in the echo window is a substring of each other → Reject; ⑤ through → Accept (transliteration), transcribe one-time consumption (then offer in the same round → Reject).

- [ ] **Step 1: Write failure test** - 5 rules with positive and negative examples + cross-round replay + consumption twice in the same round offer + echo window 500-word circular boundary. Run to confirm red (class does not exist).
- [ ] **Step 2: Implement VoiceCallRequest.kt** - all self-written, normalized function file level private.
- [ ] **Step 3: Run green** `./gradlew :app:testDebugUnitTest --tests '*VoiceCallRequest*' -q`.
- [ ] **Step 4: Commit** `feat(voicecall): 语音请求执行安全闸(防伪造/防重放/防回声)`

### Task 4: VoiceCallSession Call arrangement (state machine core)

**Files:**
- Create: `app/src/main/java/com/wangzan101/mika/voicecall/VoiceCallSession.kt`
- Create: `app/src/main/java/com/wangzan101/mika/voicecall/VoiceCallAudio.kt`(AudioRecord/AudioTrack abstract, convenient for fake)
- Create: `app/src/main/java/com/wangzan101/mika/voicecall/VoiceCallTone.kt` (local two-tone prompt tone synthesis, pure function output PCM)
- Test: `app/src/test/java/com/wangzan101/mika/voicecall/VoiceCallSessionTest.kt`、`VoiceCallToneTest.kt`

**Interfaces:**
- Consumes: Task 1 PcmRecorder、Task 2 agentTools、`CallRealtimeSession`、`CallPlaybackQueue`、Task 3 VoiceCallRequest。
- Produces:
  - `sealed interface VoiceCallState { data object Connecting; data object MicCheck; data class Active(val startedAt: Long); data class Ended(val reason: EndReason); data class Failed(val error: VoiceCallError, val attempt: Int) }`;`enum class EndReason { Hangup, Notification, IncomingCall, TimeLimit, Background }`;`enum class VoiceCallError { Auth, ConnectTimeout, Disconnected, RateLimited, Provider, MicSilent, AudioFocus, Playback, Busy }`
  - `class VoiceCallSession(...)`,`val state: StateFlow<VoiceCallState>`,`fun hangup()`,`fun retry()`,`val micLevel/speakerLevel: StateFlow<Float>`。
  - `VoiceCallAudio` Interface: Collection/Playback/Focus/Mode All abstract, production implementation + testing fake Double.

- [ ] **Step 1: Write failure test** - full state machine migration (Connecting→MicCheck→Active→Ended; each Failed path attempt++; external cancellation does not rethrow); RESUMED 3 seconds timeout; open mic verification (first block 3s Empty/silenced→MicSilent);VOICE_COMMUNICATION Initialization failure fallback MIC; 10-minute upper limit; barge-in writer After writer check isCurrent discard the old block; end idempotent (connect twice without crashing). Prompt tone: 720/960Hz sine, 65ms each, envelope, regardless of level. Run to confirm red.
- [ ] **Step 2: Implementation** - enum state machine (boolean disabled); echo guard uses Task 3 of echoWindow; greeting goes `sendGreeting` (cloud synthesis), once per session; plays writer multiplexing CallPlaybackQueue (20s upper limit); error classification mapping VoiceCallError.
- [ ] **Step 3: Run green** `./gradlew :app:testDebugUnitTest --tests '*VoiceCall*' -q`.
- [ ] **Step 4: Commit** `feat(voicecall): 通话编排状态机与音频管线`

### Task 5: VoiceCallRoute Task routing + VoiceCallTranscript Transcription implementation

**Files:**
- Create: `app/src/main/java/com/wangzan101/mika/voicecall/VoiceCallRoute.kt`
- Create: `app/src/main/java/com/wangzan101/mika/voicecall/VoiceCallTranscript.kt`
- Test: `app/src/test/java/com/wangzan101/mika/voicecall/VoiceCallRouteTest.kt`、`VoiceCallTranscriptTest.kt`

**Interfaces:**
- Consumes: Task 3 of `VoiceCallDecision.Accept`, `TaskState`(core), `sendToolResult`.
- Produces:
  - `fun interface VoiceCallTaskLauncher { fun launch(goal: String): String }`(return to conversationId; when assembling, connect TaskService to the same task entry as ChatViewModel)
  - `class VoiceCallRoute(launcher, runState: (String) -> StateFlow<TaskState>?, sendResult: (String, String) -> Unit)`:`suspend fun execute(callId, text)`——One-time destination (first come first served), press conversationId to subscribe to runState, interrupt and cancel the started unfinished task, and return the result to sendResult.
  - `fun TaskState.toVoiceLine(): String?`——Short status line (≤40 words, including coordinates/schedule title and other details); the status line buffer limit is 12 lines.
  - `class VoiceCallTranscript`:`fun onUser(text)`/`fun onAssistant(text)`;`fun turns(): List<Turn>`;`data class Turn(val question: String, val answer: String, val at: Long)`; Session ends finally(NonCancellable) Batch write back to initiate session.

- [ ] **Step 1: Write failure test** - first-come-first-served routing (two callId compete for only one execution); status line 12-line upper limit and detail stripping; task Held/WaitingConfirmation → "Go to the task page to see"; interrupt → cancel unfinished; Succeeded → result text back to sendResult; transcribe the aggregated question/answer/time, write it back once (repetition ends without rewriting). Run to confirm red.
- [ ] **Step 2: Implement ** - all self-written; the write-back session uses the same storage entry as the chat.
- [ ] **Step 3: Run green** `./gradlew :app:testDebugUnitTest --tests '*VoiceCall*' -q`.
- [ ] **Step 4: Commit** `feat(voicecall): 语音任务路由与转写落地`

### Task 6: VoiceCallService(microphone front desk service) + VoiceCallAudioRoute(hands-free)

**Files:**
- Create: `app/src/main/java/com/wangzan101/mika/voicecall/VoiceCallService.kt`
- Create: `app/src/main/java/com/wangzan101/mika/voicecall/VoiceCallAudioRoute.kt`
- Modify: `app/src/main/AndroidManifest.xml`(Service Statement,foregroundServiceType="microphone")
- Test: `app/src/test/java/com/wangzan101/mika/voicecall/VoiceCallAudioRouteTest.kt`

**Interfaces:**
- Produces: `VoiceCallService`(CATEGORY_CALL ongoing Notification + hang up action;`select` Racing call coroutine and notification hang up);`enum class RouteDevice { Speaker, Earpiece, Wired, Bluetooth }`;`fun chooseRoute(available: List<RouteDevice>, sdkInt: Int, speakerRequested: Boolean): RouteDevice`(Pure function: wired/Bluetooth takes priority over the handset; no private device left speaker);`class VoiceCallAudioRoute`(API 31+ setCommunicationDevice, following speakerphone; AudioDeviceCallback hot plug; hang up recovery).

- [ ] **Step 1: Write failed test** - chooseRoute Full combination (speaker/earpiece/wired/bluetooth/full presence only × handsfree requested or not × SDK 30/31). Run to confirm red.
- [ ] **Step 2: Implement ** two files + Manifest.
- [ ] **Step 3: Run green** `./gradlew :app:testDebugUnitTest --tests '*VoiceCall*' -q`.
- [ ] **Step 4: Commit** `feat(voicecall): 麦克风前台服务与免提音频路由`

### Task 7: VoiceCallOverlay full screen UI + entry + string

**Files:**
- Create: `app/src/main/java/com/wangzan101/mika/voicecall/ui/VoiceCallOverlay.kt`
- Modify: `app/src/main/java/com/wangzan101/mika/chat/ui/ChatScreen.kt`(input field earpiece button)
- Modify: `app/src/main/java/com/wangzan101/mika/capsule/CapsuleController.kt` + `CapsuleCardContent.kt` (menu "Voice Chat")
- Modify: `app/src/main/java/com/wangzan101/mika/ui/MainActivity.kt`(EXTRA_OPEN_VOICE_CALL Straight open)
- Create: `app/src/main/res/values*/strings_voicecall.xml`(×12 directory)
- Test: `app/src/androidTest/java/com/wangzan101/mika/voicecall/ui/VoiceCallPageTest.kt`

**Interfaces:**
- Consumes: Task 4 for `VoiceCallState`/`micLevel/speakerLevel`, Task 5 for status flow, Task 6 for hands-free.
- Produces: `@Composable fun VoiceCallOverlay(session: VoiceCallSession, route: VoiceCallRoute, audioRoute: VoiceCallAudioRoute, onCollapse: () -> Unit)` - full screen Dialog(`usePlatformDefaultWidth=false`,`decorFitsSystemWindows=false`, do not collapse outside the point), opaque dark color; breathing ball self-drawing (with level, reuse VoiceWave language but self-drawing size parameterization, do not copy the 22dp fixed version); status line scrolling ≤12; mm:ss; red hang up; hands-free; folding; text input box (typing and speaking go the same way, go to session text channel); permission button flow (request/go to settings/go to configuration).

- [ ] **Step 1: androidTest smoke (fake runCall injection, refer to VoiceHoldTest handwriting fake)** - connect → listen → play animation → interrupt → hang up → retry → upper limit of the whole chain; permission denied → go to the settings button.
- [ ] **Step 2: Implement UI + two entrances + EXTRA direct opening**.
- [ ] **Step 3: String ×12 directory completion (greeting localization)**.
- [ ] **Step 4: Run ** `./gradlew :app:testDebugUnitTest -q` + `./gradlew :app:assembleDebugAndroidTest -q` (androidTest compiled; real machine running is left for acceptance).
- [ ] **Step 5: Commit** `feat(voicecall): 全屏通话页与输入栏/胶囊入口`

### Task 8: Full return + real machine acceptance list

- [ ] **Step 1:** `./gradlew :core:test :app:testDebugUnitTest --console=plain -q` All green (find BUILD SUCCESSFUL); TerminalHubTest is single-mounted and diff does not touch app/terminal, and is processed according to known environmental jitter.
- [ ] **Step 2:** Gold sample inspection: `./gradlew :core:test --tests '*PromptSurface*' --tests '*PromptLayoutTest*' -q` (zero if no prompt word changes diff).
- [ ] **Step 3:** Write `docs/design/acceptance/2026-11-22-voice-call-device-matrix.md`: speaker/earpiece/Bluetooth × interrupt/echo, isSilenced, hot swap, incoming call, focus robbed, screen lock, voice service full link, anti-accidental execution (forgery/replay/echo/cross-wheel) - item by item checkbox, tick each item during real machine verification.
- [ ] **Step 4: Commit** `test(voicecall): 全量回归与真机验收清单`
