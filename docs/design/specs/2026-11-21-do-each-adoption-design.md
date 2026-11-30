# do_each Adoption rate: same shape loop reminder + few-shot + guard dead code cleanup

Date:2026-11-21
Status: Pending approval

## Intention and why

Actual measurement of cost structure: The money lies in "number of rounds × length of history + viewing screen", and the number of rounds is the greatest leverage. do_each (run the same step for each item in the list, N turns into 1 round) is currently the only ready-made gripper for this lever, but the real machine adoption rate is 0/3 - the scene model to be used is still observe→tap→back.

Root cause analysis (2026-11-21 session, the evidence is in the code):

1. **Midway reminder that the path is dead code**: `OperationGuards.arrived()` / `cycle()` has been called zero since the first public commit (093965fcd), `trail` / `visits` has never been written. The only copy (`guard.same_state`,feedback/tools.md) that would suggest do_each when the model is working step by step is therefore never emitted. Three supporting test names (such as `returningToTheSameScreenWithoutAnythingNewNudgesAtThree`) claim to trigger, but the assertion is `isEmpty()`.
2. **Decision dynamics are not conducive to spontaneous adoption**: The first point in the round-by-round decision-making is the local optimal; do_each requires handing over the identification rules at one time + multi-step body + trust in an unused engine; after manually doing 1~2 steps, the context has established the observe→tap→back mode.
3. **The decision window of the main model is narrow**: `ModelRouter` assigns the simple steps of step>1 to the lightweight model, and the weak model cannot construct legal composite calls.

## target

- When working item by item (open details → action → return) is repeated ≥3 times, the model receives a clear do_each suggestion - mechanism-level delivery, which does not rely on the model to think of it spontaneously.
- do_each The tool description comes with a realistic calling example to lower the threshold for first-time construction.
- same_state / state_cycle Dead code is resurrected (rather than deleted), and the test name is restored to be consistent with the assertion.

## non-target

- Do not change the do_each engine body (EachRunner / EachCursor / ScrollCursor).
- Do not change the lightweight model routing table (DoEach remains non-main-only - lightweight do_each calls are not blocked).
- No automatic triggering: The suggestion power lies with the model, and the engine does not change the item-by-item operation to do_each for it.
- Not pursuing 100% adoption rate; reminder is nudge, model has the right to continue itemizing.

## Counter target

- Spam reminders: Normal dual-screen back and forth (compare two pages), information flow refresh (observe→scroll) must not be triggered; each task can be reminded once at most.
- Prompt word expansion: Just finished the prompt word slimming, few-shot increment must be small (target <200 token).
- Any App Special case: recognition only looks at the verb sequence shape and interface state hash.
- Let’s leave the test that “doesn’t live up to its name”.

## constraint

- Prefix cache: Reminders are only appended as new messages between rounds and do not modify any sent messages (same as all notice).
- Universality: For AOSP general behavior, tested based on capabilities, no brand special cases will be made.
- Modify the category without modifying the case: threeStateLoopIsCaught Wait for the three tests to restore the true semantics, instead of just changing the assertion to be too green.

## Plan

### A. Same shape loop recognition → do_each Suggestion (main fix)

New class `EachLoopDetector`(core/agent), pure state machine, one instance per task:

- **Input**: AgentLoop Feed `(verb, ok)` at the end of each round (hanging near the existing `track.after(...)`).
- **Counting Rounds**: One on-screen verb per round. When do_steps batches, do_each, phone_run, compound tools, off-screen verbs (sandbox/memory/question, etc.) appear: the sequence is reset and the current round is not counted - they are inherently alternatives or interruptions.
- **Identification**: Maintain recent verb sequences, detect repetitions of length 2–5 motif:
  - Completely repeated ≥3 times (the last 3×L verbs are in L period, L∈[2,5])
  - motif contains exactly one `Back` and at least one `Tap` - the signature of "Open Details → Action → Return"
  - `ok=false`'s round interrupts continuous counting
  - If this task model has been used do_each, it will not be triggered.
