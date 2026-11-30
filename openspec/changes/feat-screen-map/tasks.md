# Task: Screenshot (screen map)

> **Implementation basis**: `openspec/changes/feat-screen-map/design.md` (D1–D10), this plan corresponds to each item.
> **Branch**: `worktree-screen-map` (standalone worktree, immobile main). Do it all at once, no installments.
> Tasks are arranged in dependency order, and each task is independently testable and submitted independently; use TDD (write the failed test first and then implement it).

## global agreement

- New modules: core Side `com.wangzan101.mika.core.screen.map`; app Side Drop `app/src/main/java/com/wangzan101/mika/knowledge/`.
- Reuse the screen recognition caliber `RouteAnchors.texts(snapshot)` (fixed skeleton: remove numbers, remove lists/scrollable content, remove input boxes, remove user-typed words, leaving only title bars/labels/buttons).
- 屏身份确定性：屏 id = `sha256(app + "\u0000" + 首次骨架锚点签名)` 截前 16 hex；同一批运行记录重建两遍 → 逐字节相同（可整体 `rebuild`）。
- Serialize using kotlinx.serialization (precedent: `core/learn/replay/Route.kt` for `RouteCodec`).
- Test command: core single test `./gradlew :core:test`; app single test `./gradlew :app:testDebugUnitTest`.
- Chinese submission information, each task separately commit.

## Review Focus (The specifications are not written, but the input that is most likely to bite people, each one is nailed by the test of the assigned task)

1. **Screen recognition misrecognition**: When two screens share common text such as "OK/Return/Set", you must not rely on it to judge the two screens as the same screen - the rarity must be downgraded (Task 2 test).
2. **No guessing below the threshold**: When a screen has only fuzzy anchor points, or there is no such screen in the picture, `identify` must return None instead of hard matching the nearest screen (Task 2 test).
3. **Two structures on one page**: When banner/ is missing, the skeleton still matches (coverage threshold < 1.0); when disjoint is true, the skeleton is split into two screens, and there is no error (tested in tasks 2 and 3).
4. **Old route after page update**: Playback landed on the wrong screen and it still doesn’t work after trying again → Diverged, never continue (Task 7 test).
5. **Failure to read and write equals no image**: When the image file is damaged/conflicts, screen recognition and injection will run as usual, and the task will not be affected (Task 6 test).

---

### Task 1: Screen entity + deterministic screen id (core)

**Files:**
- Create: `core/src/main/kotlin/com/wangzan101/mika/core/screen/map/ScreenNode.kt`
- Test: `core/src/test/kotlin/com/wangzan101/mika/core/screen/map/ScreenNodeTest.kt`

**Interfaces:**
- Produces (used in subsequent tasks):
  - `enum class TransitionEffect { NAVIGATED, STATE_CHANGED, NONE, LEFT_APP, UNKNOWN }`
  - `data class Transition(val action: String, val target: String?, val effect: TransitionEffect, val to: String?, val count: Int = 0, val offTrack: Int = 0)`，`key()` = `(action, target, effect, to)`
  - `data class ScreenNode(val id: String, val app: String, val name: String = "", val anchors: Map<String, Int> = emptyMap(), val levels: Map<String, Int> = emptyMap(), val transitions: Map<String, Transition> = emptyMap(), val visits: Int = 0, val status: String = "provisional")`
  - `object ScreenId { fun of(app: String, signature: String): String }` —— sha256 Cut off before 16 hex
  - `object ScreenNodeCodec { fun encode(n: ScreenNode): String; fun decode(s: String): ScreenNode }`

