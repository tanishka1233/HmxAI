# MAX Voice — Open-Source Voice-Assistant Discovery and Integration Plan

> **Status:** research and integration plan, read-only analysis. No code, dependency, model, or build changes were made at audit time.
>
> **Audit basis (verified 2026-12-08):** repository `/mnt/sdcard/AIProjects/HMXAI`, branch `feature/max-english-ai`, HEAD `b284db8f1f957f3aac111c0a1b08e8c8af2db7ff`, working tree clean.
>
> **Scope:** inspect MAX's existing voice stack first, verify candidate repositories and licenses from primary sources, compare the five best options, and recommend an STT/TTS/wake-word/realtime combination with a phased plan.

---

## 0. JARVIS-first priority update (2026-12-10)

This plan remains the canonical voice/wake-word reference. The product priority
has changed: voice is now a **primary JARVIS-first capability**, not a later
phase.

Current status verified on `main` at `45deab4`:

| Layer | Status | Note |
|---|---|---|
| System and on-device STT | Implemented | System recognizer, sherpa ONNX packs, streaming providers |
| TTS | Implemented (cloud-first) | System TTS and provider TTS; offline TTS not instantiated |
| Realtime duplex | Implemented | Existing provider duplex paths |
| Cascade voice | Implemented | STT -> think -> TTS, sentence streaming, barge-in |
| VAD | Partial | Energy-based `UtteranceDetector`; no neural VAD adapter |
| Wake word | **Missing** | No keyword spotter, no wake service |
| Speaker verification | Missing | No owner-only voice gate |
| Offline full duplex | Missing | Offline path is cascade only |
| Device reach | Partial | On-device models are arm64-only |

Priority order for the JARVIS-first roadmap:

1. Wake word "Hey MAX", with optional short "MAX", opt-in only, on-device before
   any cloud call.
2. Neural VAD gate for fewer false accepts and better barge-in.
3. On-device TTS fallback for offline and low-connectivity use.
4. Speaker verification for owner-only commands.
5. Voice quality and privacy evaluation.
6. Optional server orchestration only behind a user-hosted relay.

Non-negotiable constraints from this plan still apply: no GPL-3.0 or no-license
code, no non-commercial pretrained wake models as a default, no always-on cloud
audio, no new binary dependency when the shipped sherpa AAR already provides the
needed capability.

The detailed integration design, model options, licenses and phase estimates in
sections 1-9 below remain valid. The ordering above supersedes only the earlier
phase numbering for wake word and VAD.

---

## 1. Method and verification rules

- Sources: GitHub REST API `/repos/{owner}/{repo}` and `/search/repositories` (queried 2026-12-08), raw `README` / `LICENSE` / build files, Hugging Face model cards, and the actual MAX sherpa AAR (`app/libs/sherpa-onnx-2.0.3-static.aar`) inspected with `unzip` and class listing.
- A repository was accepted only if it exists (HTTP 200), has an identifiable license, shows recent `pushed_at`, and is not archived — unless explicitly noted as reference-only.
- License compatibility is judged against MAX's **Apache-2.0** root license (`LICENSE`). GPL-3.0 code cannot be linked into an Apache-2.0 application without relicensing the app; CC BY-NC-SA models are non-commercial; "NOASSERTION" requires manual review.
- No models were downloaded and no APK was built.

## 2. What MAX already has (do not duplicate)

| Capability | Existing implementation | Files |
|---|---|---|
| System STT | Android `SpeechRecognizer`, on-device/cloud detection | `voice/SystemSpeech.kt`, `SpeechResolver.kt` |
| On-device STT | sherpa-onnx 2.0.3 AAR, SenseVoice/Whisper/Dolphin packs | `voice/ondevice/SherpaOnnxBackend.kt`, `VoicePackCatalog.kt`, `OnDeviceEngines.kt` |
| Streaming STT | Doubao, FunASR, Bailian, ElevenLabs, Deepgram, Azure, Tencent, Xfyun, OpenAI/Gemini | `voice/LiveAsr.kt`, `StreamingAsr.kt`, `ProviderSpeech.kt`, `vendors/*` |
| TTS | Android system TTS + OpenAI, Gemini, Volc, Bailian, MiniMax, ElevenLabs, Deepgram, Azure, Tencent, Xfyun | `voice/SystemTtsEngine.kt`, `voice/model/*`, `voice/vendors/*` |
| Realtime duplex | Volc Duplex, OpenAI Realtime | `calls/VolcRealtimeClient.kt`, `calls/OpenAiCallProtocol.kt`, `voicecall/*` |
| Cascade voice | STT → think → TTS, sentence streaming, barge-in | `voice/cascade/CascadeEngine.kt`, `CascadeVoiceSession.kt`, `SentenceSplitter.kt` |
| VAD | Custom adaptive-energy `UtteranceDetector` | `voice/cascade/UtteranceDetector.kt` |
| Voice UI | Hold-to-talk, mic denial, model/catalog screens, voice packs | `voice/ui/*`, `voice/HoldToTalk.kt` |
| Voice call UX | In-app call, audio route, transcript, feed, task bridge | `voicecall/*` |
| Transcribe tool | Audio transcription capability | `core/cap/transcribe/*` |
| Voice model catalog | Accounts, adapters, presets, fallbacks, migration | `voice/model/*` |

