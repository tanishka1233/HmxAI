# Voice configuration revision implementation plan

Prototype: `docs/design/prototypes/2026-11-23-voice-config.html` (endorsed by users 11-23).

Goal: The "Voice" on the model page is a set of three lines (voice input / read answer / voice call) + "Voice Service"; the voice that the chat account can do will automatically appear; access the default; the protocol will only appear in "Advanced → Customize"; the phone page only cares about the phone itself, and the voice will follow "Voice Call" by default.

Only change the migrated path (`legacyMigrationComplete`). If the migration fails, the old page will remain intact.

## Key points of current situation

- In-app voice calls and AI both receive and receive calls read `selections.realtime`: "Follow" is the status quo, what is missing is "individual phone call designation".
- The timbre is stored in two copies: `RealtimeBinding.speaker` and `CallConfig.speaker`, with two-way synchronization in `CallRuntime`.
- The chat account will not be automatically entered into the directory and must be registered manually on the directory page.
- The entrances are scattered: `RolesSection`'s reading card, `SpeechSection`, `VoiceCatalogSection`, "Voice Service"/"Call Configuration" on the phone page.

## A data layer (pure Kotlin, write test first)

1. **`voice/model/ProviderVoiceOffers.kt`**: Launch the voice model it can provide from the chat service provider (only recognize the official address).
   - OpenAI (`api.openai.com`): Transcription, synthesis, real-time speech.
   - Gemini: Inline recognition, TTS.
   - Those that do not match will not be recommended, and users can go to "Customize".
   - `adopt(offer)`: On-demand upsert `provider:<id>` services and corresponding models, then returns ref. The service id is consistent with the one used for migration.
2. **`voice/model/VoiceVoices.kt`**: Optional timbre list for each protocol (TTS + real-time). The saved custom value is retained and displayed as "Customized: xxx".
3. **Phone number is specified separately**: `VoiceSelections` plus `callRealtime: VoiceModelRef? = null`, if it is null, it means follow. `RealtimeSelectionController` plus `callCurrent()` and `selectForCalls()`. `CallRuntime` reads `callCurrent()` instead; in-app voice calls still read `current()`.

## B Voice Group + Three Purpose Pages

1. `ModelSetupScreen`: After migration, read aloud RoleCard, `SpeechSection` and `VoiceCatalogSection` into one `VoiceHubSection`, the content is three lines + voice service. Each line writes the current selection and status (available/deactivated settings).
2. Voice input page: Optional options = comes with the phone + STT in the directory + offer launched by the chat account. Each item is labeled (Create words while speaking/translate after speaking, free/charged), with "Try a sentence" next to it. The following group is the "still accessible" defaults.
3. Read aloud page: TTS The options are the same as above, with "Listening" next to it. The timbre is changed to drop-down (from A2), and the speaking speed, flow reading, and automatic reading are returned to "when to read".
4. Added new voice call page: real-time voice options + tone drop-down + "Also using this selection: AI to make and receive calls."

## C Voice Service + Default Access

1. The voice service page is divided into two groups:
   - "From chat account": Read-only, press offer to list abilities.
   - "Voice only": comes with the mobile phone + VoiceOwned / None service in the directory.
2. Added page defaults: Volcano engine (identification and real-time columns), Alibaba Cloud Bailian (1 Key + region), OpenAI compatibility, self-built identification service. The current directory form is moved to "Advanced → Customize".
3. After saving, test each item one by one, and each item on the test results page will have a "Use for..." button.

## D Phone page

1. The "Voice and Model" group is replaced by the "Who speaks" line, click to enter the phone voice page: follow / individually specify + timbre.
2. The "Call Configuration" dialog box only retains the opening remarks, default description, and duration; the timbre number and audio channel are removed from it.
3. "This mobile phone" group: Mobile phone call audio page (channel + two-way actual measurement). When automatic answering is blocked, click it to go directly to actual measurement.
4. Removed the key dialog box from the phone page (credentials belong to the voice service). The "voice of this call" for a single call is retained.

## E Ending

- The new string completes the 12 values directories.
- Single test: `./gradlew :app:testDebugUnitTest --tests 'com.hmx.assistant.voice.*' ... ui.*`.
- Compile `compileDebugAndroidTestKotlin`, install the real machine and run it through perf package.

Each stage is submitted separately.
