# Voice model unified access design

Date: 2026-11-22  
Status: Approved (2026-11-22)  
Working branch: `worktree-voice-model-integration`

## 1. Goals and Reasons

MAX's voice input, answer reading, and real-time voice calling are supposed to be only three ways to use:

```text
语音输入 → STT：音频 → 文字
回答朗读 → TTS：文字 → 音频
实时通话 → Realtime：音频 ↔ 音频 + 事件
```

The problem now is not that the function itself is complex, but that the three models are connected to each other:

- STT There are different configuration forms such as chat service provider model, streaming service with independent credentials, self-built service and system identification; the chat service provider model will also use one second of silence to try multiple protocols in sequence.
- TTS Reuse the chat service provider, but you need to write a global "Read Only" mark on the service provider's model, which affects chat, picture viewing, backup, and model groups.
- Realtime Also has independent configuration, credentials, selections, and test status.

Only one thing to do this time: **Use the same set of voice model directories and adapter mechanisms to access STT, TTS, Realtime, and then let the three functions uniformly take models from here. **

The goal is to process it only once when connecting to a speech model in the future: configuring services, declaring capabilities and protocols, testing, and being used by functions. The function code no longer knows the specific service provider, and no longer guesses the protocol.

## 2. Scope

### do

- Establish a unified data structure for speech services, speech models, and model selection.
- Establish three types of adapter registration and creation mechanisms: STT, TTS, and Realtime.
- Migrate all existing speech models, protocols, credential references, selections, and test states.
- Provides a unified voice model management page; existing voice input, reading and real-time settings pages are read from the same directory.
- Remove the silent auto-guessing protocol and the global "read only" runtime rule.
- Also register Android system identification and system TTS as built-in speech models; system TTS uses the standard `TextToSpeech` API to supplement a non-streaming adapter.
- Preserve the actual request and response behavior of existing protocols and supplement configuration, migration, adapter and settings page testing.

### Don't do it

- Does not override recording, player, audio focus, Bluetooth routing or background services.
- No redoing of live calls, carrier calls, task execution, or approval logic.
- No new cloud service providers will be added.
- No local model downloads, wake words, or continuous conversation new features.
- This time, we will not repair the existing media bug for ordinary reading and real-time calls; we will open a separate task for processing.
- The main loop of the chat model is not reconstructed, and the chat and image viewing models are not incorporated into the voice directory.

## 3. Solution selection

### A. Continue to expand the existing configuration

Keep three sets of writing paths `SpeechChoice`, `VoiceChoice`, and `CallVoiceProfile`, and only make a unified entrance on the interface.

Advantages: Few changes. Disadvantages: The bottom layer still has three sets of configurations and three rules. New models still need to be processed separately, and the global "reading only" coupling is still there. Not adopted.

### B. Independent voice directory, reuse existing account and protocol implementation (adopted)

Create a new voice directory to uniformly save voice services, model capabilities, protocols and selections. Existing chat service providers can be cited as account sources; voice-owned services are still saved by the voice directory. Existing STT/TTS/Realtime protocol implementations are gradually linked to the unified adapter registry.

Advantages: There is really only one model access method for voice, and there is no need to rewrite the chat account system and existing protocols. Disadvantages: Requires a complete migration of the old configuration and temporarily retains migration-compatible code.

### C. Put all voice protocols into chat `Provider`

Continue to expand the protocol types and model usage of chat providers.

Advantages: Ostensibly one less storage class. Disadvantages: Speech-specific protocols can backfire on chat testing, model groups, and usage choices, which is where the current coupling comes from. Not adopted.

## 4. Core model

### 4.1 Separation of services, models and selections

Three concepts are no longer mixed into one `Choice`:

```text
VoiceService：服务是谁，账号和凭据从哪里取
VoiceModel：这个服务里的哪个模型，能做什么，分别使用什么协议
VoiceSelection：语音输入、朗读、实时通话当前各选谁，以及音色/语言等使用偏好
```

The recommended data form is as follows, and the field names can be adjusted according to the project style during implementation:

