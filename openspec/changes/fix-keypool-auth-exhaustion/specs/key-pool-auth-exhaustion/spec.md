## ADDED Requirements

### Requirement: Authentication failed key permanent tag exhausted

HTTP 401/403 (Invalid key, banned) keys in the pool are marked as exhausted (Exhausted) and will no longer be automatically resurrected after the cool-down period and participate in polling repeatedly through current-limiting cooling.

#### Scenario: Invalid key No longer resurrects poison polling
- **WHEN** There are keyA (invalid, request returns 401) and keyB (valid) in the pool, and the task continues to run beyond the current limit cooling time (60 seconds)
- **THEN** keyA will be marked for exhaustion after the first 401. Subsequent polling will only select keyB; there will no longer be a cycle of "keyA Resurrection after cooldown → Select → 401 → Re-cooling"

#### Scenario: 401 callback with status code for wiring shunting
- **WHEN** Model request returns any status among 401/403/429
- **THEN** The model callback sends the HTTP status code together with key and Retry-After to the key pool connection, which selects "Current Limiting Cooling (429)" or "Mark Exhausted (401/403)" according to the status.

### Requirement: Current-limited cooling behavior remains unchanged

The key of HTTP 429 is still temporarily avoided by Retry-After (or the default cooling time), and will automatically return to polling when the cooling period expires.

#### Scenario: 429 still just cool
- **WHEN** A key request in the pool returns 429 (with or without Retry-After)
- **THEN** The key is marked with current limit and has a cooling time. After the cooling period expires, it will be automatically unfrozen to participate in polling; the unexpired key will not be selected.

#### Scenario: Single key pool still fails with 401
- **WHEN** The only key request in the pool returns 401
- **THEN** The key is marked exhausted, and this request will throw an authentication error according to the original path (no errors or infinite loops will be swallowed because there is no key to replace)
