# do_each Adoption rate Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** When the model works step by step (open details → action → return and repeat ≥3 times), it receives mechanism-level do_each suggestions, and resurrects same_state/state_cycle to guard the dead code and give do_each instructions to match the realistic examples.

**Architecture:** Added pure state machine `EachLoopDetector`(core/agent) to identify repetitions according to the shape of the verb sequence, AgentLoop feed it at the end of the round, add a reminder with `ctx.notice` after hit and `track.markRecovery()` to return to the main model in the next step; at the same time, pick up `arrived()`/`cycle()` in `OperationGuards.frame()` Two existing judgments (interface state dimension, complementary to shape dimension).

**Tech Stack:** Kotlin,JUnit4,Gradle (`:core` pure JVM module).

**Spec:** `docs/design/specs/2026-11-21-do-each-adoption-design.md`

## Global Constraints

- Universal AOSP behavior, only looking at verb sequence shapes and interface state hashes; **disallows any App/ brand exceptions**.
- The prompt word change only adds to the sent message but does not change the sent message (prefix cache); few-shot increment <200 token.
- Feedback keys are unique between `feedback/loop.md` and `feedback/tools.md`, and each key must have a code referenced as a `"<key>"` literal (`PromptLayoutTest.noOrphanFeedbackKeys` is mandatory).
- The test name must be consistent with the semantics of the assertion, and there should be no test names that do not live up to the facts.
- Working branch `worktree-do-each-adoption`(worktree), do not touch main; do not change the version number (not released).
- For full regression, use `./gradlew :app:testDebugUnitTest` (**Don’t use naked `:app:test`, you will OOM**).

## Review Focus

1. `frame()` in `trail` must be updated before `arrived()` - the order is reversed, the suppression of cycle in `arrived()` will use the old trajectory (timing sequence bug, the test only asserts that the final conclusion cannot be caught, and needs to be covered by use cases).
2. `EachLoopDetector` should be triggered when the sequence is full `REPEATS*l` (when L=2, the sixth verb is triggered and must not wait until window 15 is full).
3. Pure scrolling information flow `[Observe, Scroll]×N` and motif other than dual-screen comparison `[Tap?, Back]` will never trigger (false positive protection).
4. `cycleLadder` After the first level 2→3, confirm that no other code/tests in the warehouse depend on the old threshold 2 (grep `cycleLadder` All references).
5. When the batch (do_steps) is interleaved with the single step `eachLoop.reset()`, there is no leakage: the half sequence before the batch must not be spliced ​​to the end of the batch.

---

### Task 1: Resurrection same_state / state_cycle Guard

**Files:**
- Modify: `core/src/main/kotlin/com/wangzan101/mika/core/safety/guard/OperationGuards.kt`(frame() 169-189 lines range)
- Modify: `core/src/main/kotlin/com/wangzan101/mika/core/safety/guard/GuardRules.kt`(cycleLadder 57 lines + class comment circles)
- Test: `core/src/test/kotlin/com/wangzan101/mika/core/safety/guard/OperationGuardsTest.kt` (three tests on lines 114-183)

**Interfaces:**
- Consumes: Existing `OperationGuards.frame(id: String, hash: Long): List<GuardVerdict>`, `GuardRules.cycle(trail: List<Long>): Cycle?`, `GuardVerdict(code, severity, evidence, nudge)`.
- Produces: `GuardRules.cycleLadder(budget: Int?): List<Int>` is changed to `[3, 4, lateStop(budget, 5, 6)]` (Task 3 does not depend on this task interface, but the same test file).

- [ ] **Step 1: Rewrite failed test**

Rewrite the three tests in `OperationGuardsTest.kt` (the assertion restores the true semantics consistent with the test name; note that the cycle gates of `arrived()` remain as is - same_state is not said when going in circles, and is said by state_cycle alone, so the first test must use an **irregular** callback sequence):

