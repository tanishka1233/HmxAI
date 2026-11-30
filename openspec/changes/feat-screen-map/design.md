# Design: Screen diagram (screen map) - each App a clickable page structure diagram, along with APP.md to the model

## Context

Current link (explore conclusion):

```
任务开始 → RouteMatcher 找路线（模板字面相似 + 一次模型/决策调用选 + 抽槽）
  └─ Replayer 不调模型逐步回放：每步读屏 → 比「包名 + 前屏锚点(最多3段稳定文字) + 元素选择器唯一命中」
       → ActionExecutor 执行 → 比「动作后变化 / 后屏锚点」；对不上 Diverged(i) 交还模型
任务收尾 → RunLearning：起草技能 / 提取记忆 / 起草 App 知识（试用/转正/归档）
运行记录 → RunEvent.ActionTarget{step, tool, argsJson, target(Selector), before/after(Anchors), effective, ...}
锚点 → RouteAnchors.texts(snapshot)：包名 + 稳定文字（去数字、去列表内容、去输入框、去用户打的字，取前 3）
知识 → knowledge/apps/<x>/APP.md（文字说明）+ L2 注入（进入 App 时给模型）
```

Already halfway there (playback + anchor point + self-learning + screen element model + knowledge injection). What is missing is a clickable screen image per App: screen entities, cross-task survival, relative navigation, identity confidence, and giving it to the model as a "page structure" with APP.md.

## Core cognition (determining identity caliber and storage)

1. **The page structure is fixed, what changes is the content text**: The identity of the screen = fixed skeleton (title bar, labels, buttons, navigation), not the content (list entries, input, user typed words). Each screen in the picture is a **structure page**, and changes in the content will not affect it.
2. **The picture is for the model**: The screen picture is the "page structure" of App, which is injected together with `APP.md`; `APP.md` is the text explanation (what App is, pitfalls, and techniques), and the screen picture is the page structure (which pages are there, where to click). A complementary pair.
3. **Each App is an independent picture**, which grows out of self-learning and becomes more complete the more you use it.

## Goals / Non-Goals

**Goals：**

- Each App clickable screen image: node = structure page (name + anchor point + level + transfer edge), edge = click navigation (click X → go to B screen on A screen, remember "which element you click + which screen you go to + how many times you go through").
- Graphs are deterministically reconstructed from running records; screen recognition zero model calls; names/levels are cached once by model markers; levels are based on votes.
- The picture is injected into the model with APP.md: after recognizing which screen you are on, give "where are you + the way from this screen + this App screen list and how to get there."
- Playback connection: zero model call with known complete path; retry every step to identify the screen and land on the wrong screen; if not handed in, return "falling on the screen X + where can I go from here".
- Relative navigation: current screen → target screen Find the path in the picture, cut the common prefix, and segment the target that has not been completely traversed.
- Misidentification (Mismerge / Misattribution) must be 0.

**Non-Goals：**

- Do not pre-crawl App for offline crawlers (do not click through App in advance, use it as you go).
- No device layer/home screen image (Android launches direct by package name, not required).
- It does not replace the existing curated knowledge (APP.md) and route system - the screen map is the "page structure" layer, complementary to the APP.md (description), and the route will continue to be available.

**Anti-target (failed if done):**

- Misrecognition/Return App: Recognizing a mistake is worse than not recognizing it - acknowledging a mistake points the model to the wrong place, while acknowledging it just doesn't help.
- Identity determination relies on model labeling on a screen-by-screen basis, which leads to out-of-control costs: zero model calls for screen recognition; name/level labeling is cached once and is not marked on a screen-by-screen basis.
- The screen image stores the words typed by the user / stores the content / stores the coordinates as the identity: only the fixed skeleton + semantic target are stored.

## Decisions

### D1: screen entity and image

Screen node (per App, a structure page):

```
Screen {
  id           // hash(app + 首次锚点签名)，确定性，可整体重建逐字节相同
  app          // 包名 slug
  name         // 语义名（模型标一次缓存；默认可从锚点取一个占位名）
  anchors      // 稳定骨架文字集合（跨访问合并）+ 每个的落地计数
  levels       // home/top/inner → 票数（多数决，平票 None）
  transitions  // (动作, 语义目标, 效果, 到哪屏) → count + off_track
  visits, status // provisional | confirmed
}
```

Transfer edge effect ∈ { navigated, state_changed, none, left_app, unknown }: There is a change after the action but the screen is not changed = state_changed, the screen is changed = navigated, jump to another App = left_app.

### D2: Screen recognition (identity) - fixed skeleton + rarity, zero model call

对当前 `ScreenSnapshot` 抽**稳定骨架文字集合 S**（复用 `RouteAnchors.texts`：去数字、去列表/可滚动内容、去输入框、去用户打的字，只留标题栏/标签/按钮），与已存屏比对，按 `(重合数, 覆盖率, 稀有度)` 排序取最像的，置信度低于阈值返回 None。

- Coverage = |S ∩ anchors| / |anchors|; Rarity = Σ 1 / max (1, how many screens has this text appeared on) - "OK/Return" is everywhere, almost not evidence.
- Pure program, no model adjustment; if it is below the threshold, it means "don't know" and no guessing.
- The skeleton caliber is the core of D: the content will change, but the skeleton will not change, so only the skeleton will be recognized for screen recognition and mapping.

### D3: Semantic name/level - not included in this version (decided)

The screen identity relies on the skeleton anchor **self-description** (the "About this machine" anchor is the name of the screen), and there is no need for the visual model to label the screen with a semantic name. `ScreenNode.name` / `ScreenNode.levels` The field is reserved and this version is left blank for future marking if needed. Level (home/top/inner) is the same as this version does not vote.