**Actual gaps**

1. No wake word / hotword / always-on entry.
2. No on-device TTS (sherpa AAR includes `sherpa:OfflineTts`, but MAX never instantiates it).
3. VAD is energy-based, not neural; noisy environments and barge-in are weaker than Silero VAD.
4. No speaker verification / owner-only voice commands.
5. No offline full-duplex; offline path is cascade only.
6. On-device models are arm64-only.

**Critical discovery:** the already-shipped AAR contains:

- `com.k2fsa.sherpa.onnx.OfflineTts` + `sherpa:OfflineTtsVitsModelConfig` + `sherpa:OfflineTtsKokoroModelConfig` + `OfflineTtsKitten/Matcha/Pocket/Supertonic/ZipVoice` configs.
- `sherpa:KeywordSpotter` + `sherpa:KeywordSpotterConfig` (wake word).
- `sherpa:SileroVadModelConfig` (neural VAD).
- `sherpa:SpeakerEmbeddingExtractor` (speaker verification).
- `sherpa:OfflineSpeakerDiarization`.

So three of the five gaps can be closed **without adding any new dependency**, using Apache-2.0 sherpa-onnx.

## 3. GitHub discovery results

Queries used (GitHub search API, sorted by stars):

- `android voice assistant kotlin` → 308 repos
- `offline speech recognition android onnx` → 6
- `wake word android kotlin` → 53
- `on-device text to speech android` → 136
- `voice assistant android accessibility` → 85
- `realtime voice agent android` → 13

Verified longlist (API data, 2026-12-08):

| Repo | Stars | License | Last push | Archived | Language | Verdict |
|---|---:|---|---|---|---|---|
| `k2-fsa/sherpa-onnx` | 16,504 | Apache-2.0 | 2026-12-08 | No | C++ | **Primary** (already integrated) |
| `dscripka/openWakeWord` | 3,003 | Apache-2.0 code; models CC BY-NC-SA 4.0 | 2025-12-30 | No | Jupyter | Wake-word alternative (license caveat) |
| `msnilsen/openwakeword-android` | 6 | Apache-2.0 | 2026-03-03 | No | Kotlin | Lightweight Android port; early |
| `hexgrad/kokoro` | 10,661 | Apache-2.0 | 2025-08-06 | No | JavaScript | **TTS model** (82M) |
| `thewh1teagle/kokoro-onnx` | 2,961 | MIT | 2026-09-01 | No | Python | ONNX wrapper/reference |
| `rhasspy/piper` | 11,348 | MIT | 2025-08-26 | **Yes** | C++ | Legacy; archived |
| `OHF-Voice/piper1-gpl` | 6,562 | **GPL-3.0** | 2026-12-07 | No | C++ | Reject for direct linking |
| `DicioTeam/dicio-android` | 1,578 | **GPL-3.0** | 2026-10-23 | No | Kotlin | Reference only |
| `alphacep/vosk-api` | 15,311 | Apache-2.0 | 2026-12-02 | No | Jupyter | Offline STT/KWS fallback |
| `ggml-org/whisper.cpp` | 56,000 | MIT | 2026-12-08 | No | C++ | Heavier STT fallback |
| `snakers4/silero-vad` | 10,840 | MIT | 2026-11-26 | No | Python | VAD (bundled via sherpa) |
| `pipecat-ai/pipecat` | 17,657 | BSD-2-Clause | 2026-12-08 | No | Python | Optional server orchestration |
| `livekit/agents` | 15,516 | Apache-2.0 | 2026-12-08 | No | Python | Optional server orchestration |
| `TEN-framework/ten-framework` | 11,259 | **Custom Apache + restrictions** | 2026-12-07 | No | Python | **Reject** (forbids mobile deployment) |
| `vocodedev/vocode-core` | 3,812 | MIT | 2024-11-15 | No | Python | Stale |
| `VoxRT/LinnetTTS` | 69 | Apache-2.0 | 2026-12-07 | No | Rust | Early TTS alternative |
| `yuga-hashimoto/openclaw-assistant` | 328 | MIT | 2026-08-29 | No | Kotlin | Android reference; Vosk hotword |
| `pony-huang/Gimi` | 19 | Apache-2.0 | 2026-12-06 | No | Kotlin | Android assistant reference |
| `Notely-Voice/NotelyVoice` | 836 | **GPL-3.0** | 2026-11-12 | No | C++ | Reject for linking |
| `ahmedeltaher/Agnentic-Voice-AI-SDK` | 2,583 | **No license** | 2026-06-01 | No | Kotlin | Reject (all rights reserved) |
| `just-ai/aimybox-android-sdk` | 98 | Apache-2.0 | 2024-03-01 | No | Kotlin | Stale |