```kotlin
enum class VoiceCapability { STT, TTS, REALTIME }

data class VoiceModelRef(
    val serviceId: String,
    val modelId: String,
    val capability: VoiceCapability,
)

data class VoiceService(
    val id: String,
    val name: String,
    val account: VoiceAccount,
)

sealed interface VoiceAccount {
    data class ExistingProvider(val providerId: String) : VoiceAccount
    data class VoiceOwned(val secretId: String) : VoiceAccount
    data object None : VoiceAccount
}

data class VoiceModel(
    val serviceId: String,
    val id: String,
    val displayName: String,
    val stt: SttBinding? = null,
    val tts: TtsBinding? = null,
    val realtime: RealtimeBinding? = null,
)
```

Capabilities are derived directly from the non-empty binding, without saving a separate boolean value that may conflict with the protocol. The same model can have STT, TTS, Realtime binding at the same time; it can also have only one of them. `VoiceModelRef` with capabilities, so the same model still has clear configuration when used with different capabilities.

### 4.2 The protocol is explicitly configured

Each binding contains an explicit protocol, no more guessing based on model names or detection results:

```text
SttBinding
├── AndroidSystem
├── AudioTranscriptions
├── ChatInputAudio（明确记录 data 写法和是否附转写指令）
├── GeminiInline
├── DoubaoStreaming
├── FunAsrStreaming
└── BailianStreaming

TtsBinding
├── AndroidSystem
├── OpenAiSpeech
└── GeminiTts

RealtimeBinding
├── VolcDuplex
└── OpenAiRealtime
```

The non-secret parameters required by the protocol are placed in the corresponding binding, such as address, region, resource ID, and business space. The key is only provided by the account source and does not enter `VoiceModel`.

The existing five types of `TranscribeMethod` are mapped to explicit configurations one by one during migration without re-detection. If there are different ways of writing the custom chat audio protocol, select it explicitly in the advanced settings and not automatically rotate it.

### 4.3 Usage preferences do not belong to the model definition

Tone, speaking speed, language recognition, automatic reading switch, etc. continue to belong to the usage settings:

- `SpeechSettings` Preserve system health information and STT usage preferences, change the current model to `VoiceModelRef` selection.
- `VoiceSettings` Retains `enabled`, `autoRead`, `speakTool`, timbre, speaking speed, flow preference and word limit, and the current model is changed to `VoiceModelRef`.
- Live calls retain their own usage policy and current Realtime selections.

These settings no longer save a copy of the protocol; the protocol is always taken from the model in the catalog.

## 5. Unify directory and account

### 5.1 `VoiceCatalogStore`

Add a unique voice directory, responsible for:

- Add, delete, modify and check services, models and account sources.
- Connection test, proficiency verification status of each model.
- Read and save the current STT, TTS, Realtime selection, or provide a unified read and write interface to existing usage settings.
- Invalidate old verification status after configuration change.
- Non-secret configurations are written atomically; secrets are still stored encrypted under existing `KeyCipher`.
- Provide the same state stream to the settings page and adapter factory to avoid reading one set from different pages.

When the directory is damaged, the old configuration must not be cleared or silently returned to the default. Continue to use the old path until the migration is completed; after the migration is completed, the damage should be displayed as "Voice configuration read failed" and the repair entry should be retained.

### 5.2 Reuse the chat service provider account, but do not reuse the chat usage rules

`ExistingProvider(providerId)` means using the address of the existing chat service provider, Key, request header and model directory:

- The voice directory does not copy this Key.
- When adding a voice model, you can directly select an existing service provider, and then select STT/TTS/Realtime capabilities and protocols.
- Service provider saving and chat model testing are separated. When only voice is configured, the chat tool call test is not sent.
- After the chat service provider is modified, its voice model is quoted to use the new account information, and the verification status is invalid according to the configured fingerprint.
- Before deleting the service provider, list the voice models that reference it; after the user confirms, delete these voice models together, and the selection in use will return to a safe unconfigured state and be clearly prompted. Leave no unexplained dangling references.

