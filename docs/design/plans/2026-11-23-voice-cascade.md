# Speech Cascade (Listen → Think → Speak) Implementation Plan

Prototype: `docs/design/prototypes/2026-11-23-voice-listen-speak.html` (approved).

## target

- In-app voice calls and AI make and receive calls by default following the path "Listen (ASR) → Think (Text LLM) → Say (TTS)", and the real-time speech model is reduced to an advanced option.
- Service Provider → Model Two Levels: A service provider fills in credentials once to bring out its listening/speaking/real-time model.
- There are more than ten built-in service providers, just fill in the fields you need.

## access point

Both calls only recognize `CallRealtimeSession` (PCM in, `VolcRealtimeEvent` out):

- AI Phone: `CallRuntime.runWork` → `RealtimeSelectionController.callProvider()` → `provider.connect(...)` → `CallPcmBridge`.
- Voice call: `VoiceCallOverlay` of `connect` → `VoiceCallSession` (requires `mika_request` tool).

The cascade is made into another `CallRealtimeSession` implementation, which is selected by the provider factory according to "call mode", and the event processing of `CallRuntime` / `CallPcmBridge` / `VoiceCallSession` does not change.

## module(`voice/cascade/`)

| Class | Responsibility |
|---|---|
| `FeedRecorder` | `StreamingRecorder` implementation, PCM is pushed from outside; all existing STT sessions (upload, beanbao streaming, FunASR, Bailian) can have call audio |
| `Pcm16` | Byte/sample conversion, linear resampling, WAV analysis |
| `UtteranceDetector` | Switch according to volume: adaptive noise floor, opening judgment, mute N second ending, upper limit of single sentence, leading buffer |
| `CascadeListener` | Open a STT session for each sentence and feed the audio. At the end release, take Final |
| `SentenceSplitter` | Cut sentences according to commas and periods for paragraph-by-paragraph synthesis |
| `CascadeSpeaker` | Paragraph by paragraph TTS → PCM → 24 kHz, `Audio` events; can be interrupted |
| `CascadeBrain` | "Think": Use `LlmBrain` (chat model + scrolling history + tool loop) in a unified manner. Give it `send_dtmf` on the phone; give it `mika_request` in the app - the result returned by the route is an English command written for the model. The model must go through it again before it can be spoken, so it will not be translated as it is in the app. |
| `CascadeVoiceSession` | Arrange the above blocks to produce the same event sequence as the real-time model; roughly interrupt |
| `CascadeEngine` | Press to select to assemble Listen/Speak/Think, for two kinds of calls |

Event convention: user speaks `UserSpeaking`, transliterates `UserTranscript(final, complete, current)`; answers `AssistantAudioStarted` → `AssistantTranscript` → `Audio`… → `AssistantTextEnded` → `AssistantAudioEnded`; interrupts `AssistantInterrupted`; `sendGreeting(text)` is synthesized as it is.

## Catalog and selection

`VoiceSelections` Add:

- `engine` (standard/real-time, default standard)
- `think` (light model / main model)
- `silenceMs` (default 1500)
- `bargeIn` (on by default)
- Phone only: `callEngine`, `callStt`, `callTts`, `callTtsVoice`; followed by null

## Service provider (`voice/vendors/`)

`VoiceVendors` Registration form: Each company provides fields, models (listening/speaking/real-time) and default timbres, and generates `VoicePresetPlan` when saving.

Multi-field credentials are mapped to the existing `VoiceCredentials` three slots without changing the storage format:

- Tencent: SecretId → appId, SecretKey → apiKey
- iFlytek: APPID → appId, APIKey → apiKey, APISecret → accessKey
- Azure: Area writing binding.region

New agreement:

| Capabilities | Agreements |
|---|---|
| Listen | ElevenLabs, Deepgram, Azure Short audio, Tencent sentence recognition, iFlytek dictation |
| Say | MiniMax T2A, Huoshan TTS, Bailian Qianwen TTS, ElevenLabs, Deepgram, Azure, Tencent, iFlytek |

OpenAI For compatible ones (Groq, Silicon Flow, Smart Spectrum), directly use `AudioTranscriptions` / `OpenAiSpeech` plus endpoint.

## interface

- Voice: Home page ① Listen/Speak/Call Method/Voice Service; ② Listen, ③ Talk, ④ Call Method, ⑤ Real-time Model, ⑥ Service Provider List, ⑦ Service Provider Details, ⑧ Add, ⑨ Fill in Credentials, ⑩ Result.
- Phone: ⑪ Answer the phone / make a call / record three tags plus ⚙, ready card; ⑫ listen and speak status during the call; ⑬ preparation list; ⑭ settings; ⑮ listening and speaking on the phone; ⑯ call audio; ⑰ rules; ⑱ opening remarks; ⑲ record details.
- New strings in 12 language directories.

## order

1. Directory selection and service provider registration form (JVM test)
2. New protocol (JVM test, as per official documentation)
3. Cascading engine (JVM test: cutting words, sentence cutting, event sequence, interruption)
4. Accessing two types of calls and readiness judgment
5. Interface and strings
6. Full single test, perf package, real machine page and one voice call

## Known limitations

- The built-in recognition of the mobile phone can only listen to the microphone, and the "listening" of the phone cannot use it; the preparation list will prompt you.
- The new real-time protocols (Bailian Omni, Gemini Live) are not connected this round, and the real-time protocol is still the volcano and OpenAI.
- Each interface is implemented according to public documents. If there is no real key, only the request/parsing single test is done.