## 4. Five best candidates (deep comparison)

Scoring 1–10; weights: Android fit 30%, license 20%, capability 20%, maintenance 15%, integration cost 15%.

| Candidate | Fit | License | Capability | Maintenance | Integration | Weighted | Role |
|---|---:|---:|---:|---:|---:|---:|---|
| **sherpa-onnx** | 10 | 10 | 10 | 10 | 10 (already in AAR) | **9.9** | STT + TTS + VAD + KWS + speaker |
| **Kokoro (via sherpa)** | 9 | 10 | 9 | 8 | 9 | **9.1** | On-device TTS model |
| **openWakeWord** | 7 | 5 (NC models) | 8 | 8 | 7 | **7.0** | Wake-word alternative only |
| **Vosk** | 8 | 10 | 7 | 8 | 6 | **7.8** | STT/KWS fallback |
| **pipecat** | 3 | 10 | 9 | 10 | 5 | **6.4** | Optional server orchestration |

Why these five:

- **sherpa-onnx** is the only candidate that closes four gaps with zero new binary dependency: KWS, Silero VAD, OfflineTts, speaker embedding. Apache-2.0, actively maintained, already pinned and tested in MAX.
- **Kokoro** is Apache-2.0, 82M params, int8-friendly, and already supported by the shipped sherpa `sherpa:OfflineTtsKokoroModelConfig`. It is the strongest quality/size tradeoff for on-device TTS. Fallback: VITS/Piper voices already supported by `sherpa:OfflineTtsVitsModelConfig` (verify per-voice license; old `rhasspy/piper` is MIT but archived).
- **openWakeWord** is the best-known open wake-word framework, but its **pre-trained models are CC BY-NC-SA 4.0**; commercial distribution is not safe. The Android port is only 6 stars and early. Use only with a custom Apache-licensed model, or prefer sherpa KWS.
- **Vosk** is Apache-2.0 and proven on Android (Dicio, OpenClaw), but it duplicates sherpa STT and is weaker for multilingual streaming; use only as a small-model fallback.
- **pipecat** is excellent server-side realtime orchestration (BSD-2, very active), but it is Python and cannot run in the Android app; relevant only if MAX later adds a self-hosted relay/companion. Not an in-app integration.

**Rejected / constrained**

- **TEN Framework**: license explicitly forbids hosting on end-user devices including mobile terminals, and restricts competing deployments — disqualifying for an Android app.
- **Dicio**: GPL-3.0; useful as an architecture/skill reference (Vosk-based, on-device), but code cannot be linked into Apache-2.0 MAX.
- **Piper1-gpl**: GPL-3.0; do not link. Old `rhasspy/piper` is MIT but archived.
- **NotelyVoice**: GPL-3.0.
- **Agnentic Voice AI SDK**: no license file → all rights reserved.
- **Vocode**: MIT but last push 2024-11; stale.
- **Whisper.cpp**: MIT but heavier than sherpa for the same job; no need.
- **LinnetTTS**: Apache-2.0, promising 41M-param streaming TTS, but 69 stars/very new; watch, don't default.
- **Silero VAD**: MIT, but already reachable via sherpa's `sherpa:SileroVadModelConfig`; no extra dependency.
- **openclaw-assistant / Gimi**: MIT/Apache Android references; useful patterns, not libraries.

## 5. Recommended voice stack

