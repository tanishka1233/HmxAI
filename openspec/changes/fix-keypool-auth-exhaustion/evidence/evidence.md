# fix-keypool-auth-exhaustion Evidence

## 2026-11-20 Local verification (JVM layer)

Baseline: `main` @ `0c258ac9` (#747 is in, not yet released); branch `fix/keypool-auth-exhaustion`.

1. **Defect Location**
   - `grep -rn markExhausted --include="*.kt" core/ app/`: production code zero call (only `KeyPoolManagerTest` is used).
   - `ProviderStore.buildModel` The two connections (OpenAiCompat/Gemini) for 429/401/403 are always `markRateLimited` (60s default cooling). The bad key will be resurrected upon expiration and will be polled repeatedly.
   - #747 The commit message states "Automatically mark rate-limited **or exhausted** keys on HTTP 429, 401, 403", exhaustion semantics were never wired.

2. **Test after fix** (`./gradlew` local, JDK 17)
   - `:core:test --tests …KeyPoolManagerTest --tests …OpenAiCompatModelTest --tests …GeminiModelTest`: Passed (5 new use cases added: 401→exhausted and not resurrected, 403→exhausted, 429→cooling recoverable, OpenAi callback with status + change key, Gemini callback with status + change key).
   - `:app:testDebugUnitTest --tests …ProviderStoreTest`: 90/90 passed (new true wiring use case `authFailureMarksKeyExhaustedThroughWiredModel`: MockWebServer returns 401/200, asserts that after `sk-bad` is exhausted, `getActiveKey` only leaves `sk-good`, two requests Authorization are sk-bad/sk-good, respectively).
   - Full regression: `:core:test :app:testDebugUnitTest`, `:core:cliTest`, `python3 -m unittest discover -s tools/i18n` (12 OK), `python3 tools/i18n/translations.py check` (3667 resources OK) all passed.

3. **Reproduction of behavior before fix** (same semantics of use case on main)
   - There is no test covering this wiring on main; before repair, 401 only cools down for 60 seconds (the behavior of `KeyPoolManagerTest.rateLimitedKeyBypassedAndAutoRecovers` also holds true for 401), and after expiration, `getActiveKey` checks key.

## Description

- The model HTTP layer is pure JVM code, with no device-specific behavior and no real machine specialization (the real machine provider configuration belongs to the user's daily data and does not change as usual).
- It does not overlap with the changes in the same area as the open PR #758 (`requestWithKeyRotation` reconstruction): it maintains the two-parameter callback and does not perform state diversion; if it is merged first, it needs to be smaller rebase.
