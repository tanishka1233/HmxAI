# Design: Cross-screen loop primitive `do_each`

## Context

Current batch capacity matrix (explore conclusion):

| Tools | Screen | Shape | Can it be looped? |
|---|---|---|---|
| `do_steps` | Single screen | Linear batch (with expect condition) | No (plain text same screen) |
| `phone_run` | Cross-screen | Linear sequence (30 commands, retarget one by one) | No |
| `web_script` | Web page | A whole JS program | Yes (high threshold: writing a program) |
| `phone_wait` / `web_wait_for` | Each screen | Conditional waiting | — (Can save polling, but was left out) |

Real record evidence (`20261114-223716-79pbvk`"Watch ads and receive benefits"): 35 rounds = 3 ads × (waiting for polling ~5 + pass ×3 + claim ×1); tool distribution `wait` 9, `phone_observe` 8, `phone_tap` 12, `phone_wait` 2, `do_steps` 0, `phone_run` 0; input token 15K→148K (history O(N²), 95% cached).

Holes to be filled: There is no "cross-screen loop" feature on the mobile phone side; at the same time, the decision-making layer does not have any guidance on "repeat → batch", but is pulled in the opposite direction by `effect`/`guard`.

## Goals / Non-Goals

**Goals：**

- A `do_each` primitive, superficially irrelevant, expresses a cross-screen cycle such as "Open→Operation→Return ×N".
- Declarative, low-barrier - like `do_steps` it's an array of steps, not JS a program.
- The loop body reuses the step semantics of `do_steps` (expect conditional waiting, local verification, stop on failure, controlled action gate).
- Decision-making level: The wording level teaches "repeat → do_each" and does not move the runtime first.

**Non-Goals：**

- Do not repeat the identification/planning phase during runtime (subsequent direction; this design only leaves the summary form without identification logic).
- Do not change `web_script` (reserved as an escape port for any program that cannot be covered by do_each).
- Do not do the parallel sub-agent version of "one agent per agent" (that is a problem of parallel sub-agent, orthogonal).

## Decisions

### D1: The loop structure surface has nothing to do, only item positioning and action execution dispatch

`do_each` is a tool (`Verb.DoEach`) that is linked to both the mobile phone and web tool sets. The loop engine (find next → skip what has been done → execute loop body → judge termination → summary) is fully shared; two places are allocated according to the screen:

- **item Positioning**: Mobile phones match on the a11y tree (role/text/resourceId + optional container), web pages match on DOM (cssSelector/role/text).
- **Action Execution**: Go through the existing `ActionExecutor` (`phone_tap`/`web_tap` has shared execution and recording paths).

`mixed_surface` Judgment follows `do_steps`: item and body in `do_each` must be on the same screen. Mixed screens are directly rejected.

### D2: Explicit `@item` in loop header = body, not implicit "open"

The loop body is a complete sequence of single-entry steps, in which the first step is usually "open the current entry" and uses a special reference `@item` to refer to the entry located in this round; the last step "return to the list" is written by the model itself in body (usually `back`). This is more flexible than "engine implicit opening + implicit return":

- 「点开→打招呼→返回」：`body = [ tap @item, tap "打招呼", back ]`。
- "Loop in place" (rolling collection, batch read, without leaving the list): `body` does not use `@item` or `back` in `body`, the same expression.

**Rejected replacement**: Engine implicit open/return - the template for the `@item` step is missing, but the variant of "some loops do not open/do not return" is blocked, and an additional `navigate` field is needed to switch, which makes it more verbose.

### D3: parameter shape (draft, prototype will be collected later)

```
do_each(
  item: ItemPattern,        // {role?, text?, resourceId?, cssSelector?} 按屏面取字段
  body: [Step],             // 每条的步骤；可用 @item
  until?: Until,            // {count: N} | {text: ...} | 默认「无更多条目且 reveal 到底」
  skip?: Skip,              // {text_matches: ...} 跳过命中的条目
  reveal?: "scroll"|"none", // 当前屏找不到未做的条目时，滚动找更多（列表任务默认 scroll）
  max_items?: N,            // 安全上限（缺省取自每调用资源上限）
)
```

`Step` reuses the step shape (tap/type/scroll/swipe/key/back/wait/assert/observe) of `do_steps`/`phone_run`, and brings `expect`/`expect_gone`/`wait_stable` conditional waiting - so that "wait until the advertisement is played to receive the button" is a one-step conditional waiting in body, rather than 14 external polls.

### D4: round-by-round guard with compact summary

Each cycle of the loop follows the normal execution and recording path, following the stopping rules of `BatchRunner`: body step failure, app switch, visual review required, expect unsatisfied, until hit - stop at each step, and record which step. **Key**: After the end, the model is given a **compact summary**, not a step-by-step screenshot:

```
{ done: 3, failed: 0, skipped: 0, stopped_at: null,
  per_item: [ {i:1, ok, note:"已打招呼"}, {i:2, ok, ...}, {i:3, ok} ] }
```

