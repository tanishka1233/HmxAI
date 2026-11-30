# Cross-screen loop primitive `do_each`: think about repeated tasks once and execute them multiple times

## Why

In the real running record, the task of "repeating the same action for multiple entries" agent is done one by one by "observation → hands-on → observation". The entire history + a new screenshot is reissued in each round, and the cost is accumulated according to O(N²). Example:

- The real record of receiving benefits by watching ads (`20261114-223716-79pbvk`): 35 rounds of model calls only performed "watch 3 ads and receive once each"; `wait`+`observe` polled 14 times, turned off ads `tap` 12 times, `do_steps`/`phone_run` 0 times; input token increased from 15K to 148K.
- Posting a greeting task "Click to open → Say hello → Return ×N" is the same: cross-screen loop, there are no tools to express on the mobile phone.

There are two levels of root causes (see design for details):

1. **Capability layer**: There is no "loop" primitive on the mobile phone side - `do_steps` only approves single-screen linearity, `phone_run` cross-screen but linearly, only web pages `web_script` can loop (but the entire JS program needs to be written). There is no tool to fill in the shape of "cross-screen loop" on mobile phones.
2. **Decision-making layer**: There is no mechanism for the model to "recognize repetition, commit a cycle"; `batch.md` only teaches filling in forms, `effect`/`guard` vocabulary reads "repetition" as "stuck" and "verification" as "virtue".

## What Changes

- A new cross-screen loop primitive **`do_each`** is added. One tool serves both mobile phones and web pages: declarative expression "execute the same step one by one for several items", think once, and execute the engine multiple times.
- The loop structure (find next/skip what has been done/execute loop body/terminate/result summary) is shared; the only thing assigned by screen is "How to recognize a item" (mobile phone a11y vs web page DOM) and action executor (abstracted by ActionExecutor).
- The decision-making team will first only remove the wording and not the runtime**: `batch.md` Added instructions and real examples of "Repeat → do_each"; `guard.same_state`'s exemption was upgraded from "carry on" to "There are N remaining similar entries, use do_each to complete them in one go"; new `do_each.md` was added.
- The identification/planning phase is repeated during runtime as the follow-up direction. This design only leaves the report form (compact summary) in the engine and does not implement the identification logic.

## Capabilities

### New Capabilities

- `do-each`: Cross-screen loop primitives - item positioning (dispatched by screen), loop body steps (reusing do_steps step semantics), skip/termination conditions, round-by-round guard, compact result summary.

### Modified Capabilities

- `batch` (`batch.md` wording), `feedback` (`guard.same_state` wording) - text only.

## Impact

- core: New loop executor (same family as `BatchRunner` - item positioner interface + loop control + result summary; `Verb.DoEach`, `AgentTool` registration `do_each`, `ToolSpec` generation.
- Screen wiring: The mobile phone item positioning goes through the a11y tree (role/text/resourceId), the web page goes through the DOM (cssSelector/role); the action goes through the existing execution and recording path (send/post/pay and other controlled actions pass through the gate as usual).
- prompts: Add `tools/do_each.md`; change `capabilities/batch.md`, `feedback/loop.md` (`guard.same_state`).