- [ ] **1.1 Write failure test**: `ScreenNodeTest`——`ScreenId.of` The same as the input twice, different app/ The signature is different and stable (does not change with time); `ScreenNodeCodec` round-trip (encode→decode is equal to the original object); `Transition.key()` The five-tuple is consistent.
- [ ] **1.2 Failed to run test to confirm** (class does not exist). Run: `./gradlew :core:test --tests "*ScreenNodeTest"`, expects FAIL.
- [ ] **1.3 Implementation of `ScreenNode.kt`**: Above table type + `@Serializable` annotation, `ScreenId.of` is truncated by `sha256(app + "\u0000" + signature)` by 16 hex, `key()` is calculated internally by `Transition`.
- [ ] **1.4 Run the test to confirm it passed**.
- [ ] **1.5 提交**：`feat(screenmap): 屏实体与确定性屏 id`

---

### Task 2: Screen recognition `ScreenRecognizer` (core, pure function zero model call)

**Files:**
- Create: `core/src/main/kotlin/com/wangzan101/mika/core/screen/map/ScreenRecognizer.kt`
- Test: `core/src/test/kotlin/com/wangzan101/mika/core/screen/map/ScreenRecognizerTest.kt`

**Interfaces:**
- Consumes: `ScreenNode`, `RouteAnchors.texts` (`core/learn/replay/Route.kt`, signature `fun texts(s: ScreenSnapshot): List<String>`)
- Produces:
  - `data class Recognition(val id: String, val confidence: Double, val matched: Set<String>)`
  - `fun identify(texts: Set<String>, nodes: List<ScreenNode>, confidenceMin: Double = 0.5): Recognition?` —— 按 `(重合数, 覆盖率, 稀有度)` 排序取最像，置信度低于阈值返回 null；见 design D2。

**稀有度**：`rarity(text) = 1.0 / max(1, 该 text 在多少个节点的 anchors 里出现)`；`confidence = 覆盖率`（|S∩anchors| / |anchors|）与稀有度加权后的分，具体权重先给 `0.5*覆盖率 + 0.5*稀有度归一`，真机再调（design D10）。