```kotlin
@Test fun returningToTheSameScreenWithoutAnythingNewNudgesAtThree() {
    val g = OperationGuards()
    g.frame("s0", 1L)
    // 每次经不同的新页面回到同一屏(不规则回访,不构成周期):第二次到 1 不提醒,第三次提醒
    val out1 = listOf(2L, 3L, 4L, 1L).mapIndexed { i, h -> g.noteAction(); g.frame("a$i", h) }.flatten()
    assertTrue(out1.toString(), out1.none { it.code == "same_state" || it.code == "state_cycle" })
    val out2 = listOf(5L, 6L, 7L).mapIndexed { i, h -> g.noteAction(); g.frame("b$i", h) }.flatten()
    assertTrue(out2.toString(), out2.isEmpty())
    g.noteAction()
    val last = g.frame("b3", 1L)
    assertEquals(listOf("same_state"), last.map { it.code })
    assertEquals(Severity.Warn, last.single().severity)
    assertTrue(last.single().nudge!!.contains("do_each"))
}

@Test fun threeStateLoopIsCaught() {
    val g = OperationGuards()
    g.frame("s0", 1L)
    // 1→2→3 转满三圈(trail 攒到 9)时提醒兜圈;周期循环全程没有 same_state(由 cycle 通道单独说)
    val seq = listOf(2L, 3L, 1L, 2L, 3L, 1L, 2L, 3L)
    val verdicts = seq.mapIndexed { i, h -> g.noteAction(); g.frame("s${i + 1}", h) }
    assertTrue(verdicts.dropLast(1).flatten().none { it.code == "state_cycle" || it.code == "same_state" })
    assertEquals(listOf("state_cycle"), verdicts.last().map { it.code })
    assertEquals(Severity.Warn, verdicts.last().single().severity)
}

@Test fun cycleStopFollowsTheStepBudget() {
    val g = OperationGuards(stepBudget = 30)
    g.frame("s0", 1L)
    // budget 30 → 梯 [3, 4, max(6, 30/5)=6]:第 5 帧(rounds 3)、第 7 帧(rounds 4)提醒,第 11 帧(rounds 6)叫停
    var stopAt = 0
    val warnAt = mutableListOf<Int>()
    for (i in 1..11) {
        g.noteAction()
        val v = g.frame("s$i", if (i % 2 == 1) 2L else 1L)
        if (v.any { it.code == "state_cycle" && it.severity == Severity.Warn }) warnAt += i
        if (g.stop != null) { stopAt = i; break }
    }
    assertEquals(listOf(5, 7), warnAt)
    assertEquals(11, stopAt)
    assertEquals("state_cycle", g.stop?.code)
}
```

And leave `backAndForthBetweenTwoStatesDoesNotStopProgress` as is (after the first level is mentioned 3, 3 frames rounds=2 are not triggered, and the assertion empty is worthy of the name).

- [ ] **Step 2: Failed to run test confirmation**

Run: `./gradlew :core:test --tests '*OperationGuardsTest*' --console=plain -q`
Expected: FAIL——`returningToTheSameScreen…` cannot get same_state (dead code), `threeStateLoopIsCaught` cannot get state_cycle, `cycleStop…`’s stopAt is 0.

- [ ] **Step 3: Wiring arrived()/cycle() Enter frame(), change to ladder**

The `OperationGuards.frame()` block of `if (!same)` is changed to (the order is semantics: trail updates first, then arrived, then cycle):

```kotlin
if (!same) {
    pageChanged()
    if (trail.lastOrNull() != hash) {
        trail.addLast(hash)
        while (trail.size > TRAIL_KEEP) trail.removeFirst()
    }
    if (seenStates.add(hash)) progress() else out += arrived(hash)
    out += cycle()
}
```

`arrived()` The main body **does not move** (cycle The gate remains: "It is said by cycle when circling, not repeated here").

`GuardRules.cycleLadder` was changed to `listOf(3, 4, lateStop(budget, 5, 6))`; in the class annotation table, the reminder column of the line "circling between two or three states (whole number of circles) | 2, 4 |..." was changed to "3, 4"; the line "Return to the same state for the N time before reaching the new state" was changed to "Return to the same state (does not repeat when going in circles, let's say the circle)".

- [ ] **Step 4: grep Confirm that there are no other dependencies on the old header 2**

Run: `grep -rn "cycleLadder" core/src --include="*.kt"`
Expected: There are only two places: `GuardRules.kt` (definition) and `OperationGuards.kt` (call); no other threshold assumptions.

- [ ] **Step 5: Run the test to confirm it passed**

