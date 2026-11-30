# Native offline speech recognition design

> Date: 2026-11-26 · Status: Implemented (2026-11-27; Approved on 2026-11-26) · Scope: Offline recognition of voice input (press and hold to talk, capsule). Does not include reading aloud, real-time calls, and file transcription

## 1. Why do it?

- **Many Android phones cannot support voice input. ** MAX Currently there are only two sources of voice input:
  - The identification service that comes with the mobile phone (`SystemSpeech`). Many models do not have this service, or they have it but do not respond.
  - Cloud models (`ProviderSpeech`, etc.). Users are required to find service providers themselves.

  When there is no recognition service available on the mobile phone and the user is not equipped with a voice model, `SpeechResolver` can only give `Why.NoSystemNoModel` or `Why.SystemNoResponse`, and voice input is completely unavailable.
- **The backup chain lacks an ending that will not fail. ** #880 Added a voice input backup chain, but the chain is all cloud models, which will encounter network disconnection, current limit and arrears. The local model can be used when the network is disconnected, has no current limit, and is suitable to be placed at the end of the chain.
- **privacy. ** Audio does not leave the phone.

**How ​​it works**: Any arm64 Android phone, download a voice pack of about 100–240 MB, and you can press and hold to speak offline. This voice package can be used alone or as a backup only.

## 2. Target, non-target, anti-target

**Goal**
1. A new voice input source "native offline model" is added: press and hold to speak, and then release the voice to recognize the entire segment.
2. The voice package is downloaded on demand and does not enter APK. The download source is reliable, available in China, and can be imported offline.
3. Each file is verified using SHA-256 written in APK. No matter where it comes from, only files that pass the verification will be recognized.
4. To access an existing voice directory:
   - Can be selected as a speech input model.
   - Can be put into `sttFallbacks` backup chain.
   - The "auto" mode is used when the phone's built-in recognition is not available.
5. Covers 13 interface languages ​​for MAX, each with recommended voice packs.

**Non-target (not done in the first version)**
- Streaming offline recognition of words produced while speaking.
- Read aloud offline (TTS). System TTS basically has it, with low priority.
- Live calls and AI dictation for incoming and outgoing calls (`callStt`).
- Transcribe existing audio files (`batchModel`). Long audio should be cut into segments first and done separately.
- 32-bit devices (armeabi-v7a) and x86 devices.
- GPU, NPU acceleration.

**Anti-target (if it occurs, it will be considered a failure, even if the function can run)**
- Any model weights appear in APK, or the size of APK explodes as a result (see §7 Budget).
- Download and load executable code from the network (`.so`, dex). Recognition libraries must be distributed with APK.
- Files that failed the verification were loaded.
- Using mobile data to download hundreds of MB without the user's knowledge.
- When the built-in recognition of the mobile phone is available, it is "automatically" quietly switched to the offline model, and the experience becomes worse.

## 3. Constraints

- **Universal Android**: Only use public API, not specific to any brand (CLAUDE.md).
- **License**:
  - Each voice package must come with its own license file and source.
  - Register on the open source license pages at `licenses/THIRD_PARTY_NOTICES.md` and App.
  - The recognition library sherpa-onnx is Apache-2.0.
- **Release channel**:
  - The voice package is placed in a special Release in the `wangzan101/MAX` warehouse.
  - This Release **cannot be the "latest release"**: the in-app update reads `/releases/latest` (`MaxLinks.LATEST_RELEASE_API`, `UpdateProbe`). Mark it as pre-release, or publish as `make_latest=false`.
- **Storage**:
  - Put it in the internal directory of the application and do not backup it. Now `BackupEngine.excludedDirs` only has `sandbox` and `library-attachments`, and the voice package directory needs to be added.
  - Check remaining space before downloading.

## 4. Solution (selected)

| Plan | Practice | Choices |
|---|---|---|
| A. Direct connection to upstream | Download by file from HuggingFace, or download the whole package of sherpa-onnx on GitHub | Domestic direct connection HuggingFace is not available; the whole package contains two sets of fp32, int8 and test audio (SenseVoice. The whole package is 1 GB. In fact, it only takes about 230 MB); it becomes invalid if the upstream name is changed; the license is dispersed |
| B. MAX Self-hosting | Put the streamlined files into Release of your own warehouse, APK comes with a list | Reuse the existing GitHub mirror chain and verification; maintain the list and confirm that each model is allowed to be redistributed |
| **C. B Mainly, add backup sources and manual import (selected)** | List multiple sources for each file in the same list: MAX Release (mirror chain) → HuggingFace Official (fixed to a certain submission) → Manual import | Trust only anchored in APK SHA-256, so there can be multiple sources; there is a way out when the main source is down or completely offline. |

Maintainer 2026-11-26 selected C and confirmed that the model can be placed on Release in his own warehouse.

## 5. Design

### 5.1 Voice package and list

