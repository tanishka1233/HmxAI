## Context

#747 (unreleased version) introduces key pool: `KeyPoolManager` distinguishes two types of failures according to 429 current limit cooling (`markRateLimited`, automatically unfrozen after 60 seconds by default) and 401/403 permanent exhaustion (`markExhausted`). On the model side `GeminiModel` / `OpenAiCompatModel` call back `onRateLimit(key, retryAfterMs)` in the three states of 429/401/403 and replace it with the next one key and try again; `ProviderStore.buildModel` connect the callback to `KeyPoolManager.shared.markRateLimited` - all three states will cool down.

`markExhausted` thus becomes dead code (test call only). Invalid key Resurrection in 60 seconds → Polling selection → 401 → Cool down again, the cycle will not stop. The callback is missing the HTTP status parameter, and the wiring cannot be shunted.

The opening of kkkaqi PR #758 restructures the "replace key retry" in the model into `requestWithKeyRotation`, but the callback is still two parameters and the full amount `markRateLimited` - this gap is not claimed. This change is implemented independently based on main; if #758 is merged first, rebase can bring the status parameters into its new helper (the change points have the same origin and are mechanically merged).

## Goals / Non-Goals

**Goals:**
- 401/403's key is marked `Exhausted` in the pool and is no longer automatically resurrected; 429 behavior remains unchanged.
- The callback carries the HTTP status code and is named appropriately (`onKeyRejected`).
- `:core` and `:app` single test coverage: 429→cooling, 401/403→exhaustion, single key 401 still throws errors.

**Non-Goals:**
- Do not change the polling/unfreeze/re-registration strategy (kkkaqi #757 is in progress).
- Do not change the structure of key retry within the model (kkkaqi #758 is in progress).
- Do not give 429 the guess classification of "permanent even if quota is exhausted" - Retry-After semantics remain status quo.

## Decisions

1. **Add `status: Int` to the callback and rename it to `onKeyRejected`** - #747 is unreleased and has no compatibility burden; the original name `onRateLimit` is misleading for 401/403.
2. **The offload is placed at the `ProviderStore` connection** (429 → `markRateLimited`, 401/403 → `markExhausted`). The model side only reports the status truthfully and does not implement a strategy - keep `:core` decoupling the model class from the pool strategy, `KeyPoolManagerTest` The existing 401→exhaustion use case is this contract.
3. **The resurrection path of `Exhausted` maintains the status quo** (when resaving the configuration, key text remains unchanged and the state is retained): consistent with the direction of #757 "Re-register retained state"; when all key are exhausted, `activeApiKey` falls back to the first key and reports an error truthfully, and the behavior is consistent with the single bad key.

## Risks / Trade-offs

- **Text conflict with #758**: For the same batch of functions, if they are merged first, they need to be small rebase; the changes are small and the direction is orthogonal (he restructured the retry structure, this change only changed the callback signature and wiring), and the conflict can be resolved mechanically.
- **Occasional 401** (authentication back-end jitter) on individual gateways will permanently mark key: consistent with `KeyPoolManager`'s own document semantics ("401 Unauthorized / Invalid Key → permanently Exhausted"). The user can reset it by re-saving key or re-entering the settings; it will become invalid. key No more poison polling every minute, net gain is positive.