- [ ] **2.1 Write failed test**: `ScreenRecognizerTest` Coverage——
  - Multiple anchor points on the same screen are hit → recognized correctly; one anchor point is missing (coverage is still up to standard) → still recognized correctly ("missing banner" for two structures on one page);
  - Universal text ("OK" and "Return") appears on multiple screens → the rarity is downgraded because it does not recognize the two screens as the same screen (Review Focus #1);
  - There is only a fuzzy anchor point / there is no screen in the picture → Return to null (Review Focus #2).
- [ ] **2.2 Run test to confirm failure**.
- [ ] **2.3 Implementation of `identify`**: First filter out the skeleton text collection according to the caliber of `RouteAnchors.texts`, and then calculate overlap/coverage/rarity sorting; if it is lower than `confidenceMin`, return to null.
- [ ] **2.4 Run the test to confirm it passed**.
- [ ] **2.5 提交**：`feat(screenmap): 认屏（骨架锚点+覆盖+稀有度+置信度）`

---

### Task 3: Mapping `ScreenMapBuilder` (deterministic reconstruction from running records)

**Files:**
- Create: `core/src/main/kotlin/com/wangzan101/mika/core/screen/map/ScreenMapBuilder.kt`
- Test: `core/src/test/kotlin/com/wangzan101/mika/core/screen/map/ScreenMapBuilderTest.kt`

**Interfaces:**
- Consumes: `ScreenNode`, `Transition`, `RunEvent.ActionTarget` (`core/run/record/RunEvent.kt`, including `before/after: Anchors`, `tool`, `target`), `RouteAnchors`
- Produces:
  - `class ScreenGraph(val app: String, val nodes: Map<String, ScreenNode>)`，`fun nodes(): List<ScreenNode>`
  - `class ScreenMapBuilder { fun apply(runId: String, events: List<RunEvent>): Map<String, ScreenGraph> }` - Returns "app slug → Picture"; visit/ builds the screen and adds transfer edges (effect for classification, see design D1).

**effect Category** (`RunEvent.ActionTarget` two adjacent anchor points): before package name ≠after package name → LEFT_APP; after screen id≠before screen id → NAVIGATED; effective and the same screen → STATE_CHANGED; otherwise NONE.

- [ ] **3.1 Write failure test**: Give a synthetic `RunEvent.ActionTarget` sequence (two screens, one click to change the screen), and assert that the output graph: screen id determination, transfer edge action/target/effect/to correct, visits count correct; ** same batch events run twice → two `Map` are the same byte by byte after serialization** (deterministic, design D4).
- [ ] **3.2 Run test to confirm failure**.
- [ ] **3.3 实现 `apply`**：按事件顺序 visit before/after（`ScreenId.of(app, 首次骨架锚点签名)` 建屏，签名 = 稳定骨架文字排序拼接）；matched 时 status provisional→confirmed、anchors 计数 +1、levels 计票；转移边 key 去重计数。
- [ ] **3.4 Run the test to confirm it passed**.
- [ ] **3.5 提交**：`feat(screenmap): 从运行记录确定性重建屏图`

---

### Task 4: Relative navigation `ScreenGraph.path`

**Files:**
- Modify: `core/src/main/kotlin/com/wangzan101/mika/core/screen/map/ScreenMapBuilder.kt` (or `ScreenGraph.kt`)
- Test: `core/src/test/kotlin/com/wangzan101/mika/core/screen/map/ScreenGraphTest.kt`

**Interfaces:**
- Consumes: `ScreenGraph` (mission 3)
- Produces:
  - `fun ScreenGraph.path(from: String, to: String): List<Transition>?` —— BFS shortest path; return null if unreachable
  - `fun commonPrefix(a: List<Transition>, b: List<Transition>): Int` - Public prefix length (for playback to connect to the common part of the picture, design D6)

- [ ] **4.1 Write failure test**: If the path exists, the correct transfer sequence will be returned; if it is unreachable, null will be returned; when the two paths have a common prefix, `commonPrefix` will give the correct length.
- [ ] **4.2 Run test to confirm failure**.
- [ ] **4.3 Implementation**.
- [ ] **4.4 Run the test to confirm it passed**.
- [ ] **4.5 提交**：`feat(screenmap): 图上相对导航与公共前缀`

---

### Task 5: Map rendering `ScreenMapRender` (compact map text for the model)

**Files:**
- Create: `core/src/main/kotlin/com/wangzan101/mika/core/screen/map/ScreenMapRender.kt`
- Test: `core/src/test/kotlin/com/wangzan101/mika/core/screen/map/ScreenMapRenderTest.kt`

**Interfaces:**
- Consumes: `ScreenGraph`、`ScreenNode`
- Produces:
  - `fun renderPosition(graph: ScreenGraph, currentId: String?): String` - "You are now on the X screen" (or you cannot recognize the time and space)
  - `fun renderMap(graph: ScreenGraph, currentId: String?, maxScreens: Int = 12, maxChars: Int = 1200): String` - Screen list + transfer edge starting from the current screen ("Point X → to Y"); over-limit truncation (cannot squeeze out the element list, design D8)

- [ ] **5.1 Write failure test**: Render out "screen name + edge starting from the current screen"; exceed `maxScreens`/`maxChars` truncation; return an empty string or "no image" placeholder when the image is empty/unrecognizable.
- [ ] **5.2 Run test to confirm failure**.
- [ ] **5.3 Implementation**.
- [ ] **5.4 Run the test to confirm it passed**.
- [ ] **5.5 提交**：`feat(screenmap): 屏图渲染成给模型的紧凑地图`

---

### Task 6: Storage `ScreenMapStore` / `FileScreenMapStore` (core interface + app disk placement)

**Files:**
- Create: `core/src/main/kotlin/com/wangzan101/mika/core/screen/map/ScreenMapStore.kt` (interface)
- Create: `app/src/main/java/com/wangzan101/mika/knowledge/FileScreenMapStore.kt`
- Test: `app/src/test/java/com/wangzan101/mika/knowledge/FileScreenMapStoreTest.kt`

**Interfaces:**
- Consumes: `ScreenGraph`、`ScreenNodeCodec`
- Produces:
  - `interface ScreenMapStore { fun load(app: String): ScreenGraph?; fun save(app: String, graph: ScreenGraph); fun apps(): List<String> }`
  - `FileScreenMapStore(dir: File)` —— Drop `files/knowledge/apps/<app-slug>/screens.json`, atomic write + revision check (precedent `AppKnowledgeFiles`); read failure/corruption → `load` return null

- [ ] **6.1 Write failure test**: save→load round-trip; atomic write (write half of the old file without damaging the old file); revision conflict does not overwrite; damaged file → load return null without throwing (Review Focus #5).
- [ ] **6.2 Run test to confirm failure**.
- [ ] **6.3 Implementing the interface and placing it on the disk**.
- [ ] **6.4 Run the test to confirm it passed**.
- [ ] **6.5 提交**：`feat(screenmap): 屏图落盘（原子写+revision）`

---

### Task 7: Playback and pick up pictures (`Replayer` Recognize the screen + Retry if you land on the wrong screen + Return the copy)

**Files:**
- Modify: `core/src/main/kotlin/com/wangzan101/mika/core/learn/replay/Replayer.kt`
- Modify: `core/src/main/kotlin/com/wangzan101/mika/core/agent/RouteReplay.kt`
- Test: `core/src/test/kotlin/com/wangzan101/mika/core/learn/replay/ReplayerScreenMapTest.kt`

**Interfaces:**
- Consumes: `ScreenRecognizer.identify` (mission 2), `ScreenGraph`/`ScreenMapStore` (mission 3/6), existing `Replayer` (`core/learn/replay/Replayer.kt`)
- Produces: `Replayer` Use `identify` for each step to check the before screen (recognized screen == expected, or the anchor point is still hit); after the action `identify` recognize the screen drop, unexpected screen drop and try again (still incorrect Diverged); `RouteReplay` return the copy from "N Step failed" was changed to "fall on screen X + the way from this screen" (`ScreenMapRender.renderMap`).

- [ ] **7.1 Write a failed test**: Landed on the wrong screen → Try again → If still wrong, Diverged and `executed` are semantically correct (Review Focus #4); Correct → Completed; Return the copy containing "Falled on the screen X / You can go from here".
- [ ] **7.2 Run test to confirm failure**.
- [ ] **7.3 Implementation**: Access `identify` at every step of `Replayer.run` before/after verification; add an error screen and try again; `RouteReplay.run`'s Diverged branch spell `renderMap`.
- [ ] **7.4 Run the test to confirm it passed** (and run `:core:test` in full to confirm that the existing playback test has not been changed).
- [ ] **7.5 提交**：`feat(screenmap): 回放接图（认屏+落错重试+交还地图）`

---

### Task 8: Knowledge injection (given to the screen along with APP.md)

**Files:**
- Modify: `core/src/main/kotlin/com/wangzan101/mika/core/agent/AgentLoop.kt` (between `injectKnowledge` and `appendRuntimeState`)
- Modify: `core/src/main/kotlin/com/wangzan101/mika/core/agent/ContextBuilder.kt` (if injected here)
- Test: `core/src/test/kotlin/com/wangzan101/mika/core/agent/AgentLoopScreenMapTest.kt`

**Interfaces:**
- Consumes: `ScreenMapStore.load`、`ScreenRecognizer.identify`、`ScreenMapRender.renderPosition/renderMap`
- Produces: When entering a certain App (existing image), add a screen image (page structure) after `APP.md`; when the current screen is recognized, it will first give "Where are you", and then give "Screen List + How to get here".

- [ ] **8.1 Write failure test**: Given an existing image App and a recognizable snapshot, the assertion injection context contains APP.md text + screen image text; no injection occurs when the image is empty/failed to read, and the task continues as usual.
- [ ] **8.2 Run test to confirm failure**.
- [ ] **8.3 Implementation**: Add `renderPosition` to the existing `injectKnowledge` path (`APP.md` injection point) followed by `renderMap`; `runtimeState` with `renderPosition`.
- [ ] **8.4 Run the test to confirm it passed**.
- [ ] **8.5 提交**：`feat(screenmap): 进入 App 时随 APP.md 注入页面结构`

---

### Task 9: Final long picture (`RunLearning` Replay run record update picture)

**Files:**
- Modify: `core/src/main/kotlin/com/wangzan101/mika/core/agent/RunLearning` (or `app/.../task/RunLearning.kt` corresponding wiring)
- Modify: `app/src/main/java/com/wangzan101/mika/task/TaskRun.kt` (where `RunAftermath` is handed over, `events` is passed to the long picture)
- Test: `core/src/test/kotlin/com/wangzan101/mika/core/agent/RunLearningScreenMapTest.kt`

**Interfaces:**
- Consumes: `ScreenMapBuilder.apply` (mission 3), `ScreenMapStore.save` (mission 6), `RunAftermath.events`
- Produces: In the background stage of task ending, replay this `events` to get the screen/edge fragments seen during this run**, and merge them with the saved images** according to the screen id (same as id → anchors/visits/transitions count accumulation, status provisional→confirmed; new id → append)→ Drop to disk; failure only counts and does not affect the task (design D4).

- [ ] **9.1 Write failure test**: For a section of `events` that runs successfully, the App graph adds a new corresponding screen/transfer edge after the assertion ends; if `events` is empty or the graph fails to be written, it will not be thrown and the task ending will not be affected.
- [ ] **9.2 Run test to confirm failure**.
- [ ] **9.3 Implementation**: Call `ScreenMapBuilder.apply` + `ScreenMapStore.save` in `RunLearning.learn` (or the closing background coroutine), and wrap it in `guarded`.
- [ ] **9.4 Run the test to confirm it passed**.
- [ ] **9.5 提交**：`feat(screenmap): 任务收尾重放运行记录长图`

---

### Task 10: merge gate self-test (wrong-merge / wrong-owner reset to zero)

**Files:**
- Create: `core/src/main/kotlin/com/wangzan101/mika/core/screen/map/ScreenMapMergeGate.kt`
- Test: `core/src/test/kotlin/com/wangzan101/mika/core/screen/map/ScreenMapMergeGateTest.kt`

**Interfaces:**
- Consumes: `ScreenNode`, `ScreenRecognizer` (Task 2)
- Produces:
  - `fun wrongMerge(nodes: List<ScreenNode>, labeled: Map<String, String>): List<Pair<String, String>>` - Returns pairs "identified as the same screen but labeled with different names" (should be empty)
  - `fun wrongOwner(events: List<RunEvent>, graphs: Map<String, ScreenGraph>): List<String>` - Returns the entry for "Event error App" (should be empty)

- [ ] **10.1 Write failure test**: Construct two nodes with different names, but the anchor point overlap is high enough to be recognized as the same screen by `identify` → `wrongMerge` non-empty (blocked by access control); event return error App → `wrongOwner` non-empty; normal data → both are empty.
- [ ] **10.2 Run test to confirm failure**.
- [ ] **10.3 Implementation**.
- [ ] **10.4 Run the test to confirm it passed**.
- [ ] **10.5 提交**：`feat(screenmap): merge gate 自检`

---

## Finishing

- [ ] Full return: `./gradlew :core:test :app:testDebugUnitTest` (`:core:cliTest` if necessary) green.
- [ ] Real machine smokes (before release): Install a task with pictures and run it again, review and confirm that "enter App injection screen picture / playback walk picture / final long picture" three places take effect; proceed to `evidence/` for evidence collection.
- [ ] Chinese submission history has been divided according to tasks; three copies are available under `openspec/changes/feat-screen-map/` proposal/design/tasks.