**Voice package** is a set of files for a model. The first version prepares four packages, of which `whisper-small-int8` is an optional package:

| Package id | Model | File (only int8) | Size (including license file) | Recommended interface languages | License |
|---|---|---|---|---|---|
| `sensevoice-small-int8` | SenseVoice Small (FunAudioLLM / Ali) | `model.int8.onnx`, `tokens.txt` | 240 MB | zh-Hans, zh-Hant, en, ja, ko (can also recognize Cantonese) | FunASR Model License 1.1: You can use, copy, modify, and share. The source and author must be indicated, and the model name must be retained. |
| `dolphin-base-ctc-int8` | Dolphin base CTC (DataoceanAI) | `model.int8.onnx`, `tokens.txt` | 104 MB | vi (limited effect), fa (not tested, limited effect) | Apache-2.0 |
| `whisper-base-int8` | Whisper base (OpenAI) | `base-encoder.int8.onnx`, `base-decoder.int8.onnx`, `base-tokens.txt` | 161 MB | id; es, pt, ru, tr, ar (limited effect); and all language backends | MIT (OpenAI whisper) |
| `whisper-small-int8` | Whisper small (OpenAI) | `small-encoder.int8.onnx`, `small-decoder.int8.onnx`, `small-tokens.txt` | 375 MB | None. Optional package: more accurate, but slower and takes up more memory (see §8.1) | MIT (OpenAI whisper) |

The above table has been modified according to the actual measurement of §8 (2026-11-26). "Limited effect" means that the actual measurement did not meet the accuracy requirements of §7, but it is the best among the first three packages. See §8 for exact repositories, commits, file sizes, and hashes.

The **list** is `app/src/main/assets/voice-models/catalog.json`, published with APK, which is the trust anchor. Actual format (generated by `tools/voice-models/publish.py` from `packs.json`, see `voice/ondevice/VoicePackCatalog.kt` for parsing):

```json
{
  "schema": 1,                       // 清单结构版本，对不上算打包错误
  "release": "https://github.com/wangzan101/Mika/releases/download/voice-models-v1/",  // Release 下载前缀，所有包共用
  "packs": [
    {
      "id": "sensevoice-small-int8",
      "version": 1,
      "backend": "sherpa-onnx",         // 用哪个推理后端跑（§5.4.1）
      "family": "sense_voice",          // 后端里的模型类型；sherpa-onnx 里对应离线识别的模型配置
      "displayName": "SenseVoice Small",
      "languages": ["zh", "en", "ja", "ko", "yue"],      // 模型能识别的语言（ISO 639 语言部分）
      "recommendedFor": ["zh-Hans", "zh-Hant", "en", "ja", "ko"],  // App 界面语言代码，与 AppLanguage 一致（印尼语是 id，不是 in）
      "files": [
        { "name": "model.int8.onnx", "role": "model", "size": 239233841, "sha256": "c71f0ce0…cd51" },
        { "name": "tokens.txt", "role": "tokens", "size": 315894, "sha256": "f449eb28…a1dc" },
        { "name": "LICENSE", "role": "license", "size": 5306, "sha256": "7dba975a…84f8",
          "url": "https://raw.githubusercontent.com/modelscope/FunASR/58830eca4012644aac0c3218c3ccc7d98f003fda/MODEL_LICENSE" }
      ],
      "license": { "name": "FunASR Model License 1.1", "file": "LICENSE", "attribution": "SenseVoice Small by FunAudioLLM (Tongyi Lab, Alibaba Group), …" },
      "upstream": "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/2365baeacb507f821a0c8120fcee3d484dba7a07/"
    }
  ]
}
```

- Release 地址是顶层 `release` 加 `<包id>--<文件名>`。上游地址是包的 `upstream` 加文件名；文件不在那里时（许可文件）在这个文件上单独写 `url`，同样固定到提交。
- The license file itself is also listed as a file in `files`, verified together, and placed in the installation directory.
- The list will only be updated when a new version App is released. App Do not read the list from the Internet, so others cannot change what it wants to download.
- To change the model or correct the hash, send a version App.

**Publish script** `tools/voice-models/publish.py` (development script, put `tools/`):
1. According to the fixed commit, pull the required files from HuggingFace and check with SHA-256 given by the upstream.
2. Attached is the license file.
3. Upload to `voice-models-v1` Release, labeled pre-release, or set to `make_latest=false`.
4. Generate the size and hash in `catalog.json`.

Release filenames are prefixed with the package id (e.g. `sensevoice-small-int8--model.int8.onnx`) because GitHub Release attachments do not support directories.

### 5.2 Download

Reuse the download mechanism in `about/`: `ProxiedApkDownload`'s approach, `UpdateMirrors`'s user image list, `NetProxy` application proxy. Pull out a **universal downloader with verification**, App and update it in common with the voice package. Do not write a separate set for the voice.