| Layer | Primary | Fallback | Rationale |
|---|---|---|---|
| Wake word | **sherpa `sherpa:KeywordSpotter`** + **Silero VAD** gate | openWakeWord Android only with a custom Apache-licensed model | Zero new dependency; Apache-2.0; KWS+VAD already in AAR; VAD gate reduces false accepts and battery. |
| STT | **Existing stack**: system → sherpa SenseVoice/Whisper/Dolphin → cloud streaming | Vosk small model if a device/storage tier needs it | Already best-in-class for MAX; no duplication. |
| TTS | **Cloud (existing)** default; **sherpa `sherpa:OfflineTts` + Kokoro int8** offline fallback | VITS/Piper voices (verify license), LinnetTTS watch | Offline resilience without a new runtime; Kokoro Apache-2.0; small enough for phones. |
| VAD | **sherpa Silero VAD** (new adapter) | existing `UtteranceDetector` | Neural VAD improves noisy/barge-in behavior; already bundled. |
| Realtime | **Existing Volc Duplex / OpenAI Realtime** | offline cascade (local STT+TTS) | Do not replace working realtime; add offline mode. |
| Speaker ID | **sherpa `sherpa:SpeakerEmbeddingExtractor`** (optional) | none | Owner-only commands; privacy. |
| Server orchestration | none (keep app-native) | pipecat/LiveKit only for a future self-hosted relay | Avoid Python in the APK; keep latency/offline. |

**Non-negotiable constraints**

- Do not add GPL-3.0 or no-license code.
- Do not ship openWakeWord's CC BY-NC-SA pretrained models as a default commercial feature.
- Do not add a large local LLM; keep the LLM in the cloud and only STT/TTS/VAD/KWS on-device.
- Do not make always-on mic the default; opt-in, foreground service, persistent notification, on-device only until wake.

## 6. Integration architecture

```
app/voice/ondevice/
  OnDeviceBackend.kt          + OnDeviceTtsBackend, OnDeviceKwsBackend, OnDeviceVad
  SherpaOnnxBackend.kt        implement OfflineTts, KeywordSpotter, SileroVad, SpeakerEmbedding
  OnDeviceEngines.kt          + TTS/KWS slots, idle release, memory pressure
  VoicePackCatalog.kt         schema v2: capability = stt|tts|kws|vad, roles (model/tokens/lexicon/dataDir/voices)
  VoicePackInstaller.kt       verify SHA, storage preflight, metered warning
  OnDeviceCatalog.kt          emit TTS/KWS models into VoiceCatalog
app/voice/model/
  VoiceCatalog.kt             + TtsProtocol.OnDevice, KwsProtocol.OnDevice
  SpeechResolver.kt           resolve offline TTS/KWS; keep cloud priority
  CascadeEngine.kt            speakRef fallback to on-device TTS
  CascadeVoiceSession.kt      use Silero VAD adapter; keep UtteranceDetector fallback
app/voice/
  WakeWordService.kt          new foreground mic service (opt-in)
  WakeWordSettings.kt         phrase, sensitivity, battery, indicator
```

Catalog/backward compatibility:

- Keep `schema=1` parsing; add optional `capability` with default `stt`.
- Do not reuse STT `family` values for TTS; add `family=vits|kokoro|kws|silero_vad`.
- Reuse `InstalledVoicePack.file(role)` but add roles `lexicon`, `dataDir`, `voices`, `keywords`.
- Keep `VoicePackStore` path layout; TTS packs live beside STT packs.
- Reuse `VoicePackInstaller` download/verify/import; add a per-capability size display.

Settings/UX:

- Voice packs screen: tabs STT / TTS / Wake word; show size, license, status, delete, test.
- Wake word: off by default; phrase picker; sensitivity; "listening" notification; battery guidance; auto-pause in calls/recording.
- Offline TTS: voice picker with sample; "download over Wi-Fi only"; fallback order.
- Privacy: "audio never leaves the device before the wake word"; clear indicator.

Service lifecycle:

- Wake service = `foregroundServiceType="microphone"`, persistent notification, `AudioRecord` 16 kHz mono, KWS every frame, VAD gate; stop on screen-off policy/battery saver if configured.
- On wake: hand off to existing `VoiceInput`/`CascadeVoiceSession`; release KWS mic to avoid concurrent-mic conflicts.
- On call: pause wake service; `VoiceCallService` owns mic.

## 7. Phase 0–6 integration roadmap

**Phase 0 — Verification spike (1–3 days, no shipped code)**

- Confirm AAR 2.0.3 TTS/KWS/VAD JNI symbols on arm64 with a throwaway local test; verify model licenses and sizes; measure Kokoro int8 RTF/RAM on a mid-range device.
- Exit: go/no-go memo; no tree changes.

**Phase 1 — On-device TTS (1–2 weeks)**

