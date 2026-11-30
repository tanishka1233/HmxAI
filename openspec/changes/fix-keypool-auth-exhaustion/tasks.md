## 1. The model callback brings HTTP status

- [x] 1.1 `GeminiModel`: `onRateLimit: ((String, Long?) -> Unit)?` is changed to `onKeyRejected: ((key: String, retryAfterMs: Long?, status: Int) -> Unit)?`, complete / completeStreaming two callbacks pass in the actual status code; change to key and the retry logic does not change.
- [x] 1.2 `OpenAiCompatModel`: Same as 1.1 (complete / completeStreaming, a total of two call points.

## 2. The wiring is divided according to the status.

- [x] 2.1 `KeyPoolManager.markRejected(providerId, key, status, retryAfterMs)`: 429 → `markRateLimited`, 401/403 → `markExhausted`; `ProviderStore.buildModel` Change it in two places.
- [x] 2.2 `activeApiKey` When the entire pool is exhausted, the status quo of falling back to the first key is maintained (the single bad key truthfully reports an error, and the test `authFailureMarksKeyExhaustedThroughWiredModel` does not change the path).

## 3. Test

- [x] 3.1 `:core` Model layer: MockWebServer returns 401/403/429, asserts that the callback receives the corresponding status code and changes to key to try again (OpenAiCompatModelTest +2, GeminiModelTest +1).
- [x] 3.2 `:app` Wiring layer: `ProviderStoreTest.authFailureMarksKeyExhaustedThroughWiredModel` - True buildModel goes MockWebServer, leaving only good key in the 401 back pool.
- [x] 3.3 Return: `./gradlew :core:test :app:testDebugUnitTest :core:cliTest` + `tools/i18n` 12 items + `translations.py check` all green.

## 4. Verification and closing

- [x] 4.1 mock The endpoint behavior evidence falls in `evidence/evidence.md` (the model HTTP layer is pure JVM code, without real machine specialization).
- [ ] 4.2 Submit the branch, push fork, open PR (the title follows the convention of "Current Status → Changes"), etc. CI until the four groups are all green.
