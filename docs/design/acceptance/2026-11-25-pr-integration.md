# Five PR scope integration acceptance records

Date: 2026-11-25
Range: `integration/pr-batch-2026-11-25`, see `docs/design/specs/2026-11-25-pr-integration-design.md` for design.
Conclusion: Acceptance passed within limited scope.

## Scope and Commitment

This time only #826, #297, #306, #827 and #830 are integrated. The user has stopped the remaining 14 PR. These PR are not implemented and are not within the scope of this acceptance.

Design submissions are `dc8319c62` and `2af96c9f4`. The function submission after rebasing is as follows:

| PR | Function submission | Acceptance scope |
|---|---|---|
| #826 | `195f956fe` | Title and stop summary language |
| #297 | `ba97697ec` | Security HTML Session export and preview |
| #306 | `71841c351` | Save master model overlays and immutable run snapshots by conversation |
| #827 | `7ecb80646` | Multi-line display of card operations |
| #830 | `9b5c17022` | Recent tasks exclude synchronization |

Each feature is retained as an atomic commit and required contributor attribution; #297 retains two contributor attributions.

## Complete CI

The following checks were all actually performed and passed on the final fold commit sequence:

- core: 4414 tests, 0 failures, 0 errors, 5 skipped.
- app: 3824 tests, 0 failures, 0 errors, 0 skips.
- debug APK build and androidTest compile passed.
- CLI: 90 Python tests, and contract/integration checks passed.
- relay: Go and Kotlin integration tests passed.
- Translation Tool: 12 tests passed.
- Resource check: A total of 4396 resources passed in 13 interface languages.
- Logging tool: 7 tests passed.

## Real machine acceptance

All 63 targeted feature tests were actually executed on a selected Android 14 test machine, resulting in 63 passes, 0 failures, and 0 skips, covering:

- HTML Export preview.
- Model selection label.
- true TaskRun execution.
- Multi-line operation, card and capsule interface.
- Exclude recent tasks.

## Review conclusion

Each task passed independent review; the repair rounds of #306 and #830 both passed limited scope review. The design document end-of-line whitespace first discovered by the final full-branch review has been removed and passed the differential whitespace check. The four #306 Important issues added by the subsequent correction review - NoModel determination of conversation overrides, pending save selection binding for shared drafts, retry identity after first Desk send rejection, and Provider ownership of conversation reference configuration - have all been implemented fail-first regressions and fixed, and the fixed-point review confirmed that all four issues have been resolved and there are no new Critical/Important regressions. The above production fix has been folded back into a single atomic commit for #306, and the final full code tree is consistent with the code tree at the time of the clean review.

The shared capsule TextLink is centered and has a slightly larger impact range than the footer. This item is the accepted MINOR conclusion and will not be modified in this round.

## Validation boundaries

This record does not claim to have completed real model service provider acceptance, nor does it claim to have run a full App complete device instrumentation test suite. The existing AGP/compileSdk and Kotlin warnings are still non-blocking and existing issues.