- OnDeviceTtsBackend (planned), `SherpaOnnxBackend` TTS, catalog schema v2, `TtsProtocol.OnDevice`, `CascadeEngine.speakRef` fallback, settings UI, tests.
- Target: offline reply ≤ 1.5× real time on mid-range; ≤ 120 MB pack; release on memory pressure.

**Phase 2 — Neural VAD + barge-in (1 week)**

- SileroVad adapter (planned); A/B against `UtteranceDetector`; strict barge-in thresholds; keep fallback.
- Target: false barge-in down 30%; noisy-environment WER unchanged or better.

**Phase 3 — Wake word (2 weeks)**

- `sherpa:KeywordSpotter` + VAD gate; WakeWordService (planned); opt-in settings; battery/notification; pause in calls; no cloud audio.
- Target: false accept ≤ 1/day in quiet; wake latency ≤ 300 ms; battery ≤ 2%/day at default sensitivity.

**Phase 4 — Model management and device tiers (1–2 weeks)**

- Downloads/resume/verify, storage preflight, per-capability packs, armv7 decision, low-RAM guard.
- Target: no partial installs; delete frees space; unsupported devices explain why.

**Phase 5 — Quality and privacy evals (1–2 weeks)**

- WER (STT), RTF/RAM (TTS), false-accept/false-reject (KWS), barge-in latency; on-device only.
- Target: published baseline; regression gate.

**Phase 6 — Optional server orchestration (2–4 weeks)**

- Only if a self-hosted relay is desired: pipecat (BSD-2) or LiveKit Agents (Apache-2.0) behind MAX's relay; never in the APK.
- Target: remote voice path with TLS, token auth, no app-side Python.

## 8. Risks and mitigations

| Risk | Mitigation |
|---|---|
| Wake word false accepts / battery drain | VAD gate, sensitivity tuning, opt-in, auto-pause, battery telemetry. |
| Model license contamination | Apache/MIT only; per-model license file + notices; no NC models by default. |
| GPL temptation (Dicio/Piper1) | Reference-only; clean-room implementation; legal review. |
| AAR version drift | Pin SHA; test TTS/KWS symbols on upgrade; keep `app/libs/README.md`. |
| Memory pressure from TTS/STT | Idle release, single resident model, pre-load check, low-RAM tier. |
| Mic conflicts with calls/recording | Central mic arbiter; pause wake service; audio focus. |
| On-device quality gap | Cloud default, offline fallback; user-visible voice/size labels. |
| Privacy perception | On-device only before wake; indicator; clear settings copy; no cloud upload. |
| arm64-only reach | Keep cloud fallback; decide armv7 only with size/perf evidence. |

## 9. Citations

- GitHub REST API metadata for all repositories above (queried 2026-12-08).
- `https://github.com/k2-fsa/sherpa-onnx` (Apache-2.0; README lists ASR, TTS, VAD, KWS, speaker ID, Android).
- `https://github.com/dscripka/openWakeWord` (README: code Apache-2.0; pretrained models CC BY-NC-SA 4.0).
- `https://github.com/msnilsen/openwakeword-android` (Apache-2.0; Kotlin port; built-in models).
- `https://github.com/hexgrad/Kokoro-82M` (model card: Apache-2.0).
- `https://github.com/OHF-Voice/piper1-gpl` (GPL-3.0); `https://github.com/rhasspy/piper` (MIT, archived).
- `https://github.com/DicioTeam/dicio-android` (GPL-3.0; Kotlin; Vosk `0.3.70` in `gradle/libs.versions.toml`).
- `https://github.com/TEN-framework/ten-framework` (custom license forbids hosting on end-user devices).
- `https://github.com/pipecat-ai/pipecat` (BSD-2-Clause); `https://github.com/livekit/agents` (Apache-2.0).
- `https://github.com/alphacep/vosk-api` (Apache-2.0); `https://github.com/ggml-org/whisper.cpp` (MIT); `https://github.com/snakers4/silero-vad` (MIT).
- Local evidence: `app/libs/sherpa-onnx-2.0.3-static.aar` contains `sherpa:OfflineTts`, `sherpa:KeywordSpotter`, `sherpa:SileroVadModelConfig`, `sherpa:SpeakerEmbeddingExtractor`; `app/src/main/assets/voice-models/catalog.json` currently lists only STT packs (239.6 / 104.2 / 160.6 / 375.5 MB).

---

## Appendix — Audit limitations

- Static analysis only; no real-device latency, battery, thermal, or memory measurements.
- GitHub stars/licenses/push dates are a snapshot at 2026-12-08 and will drift.
- Model license verification is per-model and must be re-checked before shipping; vendor model cards can change.
- No implementation approval is implied by this document; the roadmap requires explicit sign-off.