The current `ProxiedApkDownload` is "only the next file in the process can be moved at the same time, `start` will cancel the previous one", so this step is **reform**, not just moving. After transformation, the following must be met:
- One task can download multiple files.
- App Update and voice pack are independent tasks and do not cancel each other.
- The same voice package can only have one task at the same time.

- **Source order**:
  1. The user's GitHub mirror (`UpdateMirrors`, the order in which the user is ranked) plus the Release address.
  2. Official Release address.
  3. HuggingFace Fixed submitted address.

  If a source fails or the verification fails, replace it with the next one.

- **Address Check**: `ApkIntegrity.requireTrustedDownloadUrl` Now only accepts addresses ending in `.apk`. It needs to be generalized, or another equally strict version needs to be written, which only accepts addresses in the list and "image prefix + list address".
- **逐文件下载**：先写 `<文件>.part`，大小和 SHA-256 都对上才改名。每个文件分别换来源，不要求整包从同一个来源下完。
- **The whole package of atoms takes effect**:
  1. 下到 `voice-models/.staging/<包id>-<版本>/`。
  2. 所有文件都通过后，改名为 `voice-models/<包id>/<版本>/`。
  3. Then delete the old version.

  There is no separate "installed" record file: the version directory is there, every file in the list is there and the size matches, even if it is installed (see §5.2 "Verification Timing").

  Clear staging when it fails, and the installed old version will not be affected.