### D4: Mapping - replay running records, deterministic, real-time read-only

- At the end (`RunLearning` the same background stage), replay the `RunEvent` stream of this run: `ActionTarget` of before/after each visit / build screen and add transfer edges. The same logic on the real-time side runs in the memory (without writing to the disk), and is placed on the disk at the end - both sides reach the same conclusion based on "only one copy of the replay logic".
- 屏 id 用 `hash(app + 首次锚点签名)`，重放顺序固定 → 整体重建逐字节相同（可验证、可整体 `rebuild` 重来）。
- The mapping raw material is the skeleton anchor point of `ActionTarget.before/after`; if the rarity requires "a complete skeleton text set per screen", expand the run record capture (add fields compatible with the existing record format).

### D5: playback connection

- Play back each step: Read the screen → `identify(snapshot)` to recognize the current screen and check it with the `before` anchor point of the step of the route (recognized screen == expected screen, or the anchor point is still hit); after performing the action, `identify` recognizes the dropped screen, and tries again if the screen falls unexpectedly (if still incorrect, Diverged).
- Return the copywriting when it doesn't match. Upgrade: From "Step N doesn't match" to "Falls on screen X (or cannot recognize it). Starting from this screen, these roads can be walked in the picture / these target screens can be reached."

### D6: Relative navigation

Given the current screen `a` and the target screen `b` (from the route target, or the target screen designated by the task), find the shortest path to `a→b` in the graph:

- If two routes have a common prefix, cut off the common part (continue from the current screen) - there is no need to start over from the beginning when changing routes.
- This is the core of "Getting Smarter": the route is a notation for the complete path, and the picture is the intermediate state that can be assembled.

### D7: merge gate / Confidence

Two levels that must be 0 (as `screen-map` self-checks/tests, not operational metrics):

- **wrong-merge**: Two screens marked with different semantic names are regarded as the same screen.
- **wrong-owner**: The event is returned to App (returning to system / unknown is allowed, but will not be remembered).

Screen recognition that is lower than the confidence level returns None, which is also the runtime manifestation of this level.

### D8: Storage and injection - with APP.md to the model

- **Storage**: Each App structure file is placed together with `APP.md` (`knowledge/apps/<x>/`). The graph is machine-generated and writable (stored separately from the read-only curated `APP.md`, see below).
- **Injection**: When the model enters this App (now the step where `APP.md` is injected), **inject together**:
  - `APP.md` ——Text explanation (what it is, pitfalls, techniques).
  - Screen map - the page structure (which pages are there, where to click), rendered into a compact "map" text field, and truncated if it is too long (the element list cannot be squeezed out).
- **Write**: Atomic write + revision verification (following the `AppKnowledgeFiles` / `FileRouteStore` precedent); read and write failure equals "no screen image", the task remains as usual - all failures are only counted and do not affect the task.
- Specific placement: curated in `resources/knowledge/apps/<x>/` (read-only), the screen image grown by self-learning is written in the writable area `files/knowledge/apps/<x>/` (same level as `files/knowledge/app-drafts/` of AppKnowledgeFiles, and the two are merged during injection.

### D9: Page update and "multiple structures on one page"

**The page will change (update/iteration) - not relying on version number, relying on "safe fallback + self-healing if unrecognized": **

- Play back each step of screen recognition + unique hit of element selector + screen landing verification: there is no mistake in clicking the old route on the new page, only "cannot go → return the model"; continuous miss deactivation of the route, LRU elimination (the current situation exists).
- Screen recognition does not match → Return to "I don't know" and fall back to normal screen touching; the new structure will be relearned as a new screen in subsequent normal tasks (self-healing).
- Screen identity vote counting method (anchor landing count, hierarchical vote count): old evidence is naturally pushed out by new evidence, and there is no explicit "version/expiration" field.
- When necessary, rebuild the entire window from the "last N run" window (deterministically), and old screens that have not appeared for a long time will be naturally eliminated.

**Two structures on one page - three levels of processing according to the degree of difference:**

1. What changes is the content (the empty list vs has content): the skeleton is the same, only the skeleton is recognized and is not affected.
2. What changes is the structure but shares the skeleton (with/without banner, login state, folding and unfolding, AB variants): coverage threshold < 1.0 tolerates missing parts; anchor point = union + count, stable parts have high weight, and occasional parts are downgraded by rarity → recognized as the same screen.
3. The structure is really disjoint (the skeletons are different, such as the two sets of navigation before and after logging in): split into two screens (it is better to separate them than to close them). On the picture, "This page has A/B two looks", whichever one you recognize is used.

**Why it is better to separate than to merge them together**: If you split too many, they are just redundant nodes (harmless, and will be converged according to the anchor point count later); if you merge them wrongly = two different pages are treated as one, and the navigation is wrong (dangerous). merge gate (wrong-merge must be 0) only blocks the "wrong" direction, and there is no threshold for the direction of splitting.

### D10: Decision-making left to builder (can be self-determined and does not affect the direction)

- The specific format of the screen structure file (JSON, serialized into compact text when injected) and file name.
- The "anchor signature" method of screen id (splicing hash of the first few paragraphs / complete skeleton set hash).
- The initial value of the confidence threshold for screen recognition and the weight of "Coincidence/Coverage/Rarity" (give the default value first and adjust it on the real machine).
- The truncation/folding strategy of the screen image during injection (the complete skeleton vs is only given to the currently reachable screens).