Run: `./gradlew :core:test --tests '*OperationGuardsTest*' --console=plain -q`
Expected: PASS (including all existing tests such as reserved `backAndForth…` and `manyActionsWithoutANewScreen…`.

- [ ] **Step 6: Commit**

```bash
git add core/src/main/kotlin/com/wangzan101/mika/core/safety/guard/OperationGuards.kt core/src/main/kotlin/com/wangzan101/mika/core/safety/guard/GuardRules.kt core/src/test/kotlin/com/wangzan101/mika/core/safety/guard/OperationGuardsTest.kt
git commit -m "fix(guard): 接回 same_state/state_cycle 判定,兜圈提醒首级 2→3"
```

---

### Task 2: EachLoopDetector Pure state machine

**Files:**
- Create: `core/src/main/kotlin/com/wangzan101/mika/core/agent/EachLoopDetector.kt`
- Test: `core/src/test/kotlin/com/wangzan101/mika/core/agent/EachLoopDetectorTest.kt`

**Interfaces:**
- Produces:
  - `internal class EachLoopDetector`,`fun feed(verb: Verb?, ok: Boolean): Boolean`(This reminder returns true, at most once per task),`fun reset()`
  - Constants `EachLoopDetector.REPEATS = 3`, `MAX_MOTIF = 5`, `WINDOW = REPEATS * MAX_MOTIF`
- Consumes: `com.hmx.assistant.core.tool.Verb`。

- [ ] **Step 1: Write failed test**

```kotlin
package com.hmx.assistant.core.agent

import com.hmx.assistant.core.tool.Verb
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EachLoopDetectorTest {
    private fun EachLoopDetector.feedAll(varbs: List<Verb>, ok: Boolean = true): List<Boolean> =
        varbs.map { feed(it, ok) }

    @Test fun openActBackThreeTimesFiresOnceAtTheNinth() {
        val d = EachLoopDetector()
        val rounds = List(4) { listOf(Verb.Observe, Verb.Tap, Verb.Back) }.flatten()
        val fired = d.feedAll(rounds)
        assertEquals(fired.indices.filter { fired[it] }, listOf(8))
    }

    @Test fun tapBackPairFiresAtTheSixth() {
        val d = EachLoopDetector()
        val fired = d.feedAll(List(4) { listOf(Verb.Tap, Verb.Back) }.flatten())
        assertEquals(listOf(5), fired.indices.filter { fired[it] })
    }

    @Test fun feedScrollingNeverFires() {
        val d = EachLoopDetector()
        assertFalse(d.feedAll(List(6) { listOf(Verb.Observe, Verb.Scroll) }.flatten()).any { it })
    }

    @Test fun twoScreenCompareNeverFires() {
        val d = EachLoopDetector()
        // motif 里必须恰一个 Back 且至少一个 Tap:[Observe, Back] 不含 Tap,不触发
        assertFalse(d.feedAll(List(4) { listOf(Verb.Observe, Verb.Back) }.flatten()).any { it })
    }

    @Test fun failureBreaksTheStreak() {
        val d = EachLoopDetector()
        assertFalse(d.feedAll(List(2) { listOf(Verb.Tap, Verb.Back) }.flatten()).any { it })
        assertFalse(d.feed(Verb.Tap, false))
        // 失败后重新攒满 3 次才触发(证明失败前的半截没算进去)
        val fired = d.feedAll(List(3) { listOf(Verb.Tap, Verb.Back) }.flatten())
        assertEquals(listOf(5), fired.indices.filter { fired[it] })
    }

    @Test fun usedDoEachDisarms() {
        val d = EachLoopDetector()
        d.feed(Verb.DoEach, true)
        assertFalse(d.feedAll(List(3) { listOf(Verb.Tap, Verb.Back) }.flatten()).any { it })
    }

    @Test fun nonScreenVerbBreaksTheStreak() {
        val d = EachLoopDetector()
        d.feedAll(List(2) { listOf(Verb.Tap, Verb.Back) }.flatten())
        d.feed(Verb.WebSearch, true)
        val fired = d.feedAll(List(3) { listOf(Verb.Tap, Verb.Back) }.flatten())
        assertEquals(listOf(5), fired.indices.filter { fired[it] })
    }

    @Test fun resetClearsHalfFormedStreak() {
        val d = EachLoopDetector()
        d.feedAll(List(2) { listOf(Verb.Tap, Verb.Back) }.flatten())
        d.reset()
        val fired = d.feedAll(List(3) { listOf(Verb.Tap, Verb.Back) }.flatten())
        assertEquals(listOf(5), fired.indices.filter { fired[it] })
    }
}
```

(`assertEquals` requires `org.junit.Assert.assertEquals` import.)

- [ ] **Step 2: Run confirmation failed**

Run: `./gradlew :core:test --tests '*EachLoopDetectorTest*' --console=plain -q`
Expected: FAIL——`EachLoopDetector` does not exist (compilation error).

- [ ] **Step 3: Implementation `EachLoopDetector`**

Semantics (only reasonable implementation):

```kotlin
package com.hmx.assistant.core.agent

import com.hmx.assistant.core.tool.Verb

/**
 * 逐条干活的识别:最近动词序列里「开详情→动作→返回」的 motif 完整重复 [REPEATS] 次时提醒一次 do_each。
 * 只看形状不看内容;失败、非屏动词都打断;模型自己用了 do_each 就解除武装。纯状态机,每任务一个实例。
 */
internal class EachLoopDetector {
    private val seq = ArrayDeque<Verb>()
    private var fired = false
    private var disarmed = false

    fun reset() = seq.clear()

    /** 喂一轮的动词([ok] 为这轮成功);该提醒返回 true(每任务最多一次)。 */
    fun feed(verb: Verb?, ok: Boolean): Boolean {
        if (verb == Verb.DoEach) disarmed = true
        if (verb == null || !ok || verb !in COUNTED) { reset(); return false }
        seq.addLast(verb)
        while (seq.size > WINDOW) seq.removeFirst()
        if (fired || disarmed) return false
        if (!repeating()) return false
        fired = true
        return true
    }

    /** 最近 [REPEATS]×l 个动词呈 l 周期,motif 恰含一个 Back 且至少一个 Tap(开详情→动作→返回的签名)。 */
    private fun repeating(): Boolean {
        for (l in 2..MAX_MOTIF) {
            if (seq.size < REPEATS * l) continue
            val window = seq.toList().takeLast(REPEATS * l)
            val motif = window.take(l)
            if (window.chunked(l).any { it != motif }) continue
            if (motif.count { it == Verb.Back } == 1 && Verb.Tap in motif) return true
        }
        return false
    }

    companion object {
        const val REPEATS = 3
        const val MAX_MOTIF = 5
        const val WINDOW = REPEATS * MAX_MOTIF
        private val COUNTED = setOf(
            Verb.Observe, Verb.ListElements, Verb.Tap, Verb.TypeText, Verb.ClearText,
            Verb.Scroll, Verb.Swipe, Verb.Back, Verb.PressKey,
        )
    }
}
```

- [ ] **Step 4: Operation confirmation passed**

Run: `./gradlew :core:test --tests '*EachLoopDetectorTest*' --console=plain -q`
Expected: PASS (8 use cases).

- [ ] **Step 5: Commit**

```bash
git add core/src/main/kotlin/com/wangzan101/mika/core/agent/EachLoopDetector.kt core/src/test/kotlin/com/wangzan101/mika/core/agent/EachLoopDetectorTest.kt
git commit -m "feat(agent): EachLoopDetector 识别逐条干活的动词形状"
```

---

### Task 3: AgentLoop Wiring + loop.repeating_items Copywriting

**Files:**
- Modify: `core/src/main/kotlin/com/wangzan101/mika/core/agent/AgentLoop.kt` (near `val track = StepTrack()` ~515 lines, single-step path `track.after(...)` ~779 lines, `batch()` beginning ~955 lines)
- Modify: `core/src/main/resources/prompts/feedback/loop.md` (add new key at the end)
- Modify(regenerated): `core/src/test/resources/prompt-surface/feedback-loop.txt`

**Interfaces:**
- Consumes: Task 2 of `EachLoopDetector.feed/reset`, `EachLoopDetector.REPEATS`;`ctx.notice(source: String, text: String): Message`(ContextBuilder.kt:160);`Feedback.format(key, vararg vars)`;`track.markRecovery()`(StepTrack).
- Produces: feedback key `loop.repeating_items`, with placeholder `{{count}}`.

- [ ] **Step 1: Add feedback copy**

`prompts/feedback/loop.md` Append at the end (self-contained, no blanks at the beginning and end, English):

```
## loop.repeating_items
Your last steps repeat the same cycle — open an item, act on it, go back — {{count}} times in a row. If items remain, finish them in one do_each call instead of one item per turn: item says how to recognize one entry (role/text/resourceId), body is the steps for ONE item with "@item" as targetText, ending with back.
```

- [ ] **Step 2: Wiring (three minor changes)**

a) `val track = StepTrack()` followed by: `val eachLoop = EachLoopDetector()`
b) After the single-step path `track.after(tools.verb(first.name), !isError, ran.verdicts.isNotEmpty() || advice != null, exec.changed, false, exec.place?.name)` (~779 lines), add:

```kotlin
if (eachLoop.feed(verb, !isError)) {
    history += ctx.notice(EACH_LOOP_SOURCE, Feedback.format("loop.repeating_items", "count" to EachLoopDetector.REPEATS))
    track.markRecovery()
}
```

c) `batch()` At the beginning of the function (before `val (parsed, problem) = BatchRunner.parse(...)` add: `eachLoop.reset()`(Review Focus #5).

companion object Add: `private const val EACH_LOOP_SOURCE = "each loop"`. `Feedback` already exists in the import file (used by StuckAdvice), `EachLoopDetector` does not need import in the same package.

- [ ] **Step 3: Run PromptLayoutTest to confirm that the key has references and no orphans**

Run: `./gradlew :core:test --tests '*PromptLayoutTest*' --console=plain -q`
Expected: PASS(`noOrphanFeedbackKeys` Found `"loop.repeating_items"`) in the code.

- [ ] **Step 4: Regenerate prompt word samples and run all prompt tests**

Run: `./gradlew :core:test --tests '*PromptSurface*' -PupdateSnapshots --console=plain -q && ./gradlew :core:test --tests '*PromptSurface*' --tests '*PromptLayoutTest*' --console=plain -q`
Expected: The first command regenerates `feedback-loop.txt`; the second command PASS.
Then `git diff --stat core/src/test/resources/prompt-surface/` confirms that only `feedback-loop.txt` has changed (if there are other files changed, stop and check the reason).

- [ ] **Step 5: Run AgentLoop related tests**

Run: `./gradlew :core:test --tests '*AgentLoop*' --tests '*StuckAdvice*' --console=plain -q`
Expected: PASS。

- [ ] **Step 6: Commit**

```bash
git add core/src/main/kotlin/com/wangzan101/mika/core/agent/AgentLoop.kt core/src/main/resources/prompts/feedback/loop.md core/src/test/resources/prompt-surface/feedback-loop.txt
git commit -m "feat(agent): 逐条干活重复 3 次时提醒改用 do_each,提醒后回主模型"
```

---

### Task 4: do_each.md few-shot

**Files:**
- Modify: `core/src/main/resources/prompts/tools/do_each.md`(example sentence at the end)
- Modify (regenerated): `core/src/test/resources/prompt-surface/tools.txt` (and any rendering described by do_each)

**Interfaces:**
- Consumes: None (pure copywriting); do_each The op set of body is subject to the enum of `DoEach.kt:50` (tap/type/clear/scroll/swipe/key/back/wait/assert/observe, the parameters of `wait` are `whenText`/`timeoutMs`).
- Produces: No interface.

- [ ] **Step 1: Change example**

Existing example sentences in `do_each.md`:

`Example — open each item, read its page, go back: do_each(item={"role":"Button"}, body=[{"op":"tap","targetText":"@item"},{"op":"observe"},{"op":"back"}], reveal="scroll").`

Replace with (4-step real body, including wait):

`Example — open each entry, tap Like on its page, go back: do_each(item={"role":"Button"}, body=[{"op":"tap","targetText":"@item"},{"op":"wait","whenText":"Like","timeoutMs":3000},{"op":"tap","targetText":"Like"},{"op":"back"}]).`

The rest of the text remains unchanged; the entire paragraph increments <200 token.

- [ ] **Step 2: Regenerate the gold sample and run the prompt test**

Run: `./gradlew :core:test --tests '*PromptSurface*' --tests '*PromptLayoutTest*' -PupdateSnapshots --console=plain -q && ./gradlew :core:test --tests '*PromptSurface*' --console=plain -q`
Note: `sizes.txt` gold sample belongs to `PromptLayoutTest.layerSizesRendered`, and it must be regenerated with `--tests '*PromptLayoutTest*'`. Just running `*PromptSurface*` will not update it.
Expected: PASS;`git diff --stat core/src/test/resources/prompt-surface/` only move files containing do_each descriptions (tools.txt, if layer there may also be full text tools, check one by one diff to see that the content is indeed just an example of this sentence).

- [ ] **Step 3: Commit**

```bash
git add core/src/main/resources/prompts/tools/do_each.md core/src/test/resources/prompt-surface/
git commit -m "docs(tools): do_each 示例换成含等待的 4 步真实 body"
```

---

### Task 5: Full return

**Files:** None (verification task).

- [ ] **Step 1: core Full amount**

Run: `./gradlew :core:test --console=plain -q`
Expected: PASS。

- [ ] **Step 2: app Full amount (note not naked: app:test)**

Run: `./gradlew :app:testDebugUnitTest --console=plain -q`
Expected: PASS。

- [ ] **Step 3: Commit (if fixed) and report**

If there is no need to submit, report directly: two test tasks are green, and the submission list of branch `worktree-do-each-adoption` (`git log --oneline main..HEAD`). Real machine LiveRun retest (adoption rate ≥1/3) is not included in this plan and needs to be done separately by the user on site.
