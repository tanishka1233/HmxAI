# Hands-free wake word ("Hey MAX")

Status: implemented, **not device-validated**. Everything below is code and unit-test behaviour
until someone runs the checklist at the end on a phone.

## What it does

One switch in **Settings → Hands-free "Hey MAX"** (off by default). When it is on, a microphone
foreground service (`WakeListenService`) runs a local keyword spotter. Saying "Hey MAX" wakes MAX:
the service hands the microphone back, the app's normal voice input hears one request, and the text
is started as an ordinary task. The answer appears in MAX as it would if the user had typed it.

The service shows one persistent notification, `MAX is listening / Say Hey MAX`, with a **Stop
listening** action. The action turns the switch off; it is not a temporary pause. While MAX's own
screen is in front the notification changes to `MAX is open` and says the microphone is off until
MAX is left; it never claims to listen while the microphone is released.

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
- the JNI spotter is built with `KeywordSpotter(config = config)`, i.e. `newFromFile`, never
  `newFromAsset`. Handing an AssetManager to sherpa-onnx while the model paths are absolute files
  makes its native loader log `You are using an absolute path ... but assetManager is NOT set to
  null` and then `F/sherpa-onnx: Read binary file: ... failed`, which aborts the process. That abort
  was the crash loop seen on 2026-12-15: no Kotlin `catch` can intercept it, and because the switch
  stayed on, every start died again after the first listen;
- any other unexpected failure is caught, logged, posted as `Wake word is unavailable` with the
  exception text, and the switch is turned off, so the next start does not repeat it;
- the service promotes itself to foreground *before* it decides anything. Android requires a
  service started with startForegroundService to call startForeground, and stopping without it kills
  the process with ForegroundServiceDidNotStartInTimeException. That was the second crash on
  2026-12-15: notifications were denied, the service said so and stopped, and Android killed MAX.
  The same conditions are now checked in `sync()` before the service is started at all;
- a background restore after a process restart may be refused by Android because no MAX screen is
  visible. That refusal does not turn the switch off or post an error: the next visible start
  retries;
- `onCreate` also reads `ApplicationExitInfo`: if the previous run of MAX died in a Java or native
  crash while hands-free was on, one notification says which, once. That is the only crash report
  this phone leaves behind without a debugger.

## The switch never speaks for itself

A switch that is on says only that the user asked for the feature. It does not prove that Android
let the service run, that RECORD_AUDIO was granted, that notifications are visible, that the model
is on disk or that MAX is off screen. `WakeListenService.state` therefore reports the real state,
and the settings row shows it under the title:

| state | row says |
| --- | --- |
| `Starting` | starting the microphone |
| `Listening` | listening for "Hey MAX" |
| `Paused` | MAX is on screen, so the microphone stays off until you leave MAX |
| `Waiting` | the microphone is busy; MAX keeps trying |
| `Failed(reason)` | not listening, with the reason (a refused foreground start, a crash, a missing or unusable model) |
| `Off` while the switch is on | the microphone is off; open MAX again to restart listening |

Two permissions are required and are asked for at the moment the switch is turned on, because that
is the only honest moment to ask: the microphone (Android refuses a microphone foreground service
without it) and notifications (Android hides the foreground-service notification without it, and a
hidden "MAX sun raha hai" sign is a broken privacy promise). `WakeListenService.notificationsBlocked`
also catches a notification channel the user switched to "off" after the fact, and the row then says
so instead of claiming to listen.

A model that is not on disk is waited for, not failed: turning the switch on downloads it at the same
time as the visible start, so the loop retries every 5 s for up to 10 minutes and the row says the
model is missing until it arrives.

## Microphone ownership
- A microphone foreground service may only be *started* while MAX is visible (Android 14). `sync()`
  is therefore called from the visible start of MAX and from the settings page; the switch itself is
  a user action while the settings page is on screen. The service uses `START_NOT_STICKY`.
- Swiping MAX away from recents kills the process on some phones (the capsule keeps working because
  the accessibility service or built-in helper wakes MAX again without a visible screen). When the
  process starts with the switch on, `WakeListenService.restore` asks for the listener back, and the
  built-in helper's revive wish now includes the ownership flag, so it also pulls MAX up for
  hands-free alone. Android may refuse a microphone foreground start from the background: the
  service then stays quiet, keeps the switch on and the next visible start retries. Whether the
  revive path is allowed without a visible activity is device-specific and has to be checked on the
  phone.
- While MAX's own interface is visible the service keeps its notification but not the microphone:
  in-app voice input owns it, and the notification text says so.
- If the microphone is busy (a call, another recorder) or the system silences MAX, opening fails and
  the service retries every 3 s. It does not fight for the microphone.

## Known limits (honest)

- No device run yet: wake accuracy, battery cost, false wakes and screen-off behaviour are
  unverified.
- Noisy places (street, market, TV) will miss the phrase sometimes, and a TV saying "MAX" can wake
  it. Quiet rooms, a fan or AC, and a garage are expected to be fine. A pocket or bag is hard.
- One fixed English phrase, one model. No custom phrase, no thresholds exposed in the UI.
- While MAX is on screen the microphone is intentionally released, so saying "Hey MAX" inside MAX
  does nothing; the row explains that state, and pressing the mic button is the in-app path.
- If notifications are denied (or the "Wake word listening" channel is off), the settings row says
  so and the service refuses to listen, because a microphone without its visible sign is exactly
  what the switch promises never to do.
- Stop action = switch off. There is no "pause until next screen-off" state.

## Device checklist (not run)

Prerequisites: phone with `arm64-v8a`, RECORD_AUDIO granted, hands-free switched on once (so the
pack downloads), notification permission granted.

1. Switch on: the row shows download progress, then `Starting the microphone…` and, when MAX is not
   on screen, `Listening for “Hey MAX”`. While MAX is on screen the row says the microphone stays
   off instead of pretending.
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
11. Deny notifications for MAX with the switch on: the row says notifications are off, and no state
    claims to listen. Grant them again from the row's flow and the notification returns.
