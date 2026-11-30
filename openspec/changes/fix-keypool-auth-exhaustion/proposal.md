## Why

#747 Connected dynamic polling to the key pool: `GeminiModel` / `OpenAiCompatModel` callback `onRateLimit` at HTTP 429, 401, 403, `ProviderStore` all wiring points are adjusted to `KeyPoolManager.markRateLimited` (automatically resurrected after 60 seconds of cooling). But `KeyPoolManager.markExhausted` (401/403 is permanently invalid, #747 submission information states "Automatically mark rate-limited **or exhausted** keys on HTTP 429, 401, 403") **zero calls** in production code - 401/403 bad key will only be cooled down for 60 seconds, resurrected upon expiration, polled again, 401'd again, and loop forever.

Consequences: When an invalid key (expired/deleted number/wrong copy) is mixed into the multi-key pool, a request round trip will be wasted every time it is its turn; every 60 seconds, it will never heal itself. The callback signature `(key, retryAfterMs) -> Unit` does not have the HTTP status and cannot be distinguished at the wiring end.

## What Changes

- The callbacks of `GeminiModel` / `OpenAiCompatModel` bring the HTTP status code: `onRateLimit: ((key: String, retryAfterMs: Long?) -> Unit)?` is changed to `onKeyRejected: ((key: String, retryAfterMs: Long?, status: Int) -> Unit)?` (#747 is not released yet, and there is no compatibility burden when changing the name; the original name is misleading for 401/403). The trigger set is still 429/401/403, and the retry logic remains unchanged when the model is changed to key.
- `ProviderStore.buildModel` The wiring is divided according to status: 429 → `markRateLimited(key, retryAfterMs)`; 401/403 → `markExhausted(key)`, and the "exhaustion" semantics are truly connected.

## Capabilities

### New Capabilities

- `key-pool-auth-exhaustion`: The key permanent mark of the key pool pair 401/403 (authentication failure/ban) is exhausted and will no longer be repeatedly resurrected with a 60-second current limit cooldown; 429 is still temporarily avoided by the Retry-After/ default cooldown.

### Modified Capabilities

(None - #747 has not yet been released. The external behavior of `key-pooling` will be revised before release and does not constitute a change to the released capabilities.)