`VoiceOwned` is used for voice-only accounts, such as existing standalone streaming ASR and Realtime configurations. It is still managed uniformly by the voice directory and does not open a separate set of settings.

`None` is used with Android system models and self-built services that do not require credentials.

## 6. Unified Adapter

### 6.1 One registry, three conversation interfaces

Added `VoiceAdapterRegistry`, click "Capability + Protocol" to find the adapter. The user only submits the model reference and parameters for this time:

```text
STT adapter     → 创建现有 SpeechSession
TTS adapter     → 创建现有 TtsModel / StreamingTtsModel
Realtime adapter → 创建现有 CallRealtimeSession
```

The three interfaces remain different and there is no universal interface that contains all methods. Unified are: configuration, registration, creation, testing and error classification.

Existing `VoiceInput`, `ReadAloud`, Realtime sessions no longer select implementations by provider or model name, but instead:

```text
当前 VoiceModelRef
→ VoiceCatalogStore 读模型与账号
→ VoiceAdapterRegistry 找适配器
→ 返回原有会话/模型对象
→ 走现有功能逻辑
```

When the system capability does not have the RecognitionService or TTS engine, the model will still remain in the directory, but the status will be unavailable, and setup guidance will be provided; it cannot disappear silently, nor can it be secretly switched to a paid model.

### 6.2 Migrating existing implementations

- STT: Preserve `SystemSpeech`, `ProviderSpeech`, `DoubaoSpeech`, `LiveSpeech` and existing protocol parsing. The request construct of `Transcriber` is reused according to the explicit protocol and no longer calls `detect`.
- TTS: Preserve existing OpenAI Speech, Gemini TTS and streaming capabilities. Added system TTS adapter.
- Realtime: Keep the existing two real-time protocols, events and session implementations, and hang the connection configuration to the unified adapter factory.

The first version of the system TTS uses `TextToSpeech.synthesizeToFile` + `UtteranceProgressListener` to generate a complete WAV, and then gives it to the existing `VoicePlayer`. This does not introduce a second set of playback paths, nor does it change the existing reading logic. Initialization, missing language data, missing engines, composition failures, cancellation, and `shutdown` are all handled within the adapter; streaming capabilities are declared as false.

## 7. Unify testing and errors

### 7.1 Distinguish between preservation, connection testing and proficiency verification

- **Save**: Only perform local verification. You can save it as "Unverified" and do not force networking.
- **Connection test**: It only proves that the address, authentication and protocol handshake are available. The interface cannot say "the voice is normal".
- **Capability Verification**: Real verification based on model type.

Proficiency verification method:

- STT: The user presses and holds to say a sentence to display the true transcription. It is forbidden to use one second of silence to automatically determine the protocol.
- TTS: Synthesize a test text and start playing it from the real playback path; prompts for synthesis failure and playback failure respectively.
- Realtime: Only the connection status is recorded if the connection is successful. Audio verification continues to use the existing real device verification record and cannot be replaced by handshake.

Return to unverified after configuration, account or protocol changes. Preserve existing audio verification records for Realtime and migrate them as per the new model reference.

### 7.2 Unified error classification

Adapter boundaries map existing errors to speech common categories:

```text
配置不完整 / 缺凭据 / 鉴权失败 / 模型或能力不支持 /
网络失败 / 超时 / 限流 / 协议响应错误 /
系统能力不可用 / 用户取消
```

Each protocol retains the original errors on the server side for diagnosis, but the function page only handles unified categories. Canceling does not count as failure. Do not confuse unresponsive recognition service, microphone being occupied, or authentication failure into "microphone unavailable".

## 8. Settings page

Add a new "Speech Model" directory page, grouped by service, and the model rows directly display `STT`, `TTS`, `Realtime` capabilities.

When adding or editing, display corresponding fields according to capabilities:

1. Select an existing service provider account, or create a new voice-specific service.
2. Fill in the model and declare one or more capabilities.
3. Explicitly select the protocol for each capability; fill in the default protocol for preset services, and custom services can be modified in advanced settings.
4. Save as unverified, or perform corresponding tests.