The model reads back the endings of N in one call, and N turns into 1 round - this is exactly the reward of "think once, execute many times" falling on token.

### D5: The boundary with existing tools (a one-sentence criterion taught to the model)

| scene | use |
|---|---|
| Determine several steps in one screen (fill in a form) | `do_steps` |
| Walk the fixed route across several screens | `phone_run` |
| **The same action is performed on multiple items (open → operate → return)** | **`do_each`** |
| Arbitrary program / data transformation / multi-tag (web page only) | `web_script` (escape port) |

`do_each` does not replace `do_steps`/`phone_run`, they are "linear"; `do_each` is "cyclic". `web_script` was retained for a long time, but after `do_each` covered 90% of its "point-by-point" usage, it degenerated into a rarely used arbitrary program port.

### D6: The decision-making layer only writes the words (does not move the runtime)

1. `capabilities/batch.md` Added: "When the same action needs to be performed on multiple items (click one by one→operate→return, such as saying hello one by one, receiving benefits one by one), use `do_each` to complete it in one go, instead of each one in one turn."
2. `feedback/loop.md`'s `guard.same_state` save from "If you are deliberately going through items one by one, carry on." was changed to "…going through items one by one, **put the remaining items in one do_each call instead of doing them one at a time**."
3. Added `tools/do_each.md`, with a real example of delivery class (click to open → say hello → return ×N).
4. When running without movement: No "3 consecutive times of the same action" detection will be added, and no new planning phase will be added.

## Risks / Trade-offs

- **"Find the next one and skip what has been done" is the most difficult point of the engine** (see Q1): ref needs to be deduplicated by the stable key (text/resourceId/ position) every time, and the entries with the same name are ambiguous. Run the prototype first and then finalize it.
- **Failure Semantics**: A greeting failed in delivery. Should we stop or skip and continue? Defaults to "stop and report" (safe), `on_error: skip` as optional (see Q4).
- **"Return list" is not always back**: body The last step is written by the model, and the engine is only responsible for "relocating item after returning, and stopping if it cannot be positioned", and does not guess the return method for the model.
- **Changing "Repeat" from a stuck signal to a batch signal may release the real stuck**: guard's exemption was originally released only after "passing it one by one". After changing it to "using do_each", if the model misjudges it as a cycle but actually goes around in a circle, `do_each`'s until/max_items will not be worse than it is now.

## Migration Plan

Purely new tools + two text changes in prompt words, no existing data migration. Rollback = Undo commit; `do_each` will not be adjusted until the model has been taught, the behavior is the same as today.

## Open Questions

- **Q1 Stable keys (prototype verified ✅)**: item What are the keys for deduplication? How to distinguish between entries with the same name? Prototype `core/.../agent/EachCursor.kt` (+ `EachCursorTest`) runs through: **`role|name`, conflicts with the same name are resolved by `role|name#k` (serial number in the container)**. Key findings: `resourceId` exists in the real a11y tree but **list entries are isomorphic** - N cards are of the same widget type and resourceId are exactly the same. It is impossible to distinguish between item 1 and item 2, so "priority resourceId" is rejected. ref Each snapshot is rearranged and cannot be used. The key of the unique name entry has nothing to do with the position (even if the list is reordered); the true name is determined by the position. Remaining margins: Position keys fail when list scrolls/items are removed - filed under Q2 (reveal).
- **Q2 reveal Semantics (prototype verified ✅)**: `ScrollCursor` Run-through - Stop condition = "Just scrolled once, and no new contentKey appeared during this screen reading." contentKey (`role|name`) is stable across scrolling: the entry key for scrolling out of the screen remains unchanged and will not be redone; `ordinal` (serial number with the same name) is position-dependent, invalid after scrolling, and cannot be used as a cross-screen key. Boundary: Entries with the same name converge to "do it once" - the element information is not enough to distinguish two entries with the same name across scrolls. The root cause depends on finer item matching to make contentKey unique, not on the key.
- **Q3 In-place loop (prototype verified ✅)**: Loop without opening items (rolling collection, batch read/receive) **No new mechanism required** - the executor only cares about "this item is not completed". When removing in-place, the list moves up, but contentKey remains unchanged, and the cursor is deduplicated as usual. v1 is supported directly, `body` can be expressed without `@item`/`back` (`EachRunnerTest.inPlaceRemovalDedupsWhenItemsShiftUp`).
- **Q4 on_error (prototype verified ✅) **: `stop` (safe default, failure will not be recorded done, leave it to the upper layer to decide to try again, and the rest will not be done) and `skip` (failure will also be recorded done, continue to the next, the delivery class "one failure will not block one screen") will be v1 exposed; `EachRunner.OnError` Run through both. The abstract contains `done/failed/stoppedAt/perItem`.
- **Relationship between Q5 and do_steps**: Will do_steps eventually converge into a special case of `count=1` of `do_each`, or will they coexist in the long term? This design coexists first, and then converges after observation and use.