- **Network**: The voice package is only started when the user clicks "Download" and is not automatically downloaded in the background, so **not bound to Wi-Fi**. The method is the same as manually downloading App updates: go to `NetProxy` without binding to the network.
  - Before starting, use `ConnectivityManager.isActiveNetworkMetered()` to judge: if it is a network billed by traffic (mobile data, hotspot, etc.), a pop-up window will pop up to indicate the size, and the user will confirm before downloading.
  - Without binding Wi-Fi, users who use the SOCKS application proxy can also download (the path binding Wi-Fi does not accept SOCKS, see `ProxiedApkDownload.kt`'s `wifiBoundClient`.
- **Space**: Check the remaining space before downloading. There must be at least the package size plus a certain margin (the specific value is determined by the implementer). If it is not enough, it will prompt directly and the download will not start.
- **Progress and Interruption**: The settings page displays progress and can be canceled. After the process is killed, it is considered a failure and the user can try again. Whether to support `Range` breakpoint resumption is decided by the implementer, and it may not be done in the first version.
- **Verification Timing**: Verify once after downloading. After that, only the size is checked every time it is loaded, and the hash is not recalculated every time, because 230 MB is too slow. When loading fails, it prompts "The voice package is damaged, please download it again."

### 5.3 Manual import

For users who are completely offline or cannot download from all sources.

- There is "Import from file" on the voice pack card on the settings page.
- Use the system file selector to select a zip, the content is the file of the package, with or without the package id subdirectory. You can also select multiple files separately, and the interaction is determined by the implementer.
- Check file names, sizes, and SHA-256 against the list one by one when importing. Install only after everything is correct. Follow the same staging and rename process as in §5.2.
- Files that are not in the list are ignored; files that are missing or have incorrect hashes are rejected and the file is specified.
- A "copy download address" is provided on the card, and users can download it on their computer and then copy it to their mobile phone.

### 5.4 Recognition engine

- **Dependencies**: sherpa-onnx's Android AAR, use fixed version (the latest when writing the design is v2.0.3).
  - Select the version of "static link onnxruntime" and only keep `arm64-v8a`.
  - AAR is not on Maven: put in a repository (e.g. `app/libs/`) and note SHA-256, or build from source. It is decided by the implementer, but the version must be fixed and reproducible.
  - Add `THIRD_PARTY_NOTICES.md`.
- **Non-arm64 device**: This source is not provided, and the interface states "This device does not support offline identification". Follow the sandbox's treatment of arm64 (comment for `app/build.gradle.kts`).
- **Usage**: For the offline recognizer of sherpa-onnx (`OfflineRecognizer`), match the model configuration of `sense_voice`, `whisper` or `dolphin` according to the `family` field in the list, and press `role` for the file to match the location in the configuration, not the file name. Input is 16 kHz mono PCM, `PcmRecorder` and `Wav` This is the format now and needs to be confirmed when implementing.
- **Language parameters**:
  - SenseVoice and Whisper support specified languages and also support automatic.
  - What is passed in at runtime is the identification language tag (such as `zh-CN`, `SystemSpeech.speechTag(...)` from `VoiceInput`), not the interface language code.
  - Take the language part of the tag (`zh`, `en`...) and compare it with `languages` in the list: specify the language if it is in it; if not, use automatic detection.
- **Timeout**: Currently, the entire segment recognition can wait up to 30 seconds each time (`ProviderSpeech.TRANSCRIBE_TIMEOUT_MS`), and the timeout is recorded as `ModelError.Network`. This item cannot be applied to local recognition, otherwise a false "unable to connect" will be displayed on the slow machine, or it will be switched to the cloud model when the network is disconnected.
  - The local recognition limit is: 3 times the audio duration, at least 30 seconds.
  - The time to load the model for the first time is not included in the upper limit. Loading starts in the background when you press Talk, and occurs simultaneously with recording.
  - Timeouts are recorded as local errors (see §5.5 "Failure Classification") and are not recorded as network errors.
- **Loading and Memory**:
  - The model is loaded in the background thread when used for the first time, and will persist thereafter.
  - Released when idle for a period of time, or when the system `onTrimMemory`. How long it remains idle is up to the implementer.
  - Loading failure (file corruption, insufficient memory) is converted to `VoiceModelError`.
- **Threads**: Identifies running on `Dispatchers.Default`, and the number of threads is the smaller of "CPU core number and 4". The implementer can adjust based on the actual measurement in §8.

### 5.4.1 Extensible: can be connected to any speech-to-text model

The first version only contains three packages, but the structure does not tie these three. There are three situations when receiving a new model. The further down the line, the greater the changes:

| New model | What to change |
|---|---|
| sherpa-onnx Supported types (in addition to the three packages, there are Paraformer, Zipformer, Moonshine, FireRedASR, NeMo, etc.) | Just add one item to `catalog.json` and publish one version App; do not write code |
| sherpa-onnx Supported types but not yet included here | `SherpaOnnxBackend` Add a `family` configuration mapping (a branch) |
| Other reasoning libraries (such as whisper.cpp, Vosk) | Write a new `OnDeviceSttBackend` implementation and register it in the registry; the library is released with APK (anti-goal: do not download executable code) |

**Interface** (all in the `voice/ondevice/` package of `app`, the pure Kotlin part can be tested on JVM):

```kotlin
/** 一个推理后端，比如 sherpa-onnx。按清单的 backend 字段找到它。 */
interface OnDeviceSttBackend {
    val id: String                                   // "sherpa-onnx"
    fun supports(family: String): Boolean            // 这个后端认不认这种模型
    fun abiSupported(): Boolean                      // 这台设备能不能跑（arm64 检测）
    /** 加载一个已安装、已校验的包；失败抛 OnDeviceSttException。可能很慢，在后台线程调。 */
    fun load(pack: InstalledVoicePack, options: EngineOptions): OnDeviceSttEngine
}

/** 加载好的一个模型，常驻内存，直到 close。 */
interface OnDeviceSttEngine : AutoCloseable {
    /** 16 kHz 单声道 PCM 进、文字出。language 是 ISO 639 语言部分，null 是自动检测。 */
    suspend fun transcribe(pcm: ShortArray, language: String?): String
}

data class EngineOptions(val threads: Int)

/** 清单里一个包，加上安装位置；files 按 role 取路径。 */
data class InstalledVoicePack(val entry: VoicePackEntry, val dir: File) {
    fun file(role: String): File
}
```

- `OnDeviceBackends` is the backend registry, the same as `VoiceAdapterRegistry`: pass in the list during construction, and replace it with false when testing.
- `OnDeviceSttAdapter` (§5.5) only recognizes these two interfaces and does not know the existence of sherpa-onnx.
- When parsing the manifest, packages where `backend` is not in the registry, or `supports(family)` is false, will not be displayed (the old version App will not crash after reading the new manifest).
- **Not available in the first version**: Users can import models that are not in the list (custom models). Then the user needs to ensure that the file is trustworthy. The trust anchor is no longer just the hash in APK, but must be designed separately. The interface is not in the way: the custom package is also a `VoicePackEntry`, but from a different source.

### 5.5 Access the voice directory

- **New protocol**: `SttProtocol` plus `OnDevice` (serialization name is fixed).
- **Service and model storage directory snapshot**:
  - When installing the voice package, write the following into the directory snapshot (`VoiceCatalogSnapshot`):
    - Fixed service `VoiceService("on-device", …, VoiceAccount.None)`, written when first installed.
    - 这个包对应的 `VoiceModel`：`stt = SttBinding(SttProtocol.OnDevice, endpoint = 包id)`，`origin = Builtin`。
  - It exists in the snapshot like other models, so the sorting logic of `requireModel`, `backupsFor`, `VoiceCatalogStore` (`fallbackUsable`, `pruneSelections`) does not require special processing.
  - It cannot be generated temporarily every time like `android-system`: then it will be deleted from the backup chain every time it is sorted.
- **When the file is not available** (restoring from backup: the snapshot is backed up, but `voice-models/` is not backed up; or the file is deleted or damaged):
  - The models and selections in the snapshot are retained and not deleted quietly.
  - When using it, the message "Voice package is not installed": `VoiceModelError.IncompleteConfig`, bring the reason that can be distinguished by the interface.
  - The interface marks "download required" on the selection list and voice pack card. After downloading, users can use it directly without re-selecting.
- **When the user deletes the voice package on the card**: Delete the file and delete the corresponding model in the snapshot.
  - That's what's selected: Back to Auto, not Off on existing model deletion (`VoiceCatalogStore.pruneSelections` is now set to `SttSelection.Off`).
  - Reason: The existing rules are set to off in order not to quietly switch to a service provider that costs money; while "automatic" will only use the phone's built-in recognition or other local voice packages, without spending money or leaving the phone.
  - So we need to add a special case here and add a test to fix it.
  - If it exists in the backup chain, delete it according to the existing rules.
- **Adapter**: `SttAdapters` plus a `OnDeviceSttAdapter`.
  - `utterance()` Returns the transliteration of "WAV in, text out" so that it automatically works with `transcribeChain` and `VoiceFallbacks`.
  - `start()` Use `ProviderSpeech` (`PcmRecorder` to record and then transcribe after letting go), which is consistent with the existing recognition of the entire paragraph.
  - When empty text is recognized, it is treated as the existing "not heard clearly".
- **Backup chain**: `OnDevice` Add `UTTERANCE_STT_PROTOCOLS` so that it can be used as both the chain head and backup. Does not go through the key pool because it is `VoiceAccount.None`.
- **Failure Classification**: Each failure of this machine will replace the next model (`VoiceFailover.canTryNext` is true). Reason: When the local model is used as the chain head, the user is equipped with cloud backup, hoping that someone will take over when the local machine fails.

  | This machine failed | mapped to | whether to change to the next one |
  |---|---|---|
  | Voice pack not installed or file missing | `VoiceModelError.PackMissing` (category `INCOMPLETE_CONFIG`) | Yes (existing rule: `INCOMPLETE_CONFIG` is true) |
  | File corruption, model load failure, out of memory | `VoiceModelError.OnDeviceFailed` (category `SYSTEM_UNAVAILABLE`) | Yes (existing rules are true) |
  | Recognition timeout (§5.4) | Same as above, **not** `ModelError.Network` | yes |
  | Empty text recognized | Not considered a failure, treated as "did not hear clearly" | No |

  When it is at the end of the chain, if it fails, this error will be prompted to the user. When not at the head of the chain, `VoiceFailover.run` will skip the incompletely configured bit before trying, which is also the existing behavior.
- **"Automatic" does not use the backup chain**: Maintain the status quo. `backupsFor` Returns the backup chain only when a specific model is selected. The backup chain is a usage of "selecting a specific model". "Automatic" will originally choose between the phone's built-in recognition and the native voice package.
- **Do not use local voice package for calls** (first version):
  - Like `SYSTEM_STT_REF`, exclude `OnDevice` models from `CascadeEngine.listenRef`.
  - Voice packets are not shown in the dictation model selection list for in-app calls and AI incoming and outgoing calls.
  - Reason: Whisper Every 5 seconds of speech takes about 4 seconds to produce a word, and the delay in a call is too high. Users who only have offline voice packs will receive `StandardBlocker.NoListenModel` for calls, which is the same as current users who only use the built-in recognition on their mobile phones. Later, when the actual measured speed is enough, let it go alone.
- **"Automatic" order**: Change the `SpeechChoice.Auto` branch of `SpeechResolver`, and the model corresponding to Auto when `VoiceInput` opens a session.
  1. The phone’s built-in recognition can be used → use it (no change, it can produce words while speaking).
  2. Otherwise, there is a voice pack installed and recommended for the currently recognized language → use it.
  3. Otherwise, if there is any installed speech package → use it (auto-detection is used if the model does not support this language).
  4. Otherwise, maintain the status quo (`Why.SystemNoResponse` or `Why.NoSystemNoModel`), but add an entry to the prompt: "Download offline voice package".

  To meet the anti-goal: only use the offline model when the built-in recognition of the mobile phone cannot be used.

### 5.6 Interface

- **Voice Settings** (`voice/ui/`) Added a new section "Offline Voice Packs", each pack contains one card. Card shows:
  - Name, supported languages, size, license.
  - Status: Not downloaded/Downloading (progress, cancelled)/Installed (version, space occupied, deleted)/Damaged (re-download).
  - "Import from file" "Copy download address".
  - The package recommended for the current interface language is ranked first and marked "Recommended".
- **In the selection list of voice input models**, the installed packages are listed with other models and marked "Local·Offline".
- **`Why.NoSystemNoModel` / `Why.SystemNoResponse` prompt**, add a direct entrance.
- **Does not promote downloads on first launch. **
- **Copywriting**: All 13 languages must be translated and approved by `python3 tools/i18n/translations.py check`.
- **Accessibility**: Progress and status must be readable by screen readers.

### 5.7 Storage location and cleanup

- 安装目录：`filesDir/voice-models/<包id>/<版本>/`，staging 目录是 `filesDir/voice-models/.staging/`。
- `BackupEngine.excludedDirs` Add `voice-models`, and the backup description states "The voice package is large in size and will not be backed up. Please download it again after recovery."
- App Clean up the remaining staging directories and directories of non-current versions at startup.
- If the version of a package in the list has been upgraded, the old installed version can still be used; the card displays "New version available", and it is up to the user to decide whether to update. No automatic download.

## 6. Test

- **Unit Test(JVM)**
  - Manifest parsing, and consistency of the manifest itself:
    - Each package comes with a license file, and the hash is 64-bit hexadecimal.
    - `recommendedFor` for all packages combined cover all 13 interface language codes for `AppLanguage` (`zh-Hans`, `id`, etc.).
  - Identifies the mapping of language tags (`zh-CN`, `id-ID`, etc.) to the model language.
  - Natively recognized timeouts, and failure classification (§5.5 table).
  - After restoring from backup, the referenced voice package is no longer there: Select Keep and "Requires Download" is displayed.
  - Return to "Auto" after deleting the selected voice package; exclude voice packages from calls.
  - Downloader: Sources are switched in sequence; if the verification fails, the source fails; staging and the atomicity of rename; cancel; insufficient space.
  - Import: missing files, multiple files, incorrect hash, with or without subdirectories.
  - Address verification only permits list addresses and "image prefix + list address".
  - Directory access: cleanup selection and backup chain after uninstallation; `eligible` includes `OnDevice`; Auto four-step sequence.
  - Backup exclusions.
- **Instrument testing (real machine)**
  - The status switching and screen reading copy of the voice pack card.
  - Use a small model or real model of the test fixture to run "WAV in, text out" once.
  - The cloud model at the head of the backup chain failed intentionally and the offline model took over.
- **Release script**: Single test of `tools/voice-models`, covering hash checking and file name splicing.

## 7. Budget and acceptance

- **APK Volume**: arm64 package increase ≤ 20 MB (static link onnxruntime arm64 part), measured during implementation and written into PR. When the general package only takes `.so` of arm64, the increment is the same.
- **Recognition speed** (mid-range arm64 machine, about Snapdragon 7 series or equivalent): 5 seconds of speech on SenseVoice ≤ 1.5 seconds to produce words, and ≤ 4 seconds on Whisper base (excluding the time of loading the model for the first time). If it is not achieved, please write down the actual measured data in PR, and then decide whether to change the model or accept it.
- **Memory**: resident increase after loading ≤ 400 MB (SenseVoice int8). Low-memory devices may be recycled by the system, with a loading failure prompt indicating the problem.
- **Accuracy**: 10 daily commands are recorded in each interface language (such as "open settings" and "send a message to mom to say you'll be there later"). The recommended packages can generally be recognized correctly. Languages ​​that do not meet the standards will be replaced by other packages, or marked as "limited effect".

## 8. Verification before implementation

1. The actual effect of Dolphin on vi, in, ar, fa, tr, ru, and Whisper base on es, pt. Revised recommendation table in §5.1 by results.
2. Get the exact repositories and pinned commits for the three packages on HuggingFace, along with the exact file lists and sizes.
3. Confirm the actual volume of the arm64 part in the sherpa-onnx v2.0.3 static link version AAR, and whether its Kotlin API is `OfflineRecognizer` plus `OfflineModelConfig`.
4. Confirm the output form of SenseVoice for Traditional Chinese (simplified or traditional). If conversion is required, the first version will not be converted yet and will be explained in PR.

### 8.1 Verification results (2026-11-26)

**How to measure**
- There is no live recording. Run on Mac using sherpa-onnx 2.0.3 package Python, 4 threads.
- Audio is synthesized using macOS `say` and converted to 16 kHz mono WAV. One system voice per language.
- 10 daily commands in each language that all mean the same thing (open settings, text mom to say you'll be late, turn on Bluetooth...).
- The error rate is calculated by words for China, Japan and Korea (CER), and the error rate for other languages ​​is calculated by words (WER). Remove punctuation and unify capitalization before comparison; convert both Chinese characters to simplified Chinese first.
- "Nearly correct" means that the error in a sentence does not exceed 20%. At least 7 of the 10 sentences are close to being correct, which is considered to be a standard.
- **Synthetic speech is cleaner than real people, and the actual effect will be worse. ** The speed and memory on the mobile phone are not tested in this step, but will be tested on the real machine during implementation.

**1. Effects of each language** (each cell: error rate / number of nearly correct sentences; bold fonts are recommended packages)

| Interface language | SenseVoice | Dolphin | Whisper base | Conclusion |
|---|---|---|---|---|
| zh-Hans | **0.00 / 10** | 0.00 / 10 | 0.06 / 8 | Meet the standard |
| zh-Hant | **0.00 / 10** | 0.00 / 10 | 0.04 / 8 | Meets the standard, but the output is simplified (see 4) |
| en | **0.02 / 10** | Not supported | 0.00 / 10 | Compliant |
| ja | **0.03 / 10** | 0.10 / 9 | 0.17 / 7 | Meet the standard |
| ko | **0.04 / 9** | 0.18 / 6 | 0.11 / 7 | Meet the standard |
| id | Not supported | 0.26 / 5 | **0.16 / 7** | Compliant |
| ru | Not supported | 0.33 / 5 | **0.21 / 6** | Limited effect |
| es | Not supported | Not supported | **0.33 / 5** | Limited effect |
| pt | Not supported | Not supported | **0.33 / 4** | Limited effect |
| tr | Not supported | Not supported | **0.32 / 4** | Limited effect |
| vi | Not supported | **0.21 / 5** | 0.34 / 4 | Limited effect |
| ar | Not supported | 0.73 / 1 | **0.61 / 0** | Limited effect, basically unrecognizable |
| fa | — | — | — | Not tested: macOS There is no Persian sound, and there is no Persian sample audio in the three model warehouses. |

- fa Recommended Dolphin: Dolphin There is fa in the official language list, trained for Middle Eastern languages. No actual test, marked "limited effect".
- Dolphin does not actually support en, es, pt, tr. The output when identifying these languages ​​is messy and cannot be used as a guide for them.
- Whisper base Most of the errors are mishearing of near-syllable words, not truncation.
- Also tested Whisper small (int8, 375 MB, as an optional package `whisper-small-int8` put into the first version): es 0.10 / 8, pt 0.06 / 9, ru 0.09 / 9, vi 0.11 / 7, all meet the standard; tr 0.29 / 5, ar 0.55 / 0 still does not meet the standard. It's about 2.7 times slower on Mac than base, with 5 seconds of speech estimated to be around 10 seconds on a mobile phone. It is not recommended for any language; es, pt, ru, vi Whether to recommend it instead will be determined by the real machine speed test during implementation.
- Real machine measurement during implementation (arm64 flagship processor, 4 threads): 5 seconds of voice Whisper small takes 2.0–2.9 seconds (es 2.7, pt 2.0, ru 2.9, vi 2.7); the same batch of sentences es 0.04 / 9, pt 0.09 / 8, ru 0.09 / 9, vi 0.09 / 8, significantly better than Whisper base (es 0.33, pt 0.26, ru 0.21) and Dolphin (vi 0.21). However, the process memory during recognition is about 0.85 GB (budget 400 MB; Whisper base about 0.42 GB, which is also slightly exceeded), and the speed on mid-range machines has not been measured. **Decision**: The default recommendation remains unchanged, es, pt, ru still recommend Whisper base, vi still recommend Dolphin; Whisper small are left as optional packages and are not recommended for any language. It is up to the maintainer to decide whether to push it in the future. You can consider doing a capability test based on memory size (recommended only for mobile phones with enough memory).

**2. Repositories and files** (all exported by sherpa-onnx author csukuangfj on HuggingFace, pinned to the commit below)

| package id | repository | commit | file (bytes) |
|---|---|---|---|
| `sensevoice-small-int8` | `csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17` | `2365baeacb507f821a0c8120fcee3d484dba7a07` | `model.int8.onnx` 239,233,841；`tokens.txt` 315,894 |
| `dolphin-base-ctc-int8` | `csukuangfj/sherpa-onnx-dolphin-base-ctc-multi-lang-int8-2025-04-02` | `1f3a53d0ecf658f8b0974e2cfde368eee40732fa` | `model.int8.onnx` 103,729,802；`tokens.txt` 504,662 |
| `whisper-base-int8` | `csukuangfj/sherpa-onnx-whisper-base` | `bb53ee204431c90d314c1cc08d28d23e5b7927cc` | `base-encoder.int8.onnx` 29,120,534；`base-decoder.int8.onnx` 130,672,026；`base-tokens.txt` 816,730 |
| `whisper-small-int8` (optional, more accurate, but slower and takes up more memory, not recommended for any language) | `csukuangfj/sherpa-onnx-whisper-small` | `8f3c18b358db4d1f2fc1eae49d75cd20989e4309` | `small-encoder.int8.onnx` 112,442,483; `small-decoder.int8.onnx` 262,226,114; `small-tokens.txt` 816,730 |

- After downloading, I checked one by one: the large model file is consistent with the LFS SHA-256 given by HuggingFace, and the small file is consistent with the hash of git blob. SHA-256 for each file is written into the manifest by the publish script.
- SenseVoice There is also a `…-int8-2025-09-09` repository. It is ASLP-lab a version fine-tuned with Cantonese data (WSYue-ASR), not the official general version, so don’t use it.
- **The license file is not in the HuggingFace warehouse**. It needs to be taken from the original warehouse of the model and fixed to submission:
  - SenseVoice: `modelscope/FunASR` of `MODEL_LICENSE`, commit `58830eca4012644aac0c3218c3ccc7d98f003fda`. HuggingFace `LICENSE` in the warehouse only has one line of link and cannot be used as a license file.
  - Dolphin: `DataoceanAI/Dolphin` of `LICENSE` (Apache-2.0), commit `bb70b9c0cab1235b8458141819c0ba92773d3b41`.
  - Whisper: `openai/whisper`'s `LICENSE` (MIT), shared by two Whisper packages, commit `6e3be77e1a105e59086e3e21ff5f609fd6fa89a5`.
  - So there is no alternate source of license files on HuggingFace. The source address of the publishing script must be recorded separately according to the file, and cannot be spelled after `upstream`.

**3. sherpa-onnx AAR**
- v2.0.3 is the latest official version (2026-11-22). The file name of the statically linked version is `sherpa-onnx-static-link-onnxruntime-2.0.3.aar`, 39,999,115 bytes, SHA-256 `7744a3a8f08f017d59c2d8ed8d9b700345561f5abe9f4e06dc6eaef3a0b977b4` (consistent with the one given by GitHub).
- arm64-v8a has only one `libsherpa-onnx-jni.so`, 24,914,464 bytes, unsigned. About 9.3 MB after compression. MAX With `useLegacyPackaging = true`, `.so` is compressed in APK, so the arm64 packet increases by approximately 9–10 MB, within the 20 MB of §7.
- AAR also contains libraries of armeabi-v7a, x86, and x86_64 (a total of about 30 MB after compression), which must be excluded during packaging, leaving only arm64-v8a.
- Kotlin API is consistent with the design, package name `com.k2fsa.sherpa.onnx`:
  - `OfflineRecognizer(assetManager = null, config)`, loaded with file path. The constructor will throw an exception if the configuration is incorrect.
  - `createStream()`、`decode(stream)`、`getResult(stream).text`、`release()`。
  - `OfflineStream.acceptWaveform(samples: FloatArray, sampleRate)`: What you want is a floating point number from -1 to 1, not `kotlin.ShortArray`, you need to convert it yourself.
  - `OfflineModelConfig` contains `senseVoice`, `whisper`, `dolphin`, and shared `tokens`, `numThreads`.
  - `senseVoice.language`: The empty string is automatic, or it can be zh, en, ja, ko, yue. `whisper.language`: empty string is automatic. `dolphin` No language parameter, always automatic.
- **Whisper To set a stream option**: v2.0.3 By default, the speech can produce up to 6 tokens per second, and short commands will be truncated. Each stream calls `setOption("max_tokens_per_second", "25")` before `decode`. This is how the table above is measured.
- Whisper has two language codes that differ from ISO: `iw` for Hebrew and `jw` for Javanese.

**4. Traditional Chinese**: SenseVoice and Dolphin are output in simplified Chinese, all 10 sentences are in simplified Chinese. According to the original plan, the first version will not be converted, as explained in PR. Whisper base When zh is specified, a mixture of simplified and traditional characters is output.

**Speed ​​Reference** (Mac, for reference only): Voice processing time per second, SenseVoice is about 0.015 seconds, Dolphin is about 0.008 seconds, Whisper base is about 0.08 seconds, Whisper small is about 0.23 seconds.

## 9. Things decided after review (the designer’s judgment can be overturned by the maintainer)

The reviewer raised 6 questions after reading through them from the perspective of the implementer. They were all formulated by the designer according to the conventions of existing code and written in the corresponding sections above:

1. The voice package model is saved in the directory snapshot and is not generated temporarily; when the file is no longer available, it remains selected and marked "Requires download" (§5.5).
2. Return to "Auto" after deleting the selected voice package, and set it to "Off" if it does not follow the existing deletion model rules (§5.5).
3. Version 1 calls do not use voice packets (§5.5).
4. Native recognition has its own timeout (audio duration × 3, minimum 30 seconds, not including loading), and timeouts are not counted as network errors (§5.4).
5. The download is not bound to Wi-Fi, and the metered network must be confirmed first. SOCKS The proxy can still be used (§5.2).
6. "Auto" does not require a backup chain (§5.5).

In addition, three corrections were made according to the code:
- Language codes are changed to `zh-Hans`, `id`.
- The classification of local machine failure has been changed to specify the mapping instead of "according to existing rules".
- The downloader needs to be modified, not just extracted.

## 10. Leave it to the implementer to decide

- How to extract the universal downloader from `about/`, and in which package (app layer, such as `net/` or `download/`).
- AAR Whether to put it into the warehouse or build it from source.
- Release Attachment naming rules, breakpoint resumption, remaining space, idle release time, and number of identification threads.
- Specific interaction when importing: select a single zip or select multiple files.
- The specific layout of the voice pack card follows the existing `ListRow(…)` and other components.

## 11. Documentation

- Updated when implemented `docs/dev/architecture.md` §16 "Voice Input": Add offline sources, voice package list, download and import, Auto sequence.
- Add sherpa-onnx to `licenses/THIRD_PARTY_NOTICES.md` and three models.
- Write a paragraph about "offline voice package" in the user document: where to download it, how to import it, and how much space it takes up.