The selection pages for voice input, reading aloud, and real-time calls still exist, but they are only responsible for "selecting which available model + usage preference" and no longer create a set of service configurations for each.

The model list interface can be used for display if it has clear modal information; if not, it allows manual filling. Capabilities may not be determined by model name, nor may multiple protocols be called sequentially to determine capabilities.

## 9. Migration of old configuration

Use one-time, retryable, atomic commit migrations:

1. Read existing `SpeechChoice`, `VoiceChoice`, `CallVoiceProfile` and their account information.
2. Create new services and models. Use `ExistingProvider` for shared chat accounts; use `VoiceOwned` for voice-only configurations and securely migrate credentials.
3. Stably retain the original ID or generate a deterministic migration ID to avoid duplicate services caused by retries.
4. Original STT protocol value-by-value mapping; TTS retains protocol, timbre, speech rate, and streaming preferences; Realtime retains all configurations, current selections, connection tests, and audio verification records.
5. After the new directory, selection and migration markers are all written successfully, the new path is switched to at runtime.
6. If any step fails, the old path will continue to be used and the next startup will be tried again; half of the functions must be newly configured and the other half of the functions may be quietly returned to the default.
7. The old data remains a read-only rollback copy after migration and is no longer written. After the new version is verified, compatible code and old data are deleted in a separate cleanup task.

After the migration is complete:

- `Provider.ttsModels` is only used as a migration input for reading old data and will no longer participate in chat, picture viewing, backup, model group or voice runtime judgment.
- Whether the chat model is available is determined by chat capability information and actual chat testing; whether the voice model is available is determined by voice catalog declaration and verification.
- `Transcriber.detect` and silent detection paths are no longer called by the settings page or runtime.

## 10. Acceptance

### 10.1 Directory and Migration

- The same service can register three models STT, TTS, Realtime, or one model can declare multiple capabilities.
- After each existing STT, TTS, Realtime configuration is migrated, the protocol request parameters and current selection will be the same as before migration.
- Multiple Realtime configurations, independent credentials, region configurations, and audio verification records are not lost.
- Migration interruption can be retried without duplication, loss of selections, or leakage of plaintext keys.
- There are clear behaviors for account modification, deletion, directory damage and missing references.

### 10.2 Access and use

- Add a TTS-only service without sending a chat test request; it can be used for reading after saving.
- When adding a STT model only the protocols explicitly selected by the user are used, no silent detection or multi-protocol rotation occurs.
- The three usage entrances are all created and implemented through the same directory and adapter factory, without branching by model name.
- The existing protocol's golden request/response test remains passed.
- When a certain capability is not supported, block it before selecting or clearly mark it in the directory, and do not wait until runtime to report an unexplained error.

### 10.3 System model and real machine

- When there is an available system TTS, reading can be completed without Key; missing engine, missing language data and synthesis failure are all guided by settings.
- System identification and system TTS are all tested based on public capabilities, without branching by manufacturer or build number.
- Validated on formal performance packages on real Android devices: System STT, System TTS, One Bulk STT, One Streaming STT, One Streaming TTS, and Onboard and Select Migration for existing Realtime.
- This time only access and basic functions are verified, and it is not used to replace complete audio routing, interruption and long call acceptance.

## 11. Implement split recommendations

The detailed task plan will be written after the design is approved, and the sequence is fixed as:

1. Speech catalog, model references, adapter registry and tests.
2. Existing STT/TTS/Realtime adapter is connected and the new directory is read-only at runtime.
3. Atomic old configuration migration and old path rollback.
4. The unified settings page is separated from account saving/testing.
5. System TTS built-in adapter.
6. Delete the silence detection and global "read only" runtime rules, and clean up the old paths after completing the regression.

Keep every step reversible and don't compress all changes into one big unverifiable commit. Implementers can adjust the class name and file location, but cannot change the following established directions: unified voice directory, three adapters, explicit protocols, reusing accounts but not chat usage rules, lossless migration of old configurations, and not rewriting media and real-time call logic.