- **False positive protection**: Duplication (observe→scroll without `Back` will never trigger; dual-screen comparison (A B A B) without motif without Back will never trigger.
- **After Trigger**: Once per mission. Output reminder, AgentLoop is appended to the history as `ctx.notice(source, text)` at the end of the round (the same delivery mechanism as `TurnPolicy.unconfirmed`, only additions but no changes).
- **Copywriting**: New feedback key `loop.repeating_items`(prompts/feedback/loop.md): Explain the detected pattern clearly ("Recent N steps are repeated Open→Operation→Return"), it is recommended to put the remaining entries into do_each once, and give item/body minimum writing tips (point to the tool description, do not repeat the full text).
- **By the way**: When injecting suggestions `track.markRecovery()` - the next step is to force the return to the main model and let the strong model make this batch decision (corresponding to root cause 3, reusing the existing "recovery step" semantics, zero new mechanism).

### B. few-shot (in tool description)

`prompts/tools/do_each.md`: Replace the existing one-line example with a 4-step real body (open → wait for details to load → action → return), and use the common writing method of "list-by-item operation" for the scene. Only add the tool description, leave capabilities/batch.md unchanged, and do not repeat it in two places. The increment is controlled within 200 token.

### C. same_state / state_cycle Resurrection

Choose resurrection instead of deletion: division of labor between two channels - A looks at the verb shape, and is responsible for accurately listing each scene (whether the details page is isomorphic or not); C looks at the interface status hash, and is responsible for "irregular repeated visits" (A→B→C→A→D→A maze) and periodic circles.

- **`frame()` Wiring**: When the new frame hash is different from the previous frame (and frameId is replaced):
  - `trail` Append the hash (Add only if adjacent ones are different, capped at TRAIL_KEEP=64)
  - hash is already at `seenStates` (return to old state) → `out += arrived(hash)`
  - Then `out += cycle()`
- **The gate remains as is (builder check ruling)**: I considered releasing the `arrived()` gate of cycle to let the list scene go same_state, rejected - `cycle()` is non-empty for a single round trip (rounds=1), and the list scene will be suppressed every time it returns to the list screen; if the gate is relaxed to "rounds "Suppress it only when it reaches the reminder level", a 3-cycle cycle will send 3 same_state in a row before it is state_cycle's turn, violating the reminder and spamming the anti-target. Keep "Said by cycle when circling": same_state coverage of irregular return visits, state_cycle coverage of periodic loops, A channel coverage list.
- **cycleLadder First level 2→3**: A B A B (2 turns) is a legal dual-screen comparison operation, first level 2 is too sensitive; mentioned 3(A B A B A B It takes three rounds to remind), level 4 and stop remain unchanged. sameStateLadder [3,6,stop] remains unchanged.
- **Testing to restore true semantics**:
  - `returningToTheSameScreenWithoutAnythingNewNudgesAtThree`: Use an irregular return sequence (return to the same screen through different new pages each time), assert that when the third arrival is same_state Warn and remind with do_each suggestions.
  - `threeStateLoopIsCaught`:1→2→3 turns three times, asserting state_cycle Warn (and there is no same_state in the whole process - the periodic cycle is said by the cycle channel alone).
  - `cycleStopFollowsTheStepBudget`:budget 30 → stop Level max(6, 30/5)=6 circles, assertion stop occurs at the corresponding frame number.
  - `backAndForthBetweenTwoStatesDoesNotStopProgress`: 3 frames, 2 circles < 3, the assertion empty still holds after the first level is raised, and is retained as it is, worthy of its name.

### An option not to do (record for future reference)

- "Relax the cycle gate of arrived() to let the list scene go same_state": Every time the list returns to the screen, it is suppressed by a half cycle of rounds=1. If it is released, 3 same_state will be sent in a 3-cycle cycle, which violates the anti-spam goal; the list scene is responsible for the A channel and is abandoned.
- "According to the old comment semantics (reset visits after seeing the new state)": It will make same_state almost never trigger, and resurrection will lose its meaning and be discarded.

## Verify

- JVM:`:core:test` All green - guard test rewrite + EachLoopDetector single test:
  - Typical list mode ([Observe,Tap,Back]×3, [Tap,Back]×3) triggers once
  - observe→scroll Refreshing the information flow does not trigger; dual-screen comparison does not trigger
  - Failed round interruption; it will not be repeated after being triggered once; it will not be triggered after the model has been used do_each
  - do_steps/ Don’t count accidental touches when compound tools appear.
- Full return: `./gradlew :app:testDebugUnitTest` (note: naked `:app:test` will OOM).
- Real machine (user required to be present): LiveRun Retest of 3 list tasks - `loop.repeating_items` reminder appears in the record; adoption rate target ≥1/3 (the model initiates a do_each call after the reminder). The real machine results backfill this document.

## Risks and Mitigation

| Risk | Mitigation |
|---|---|
| The reminder time is too late (remind after the third repetition) | Acceptable: The first 2~3 items are a necessary stage for the model to understand the list; a premature reminder will interrupt normal exploration. |
| The lightweight model still cannot construct a valid model after receiving the reminder do_each | When injecting suggestions markRecovery, the next step is to force the main model |
| few-shot Add token | Tool only description one place, 200 token upper limit |
| False alarm for normal dual-screen operation after resurrecting cycle | First level 2→3; warn level only reminds and does not stop |
| Reminder that the model is still ignored after entering the history | nudge This is the positioning; real machine adoption rate retest will give real data, and then decide whether to upgrade the means |
