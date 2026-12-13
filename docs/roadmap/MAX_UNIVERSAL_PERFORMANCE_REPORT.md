# MAX Universal Performance Report

Last updated: 2026-12-13

This report records before-and-after measurements for changes to shared MAX infrastructure, the
paths every supported task and app uses. It deliberately separates three kinds of evidence:

- **Measured surface**: bytes and estimated tokens of the exact system-prompt-plus-tools block,
  rendered by the same code that sends it (`PromptSurface` goldens).
- **Measured runtime work**: deterministic counters or timed loops executed in CI
  (`ModelCallerOverheadTest`, `TokenEstimateTest`).
- **Not measured here**: end-to-end latency, provider billing, battery and real-device behaviour.
  Those remain pending device validation and are never inferred from CI.

Token counts use the runtime estimator (`TokenEstimate`, wide scripts at 0.75 token/char and other
characters at 0.25). They are estimates, not provider usage.

## Fixed request surface

The block below is re-sent on every model call. It is measured with the `everything` capability
combination used by `PromptSurfaceTest` (chat, phone, web, all), so the rows are comparable across
milestones.

| Milestone | chat | phone | web | all |
|---|---|---|---|---|
| Branch baseline (`137c563` code, `107edfd` goldens) | 30,226 B / 7,553 tok | 68,221 B / 17,042 tok | 61,446 B / 15,352 tok | 99,848 B / 24,944 tok |
| Step label declared once (`137c563`) | 29,633 B / 7,405 tok | 66,844 B / 16,698 tok | 60,209 B / 15,043 tok | 97,715 B / 24,411 tok |
| Batched-step guidance tightened (`a932fed`) | 29,633 B / 7,405 tok | 66,435 B / 16,596 tok | 59,800 B / 14,940 tok | 97,306 B / 24,309 tok |

Change against the branch baseline:

| Layer | Bytes | Tokens | Reduction |
|---|---:|---:|---:|
| chat | −593 | −148 | 2.0% |
| phone | −1,786 | −446 | 2.6% |
| web | −1,646 | −412 | 2.7% |
| all | −2,542 | −635 | 2.5% |

The `do_steps` change only affects requests where batched steps are offered (`batchSteps`, on by
default for phone and web), which is why chat is unchanged by it. All four layers stay below the
`PromptBudgetGate` proposed targets (8,000 / 18,000 / 16,000 / 28,000).

## Runtime work

### ASCII fast path in token estimation

`TokenEstimate` scans every text, tool schema and message on each request, compression check and
clip. It now counts ASCII bytes directly instead of resolving a Unicode code point and its script
and block for each character. ASCII can never be a wide script, so the result is identical.

Measured in CI on a 116,890-byte ASCII corpus, 40 scans each, best of 3 after warmup:

| Scanner | Time | Relative |
|---|---:|---:|
| Code-point scanner | 566,688,431 ns | 1.00× |
| ASCII fast path | 5,111,754 ns | 110.86× faster |

This is a CPU measurement of the scanner only, not end-to-end task latency. The equivalence test
covers ASCII, Chinese, Japanese kana, Hangul, full-width punctuation, emoji surrogate pairs,
newlines and mixed text, so the shortcut cannot change a budget decision.

### Fixed surface reused instead of rescanned

`ModelCaller` computed the system-prompt-plus-tool token estimate inside every attempt, rescanning
tens of kilobytes that cannot change between attempts of the same tool offer. It now reuses the
value until the prompt or the tool-list object changes. `ModelCallerOverheadTest` proves one full
scan per tool offer and no scan on later calls or retries; a group expansion or a new task causes
exactly one new scan. The need-based model pool uses the same cached value.

The fixed surface is still sent on each request; provider prompt caching decides whether it is
billed again. This change removes app-side repeated work, not the provider's input tokens.

## How to reproduce

1. Golden regeneration and verification run through CI (`ci.yml`, `workflow_dispatch` input for
   golden regeneration); no local Gradle build is used.
2. `PromptSurface` writes `core/src/test/resources/prompt-surface/{tools,layers,system}.txt` and the
   layer byte/token totals in `layers/sizes.txt`.
3. `TokenEstimateTest.asciiScannerIsFasterThanCodePointScanner` prints the scanner timings into the
   test report on every run; `asciiFastPathMatchesCodePointScanner` checks exact equivalence.
4. `ModelCallerOverheadTest.fixedSurfaceIsScannedOncePerToolOffer` checks the scan counter.

## Known limits and next candidates

- No device run for any entry in this report; user-visible latency, battery and real provider cache
  hit rates are pending device validation.
- Estimated tokens are not provider usage; calibration happens at runtime from reported usage.
- Next candidates: repeated history estimation per step (incremental prefix sums), adaptive command
  output clipping, and the remaining schema-heavy tools (`do_each`, `web_interact`) where the
  capability text already carries the guidance.
