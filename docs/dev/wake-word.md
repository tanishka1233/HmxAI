# Hands-free wake word ("Hey MAX")

Status: implemented, **not device-validated**. Everything below is code and unit-test behaviour
until someone runs the checklist at the end on a phone.

## What it does

One switch in **Settings → Hands-free "Hey MAX"** (off by default). When it is on, a microphone
foreground service (`WakeListenService`) runs a local keyword spotter. Saying "Hey MAX" wakes MAX:
the service hands the microphone back, the app's normal voice input hears one request, and the text
is started as an ordinary task. The answer appears in MAX as it would if the user had typed it.

The service shows one persistent notification, `MAX is listening / Say Hey MAX`, with a **Stop
listening** action. The action turns the switch off; it is not a temporary pause.

## Privacy (Option A)

- Microphone frames go straight into `SherpaWakeSpotter` (`sherpa-onnx` `KeywordSpotter`) and are
  discarded. `PcmRecorder` runs with `streaming = true, unbounded = true`, so no sample is copied
  into its buffer, no file is written and nothing leaves the device before a detection.
- A detection is local too: the spotter reports a hit and the service resets its stream.
- Only after the hit does the service stop its recorder and start the app's own `VoiceInput`
  session for one utterance. That audio follows whatever engine the user already chose for voice
  input, exactly like pressing the microphone button in the chat.
- Nothing is persisted (no audio, no transcript of the wake phrase). The keyword line
  (`keywords.txt`) is generated inside the installed model directory on use.

## Model

- Pack id `wake-word-zipformer-en`, family `kws_zipformer`, from the sherpa-onnx zipformer
  GigaSpeech 3.3M keyword-spotting export (Apache-2.0, ~5.2 MB across four files, int8 encoder and
  joiner).
- The family is not an STT family, so the recognition catalog filter keeps the pack out of every
  speech-model list. `WakePack` looks it up separately; `VoicePackStore.cleanup` is given the pack id
  so the directory is not deleted at start.
- Hosting: `tools/voice-models/packs.json` is the source of truth and `catalog.json` is generated
  from it. Files come from the HuggingFace mirror at a pinned commit
  (`mobilebytesensei/sherpa-onnx-kws-zipformer-gigaspeech-3.3M`, `e8ca74a…`), whose LFS records match
  the pinned sizes and SHA-256 byte for byte. The release URL for this pack does not exist yet, so
  the downloader falls back to that upstream directory; both paths are hash-verified.
- Keywords are not hand-written: `WakeKeywords` encodes `" HEY MAX"` against the pack's own
  `tokens.txt` with greedy longest match (`▁HE Y ▁MA X`). This reproduces both sentencepiece and
  `sherpa-onnx-cli text2token` for this vocabulary, and a pack whose vocabulary cannot encode the
  phrase is refused instead of guessed.
- The download starts only when the user turns the switch on, follows the app's normal downloader
  (metered allowed - it is a user tap; no space or an unsupported device refuses), and the switch
  returns to off with an explanation when the model cannot be installed.
- The pre-download check asks the installer without the speech-backend family test
  (`preflight(entry, checkFamily = false)`): the wake pack's family is intentionally absent from
  every STT backend, so asking it there refused the most common phone instantly and the row said
  "the model is not installed" on every attempt. The ABI check stays, so a 32-bit phone is still
  refused - with "not supported on this device" rather than "download it again".
- Row text on failure: unsupported device, not enough space (needed/free MB), or the retry hint for
  a network or hash failure.

## Failure handling

Nothing in the listening loop may throw into the coroutine default handler: that would kill the
process, and because the switch is still on, MAX would crash again on every start. So:

- a microphone that disappears mid-listen (`PcmRecorder` closes its channel with `IOException`) is
  treated as "mic lost": wait 3 s and listen again;
- the spotter is loaded lazily, only when MAX is not on screen, and any `Throwable` from loading
  (including a native `Error`) becomes the "model unusable" notification;
- any other unexpected failure is caught, logged, posted as `Wake word is unavailable` with the
  exception text, and the switch is turned off, so the next start does not repeat it;
- `onCreate` also reads `ApplicationExitInfo`: if the previous run of MAX died in a Java or native
  crash while hands-free was on, one notification says which, once. That is the only crash report
  this phone leaves behind without a debugger.

## Microphone ownership
- A microphone foreground service may only be *started* while MAX is visible (Android 14). `sync()`
  is therefore called from the visible start of MAX and from the settings page; the switch itself is
  a user action while the settings page is on screen. The service never starts itself from the
  background, and uses `START_NOT_STICKY`.
- While MAX's own interface is visible the service keeps its notification but not the microphone:
  in-app voice input owns it.
- If the microphone is busy (a call, another recorder) or the system silences MAX, opening fails and
  the service retries every 3 s. It does not fight for the microphone.

## Known limits (honest)

- No device run yet: wake accuracy, battery cost, false wakes and screen-off behaviour are
  unverified.
- Noisy places (street, market, TV) will miss the phrase sometimes, and a TV saying "MAX" can wake
  it. Quiet rooms, a fan or AC, and a garage are expected to be fine. A pocket or bag is hard.
- One fixed English phrase, one model. No custom phrase, no thresholds exposed in the UI.
- The notification says "MAX is listening" also in the seconds while MAX's own interface is
  visible and the microphone is released.
- If notification permission is denied, Android may keep the foreground-service notification out of
  the shade; the service still runs. This is not handled specially yet.
- Stop action = switch off. There is no "pause until next screen-off" state.

## Device checklist (not run)

Prerequisites: phone with `arm64-v8a`, RECORD_AUDIO granted, hands-free switched on once (so the
pack downloads), notification permission granted.

1. Switch on: the row shows download progress, then `MAX is listening` appears and stays.
2. Screen off, phone on a table: say "Hey MAX", then "what's the weather". Vibration, request runs,
   answer appears in MAX; notification returns to "MAX is listening".
3. Screen on with MAX open: talk to the app normally. The wake phrase should not start a second
   request while the app is in front.
4. Lock the phone for an hour: battery use of MAX in Settings → Battery, and the notification is
   still there. No hidden recording (no files grow in `files/voice-models/wake-word-zipformer-en/`).
5. False wakes: leave it listening for 30 minutes of TV/radio speech that does not say the phrase.
   Count wakes. Repeat with a fan and an AC running.
6. Misses: say the phrase 20 times from 1 m and 3 m, quietly and normally. Count misses. Repeat in
   a street/market and note honestly how often it fails.
7. Microphone arbitration: start a call, then say the phrase. Nothing must start; after the call,
   listening resumes within a few seconds.
8. Turn the switch off: notification disappears, no audio focus, and the phrase does nothing.
   Turn it back on and repeat check 2.
9. Reboot: the switch stays on, but listening only starts after MAX is opened visibly (Android
   rule). Confirm the notification appears then.
10. Delete the wake pack from storage (clear app data) with the switch on: opening MAX explains that
    the model is missing and does not crash; switching on again re-downloads it.
