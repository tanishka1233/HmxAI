# Teach MAX Automatic summary Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** After the demonstration, the trajectory is automatically organized into skills: a direct method of folding manual mechanical steps such as desktop/icon/address bar into MAX, and the summary page directly displays the finished skills for users to accept.

**Architecture:** Added deterministic `TeachRoute.fold` in core (only the launcher step is collapsed, recognition fails fail-open), prompt words and `TeachDraft` receive the folded route and instruct the model to rewrite the browser/search mechanical action into direct; app layer `TeachApps` uses system intent to identify the desktop and default browser, `TeachRuntime.end()` Automatically trigger finishing, `TeachScreen` is changed to a stateless page group (introduction/demonstration/organizing/summarizing/learned), and the summary text is reused `SkillReadingView`.

**Tech Stack:** Kotlin, Jetpack Compose, JUnit4, Gradle(`:core` pure JVM,`:app` unit/androidTest).

**Spec:** `docs/design/specs/2026-11-22-teach-auto-summary-design.md`

## Global Constraints

- Android General: Only look at the system intent and package name. It is forbidden to hardcode any launcher/browser/App package name.
- The original text of the demonstration input will not be saved; the password field and sensitive hits will inherit the existing desensitization of `TeachTrace` and will not be released.
- All new/changed strings are synchronized to 12 language files (base en, zh, b+zh+Hant, ja, ko, ar ,fa,es,pt,ru,in,tr);`StringResourcesTest` Must be green.
- Develop in the worktree branch and do not touch main; the version number will not be changed unless it is released.
- Use `./gradlew :app:testDebugUnitTest` for single test (don’t bare `:app:test`, know OOM); use `./gradlew :core:test` for core.
- No new screenshots/screen recordings will be added; no robot execution and "post-task self-learning" pipelines will be used.

## Review Focus

1. When using a third-party launcher (Nova, Lawnchair or the desktop cannot be recognized: the route must be retained as is, and steps within App must not be deleted by mistake.
2. When the demonstration starts within App (there is no desktop step): the "start" step cannot be synthesized based on the package name, and the skill entry must still be written correctly App.
3. Switch midway App: Each switch is folded into a "switch to/return". Desktop clicks are not allowed to be written into skills, nor are they stacked repeatedly.
4. The draft has been saved but the session has not been saved (the process was killed during sorting): Press `learned_from=<traceId>` when restoring to reuse the existing pending draft without re-generating or losing tracks.
5. No model or finishing failed: Summary page gives structured native skills with clear instructions + retry/restart, never going back to the original list of steps.

---

### Task 1: Interactive prototype confirmation (design gate, non-code)

**Files:**
- Create: `/tmp/mika-teach-redesign.html` (local prototype, not stored in the library)

**Interfaces:**
- Consumes: The summary page content and copy of this spec.
- Produces: Verbal confirmation of the prototype by the user; do not enter the UI implementation of Task 5 before confirmation.

- [x] **Step 1: Make a five-state prototype**

Single page HTML, reuse the existing MAX visual token (one light/dark version, mobile phone width): introduction, demonstration, sorting, summary (including folding tips and five sections of text), learned. Click to switch between states.

- [x] **Step 2: Show it to the user and wait for confirmation**

Send the screenshot + local file path to the user; clearly ask "Are the information levels and operations on the summary page correct?" Start after confirmation Task 5;Task 2–4 can be started in parallel.

- [x] **Step 3: Record confirmation**

2026-11-22 Confirmed: Introduction/organizing/summarizing/learned to follow the prototype; retain the existing implementation (top prompt + existing control) in the demonstration, and do not redo the layout. The prototype remains in `/tmp/mika-teach-redesign.html` and is not stored in the library.

---

### Task 2: Route folding (deterministic)

**Files:**
- Create: `core/src/main/kotlin/com/wangzan101/mika/core/learn/teach/TeachRoute.kt`
- Test: `core/src/test/kotlin/com/wangzan101/mika/core/learn/teach/TeachRouteTest.kt`

**Interfaces:**
- Consumes: `TeachStep(id, atMs, packageName, window, kind, nodeName, viewId, insufficient, sensitiveOmitted, needsClarification, ...)`, `TeachKind`, existing `teachLine(step)`.
- Produces:
  - `data class RouteStep(val app: String?, val text: String, val kind: TeachKind?)` — `kind == null` represents the start/switching step of synthesis; `text` is used for prompt words and human reading.
  - `data class RouteApp(val packageName: String, val label: String, val browser: Boolean)`
  - `data class TeachRoute(val steps: List<RouteStep>, val apps: List<RouteApp>, val folded: List<String>)`
  - `object TeachRoute { fun fold(steps: List<TeachStep>, launcherPackages: Set<String>, browserPackages: Set<String>, label: (String) -> String): TeachRoute }`

- [ ] **Step 1: Write failed test**

```kotlin
@Test fun foldsLauncherStepsIntoOneDirectLaunch() {
    val steps = listOf(
        step(0, "com.android.launcher3", TeachKind.Window, title = "桌面"),
        step(1, "com.android.launcher3", TeachKind.Click, node = "小红书"),
        step(2, "com.xingin.xhs", TeachKind.Window, title = "首页"),
        step(3, "com.xingin.xhs", TeachKind.Click, node = "搜索"),
    )
    val route = TeachRoute.fold(steps, setOf("com.android.launcher3"), emptySet()) { it }
    assertEquals(2, route.steps.size)
    assertTrue(route.steps[0].text.startsWith("启动"))
    assertTrue(route.steps[1].text.contains("点了「搜索」"))
    assertEquals(2, route.folded.size)
    assertTrue(route.folded.any { it.contains("小红书") })
    assertEquals(listOf("com.xingin.xhs"), route.apps.map { it.packageName })
}

@Test fun appSwitchMidDemoBecomesOneSwitchStep() { /* A → launcher → B ⇒ "改用 B"; 连续桌面步骤只折叠一次 */ }

@Test fun unknownLauncherLeavesEveryStepUntouched() {
    // launcherPackages 为空:保留步骤数与 text 行一一对应,folded 为空
}

@Test fun demoStartedInsideAnAppDoesNotInventALaunchStep() { /* 首步即在 App 内 ⇒ 不合成启动步 */ }

@Test fun marksTheDefaultBrowserForThePrompt() { /* 步骤含浏览器包 ⇒ apps 里 browser=true */ }
```

- [ ] **Step 2: Failed to run test to confirm**

Run: `./gradlew :core:test --tests 'com.hmx.assistant.core.learn.teach.TeachRouteTest'`
Expected: FAIL,`TeachRoute` Undefined.

- [ ] **Step 3: Implementation `TeachRoute.fold`**

Rules: Traverse steps; package names in `launcherPackages` are directly discarded and recorded in `folded` (using the human language of `teachLine`, such as "the desktop clicked "Little Red Book""); when falling from the launcher to a non-launcher package, and it is different from the package of the previous retention step, insert a synthesis step before the retention step - the first time is "Start <label>", switch to "Reuse <label>", returning to the previous package is "returning to <label>"; `apps` removes duplicates in order of appearance, `browser` takes `browserPackages` to hit. `label` Provided by the caller (empty label fallback package name).

- [ ] **Step 4: Run the test to confirm it passed**

Run: Same as Step 2. [[[twenty three]]].

- [ ] **Step 5: Submit**

```bash
git add core/src/main/kotlin/com/wangzan101/mika/core/learn/teach/TeachRoute.kt core/src/test/kotlin/com/wangzan101/mika/core/learn/teach/TeachRouteTest.kt
git commit -m "feat(teach): fold launcher steps into direct app launches"
```

---

### Task 3: Use folding route for prompt words and drafts

**Files:**
- Modify: `core/src/main/kotlin/com/wangzan101/mika/core/learn/teach/Teach.kt:312-421`(`TeachDraft`)
- Modify: `core/src/main/resources/prompts/roles/teach_skill.md`
- Test: `core/src/test/kotlin/com/wangzan101/mika/core/learn/teach/TeachDraftTest.kt`

**Interfaces:**
- Consumes: Task 2 of `TeachRoute / RouteStep / RouteApp`.
- Produces:
  - `TeachDraft.request(session: TeachSession, route: TeachRoute): String`
  - `TeachDraft.assemble(session: TeachSession, route: TeachRoute, name: String): String`
  - `TeachDraft.draft(session: TeachSession, route: TeachRoute, model: ChatModel?, toolNames: Set<String>, scriptTool: String?, runnableScripts: Set<String>, nameTaken: (String) -> Boolean, nowMs: Long): PersonalSkill?`
  - The new `TeachSkill.PREFIX` usage remains unchanged.

- [ ] **Step 1: Write failed test**

```kotlin
@Test fun requestTellsTheModelToUseDirectLaunchesAndLinks() {
    val req = TeachDraft.request(session(), route())
    assertTrue(req.contains("启动 com.xingin.xhs"))
    assertTrue(req.contains("直接打开"))
    assertTrue(req.contains("不要写") && req.contains("桌面"))
}

@Test fun requestCarriesTheFoldedHumanSteps() {
    assertTrue(TeachDraft.request(session(), route()).contains("已按 MAX 的直达能力省掉"))
}

@Test fun localAssemblyNeverMentionsTheDesktop() {
    val md = TeachDraft.assemble(session(), route(), "xhs-search")
    assertFalse(md.contains("桌面"))
    assertTrue(md.contains("启动 com.xingin.xhs"))
}

@Test fun localAssemblyKeepsTheEvidenceCaveats() {
    val md = TeachDraft.assemble(session(), route(), "xhs-search")
    assertTrue(md.contains(TeachSkill.NOT_ABSENT))
    assertTrue(md.contains(TeachSkill.NOT_TRIAL_RUN))
    assertTrue(md.contains(TeachSkill.STOP_IF_UNMATCHED))
}
```

- [ ] **Step 2: Failed to run test to confirm**

Run: `./gradlew :core:test --tests 'com.hmx.assistant.core.learn.teach.TeachDraftTest'`
Expected: FAIL (Compilation error: signature mismatch).

- [ ] **Step 3: Change `request` to `assemble`**

- `request`: Output "target" "App: <label>(<pkg>) <browser? Yes>" "The direct ability to press MAX is omitted: <folded>" and route steps (synthetic steps use its text); delete the output of the original launcher step; retain "The entered text is not saved".
- `assemble`: The entry section is changed to "MAX Directly start <first app>"; the step is used as `route.steps`; the success criterion is still the package name/window of the last retained step; caveats is retained as it is; "desktop/icon" no longer appears at the beginning or end.
- `draft`: One more `route` parameter is passed to both.

- [ ] **Step 4: Rewrite the rule segment of prompt word `teach_skill.md`**

Add after the existing output format and five requirements (replacing the "not a step-by-step macro" one with a more specific one):

```
示范者的一些动作只是因为人在做,不算知识:
- 回桌面、找图标、点开 App → 写成「启动/打开 <App>」,不要写桌面和图标。
- 打开浏览器、点地址栏、输入、点搜索 → 写成「打开 <链接>」或「在 <站点> 搜索」;具体链接/关键词由请求提供,示范里没有保存。
- 点输入框、输入、提交 → 合成一步「输入 <内容> 并提交」。
保留真正决定结果的:入口、具体按钮、选项、判据、什么时候停。
同一屏的等待、重复滚动、无意义返回不写。
```

- [ ] **Step 5: Run the test to confirm it passed**

Run: Same as Step 2. [[[twenty three]]].

- [ ] **Step 6: Submit**

```bash
git add core/src/main/kotlin/com/wangzan101/mika/core/learn/teach/Teach.kt core/src/main/resources/prompts/roles/teach_skill.md core/src/test/kotlin/com/wangzan101/mika/core/learn/teach/TeachDraftTest.kt
git commit -m "feat(teach): summarize demonstrated routes with direct actions"
```

---

### Task 4: Automatic sorting and collection

**Files:**
- Create: `app/src/main/java/com/wangzan101/mika/teach/TeachApps.kt`
- Modify: `app/src/main/java/com/wangzan101/mika/teach/TeachRuntime.kt`
- Modify: `app/src/main/java/com/wangzan101/mika/teach/ui/TeachScreen.kt` (only the call point is changed to ensure it can be compiled; the layout is redone in Task 5)
- Create: `core/src/main/kotlin/com/wangzan101/mika/core/learn/teach/TeachPending.kt`
- Test: `core/src/test/kotlin/com/wangzan101/mika/core/learn/teach/TeachPendingTest.kt`

**Interfaces:**
- Consumes: Task 2/3;`PersonalSkills.drafts()[id]`、`approve(id)`、`reject(id)`;`ConfirmationNotifier.appLabel(context, pkg)`。
- Produces:
  - `object TeachApps { fun launchers(context: Context): Set<String>; fun defaultBrowsers(context: Context): Set<String>; fun label(context: Context, packageName: String): String }`
  - `object TeachPending { fun find(drafts: Map<String, PersonalSkill>, traceId: String): Pair<String, PersonalSkill>? }` (matches `learned_from == TeachSkill.PREFIX + traceId`)
  - `TeachUi(session, notice, hint, draft: PersonalSkill? = null, folded: List<String> = emptyList(), basic: Boolean = false, acceptedName: String? = null)`
  - `TeachSession(..., acceptedName: String? = null)`
  - `TeachRuntime.end()` Automatically organize; `TeachRuntime.accept()`; delete `generate()/annotate()/remove()`.

- [ ] **Step 1: Write `TeachPending` failed test**

```kotlin
@Test fun findsTheDraftAlreadyStoredForTheSameTrace() {
    val drafts = mapOf("d1" to skill(learnedFrom = "teach:t-1", name = "a"), "d2" to skill(learnedFrom = "teach:t-2", name = "b"))
    assertEquals("d1", TeachPending.find(drafts, "t-1")?.first)
}
@Test fun ignoresDraftsFromOtherTraces() { assertNull(TeachPending.find(mapOf("d1" to skill(learnedFrom = "teach:t-2")), "t-1")) }
```

Run: `./gradlew :core:test --tests '*TeachPendingTest'` → FAIL; implements → PASS.

- [ ] **Step 2: Implementation `TeachApps`**

`launchers`: `ACTION_MAIN + CATEGORY_HOME` of `queryIntentActivities(intent, 0)`, exception fallback to empty set. `defaultBrowsers`:`ACTION_VIEW` + `http://` of `queryIntentActivities(intent, MATCH_DEFAULT_ONLY)`; empty set method. `label` directly to `ConfirmationNotifier.appLabel`. All `internal`.

- [ ] **Step 3: Change `TeachRuntime`**

- `end()`: Set phase to `Drafting` immediately after `scope.launch { summarize(snapshot) }`, no longer just stop at Reviewing.
- `summarize` = The main body of the original `generate()`: reuse `TeachPending.find(skills.drafts(), snapshot.id)` first, otherwise `build(snapshot)`;`build` use `TeachRoute.fold(snapshot.steps, TeachApps.launchers(app), TeachApps.defaultBrowsers(app), { TeachApps.label(app, it) })`; after completion phase `Reviewing`, `draftId` drop, `_ui` bring `draft/folded/basic`(basic = Model not configured).
- `accept()`: Verification draft still → `skills.approve(draftId)` → `acceptedName` Write to session, phase `Saved`, save and publish; fail to `TeachNotice.DraftFailed`.
- `recover()`: `Drafting` Rearranged with "`Reviewing` and without draftId"; `Reviewing` retrieved and published from `drafts()` with draftId; draft not found → keep `Reviewing` + TeachNotice.DraftFailed.
- Remove `generate()/annotate()/remove()` and `TeachEdit` references to UI; `discard()` still rejects the draft and deletes the track.

- [ ] **Step 4: Change the call point of `TeachScreen` (temporary version)**

Remove the call and item-by-item editor of `generate()`/`annotate()`/`remove()`; `Drafting` displays "organizing", `Reviewing` directly displays `SkillReadingView` and an "Accept" button when there is a draft (the minimum available, Task 5 and then press the prototype to rearrange the layout and copy).

- [ ] **Step 5: Compile**

Run: `./gradlew :app:compileDebugKotlin`
Expected: BUILD SUCCESSFUL。

- [ ] **Step 6: Submit**

```bash
git add app/src/main/java/com/wangzan101/mika/teach/TeachApps.kt app/src/main/java/com/wangzan101/mika/teach/TeachRuntime.kt app/src/main/java/com/wangzan101/mika/teach/ui/TeachScreen.kt core/src/main/kotlin/com/wangzan101/mika/core/learn/teach/TeachPending.kt core/src/test/kotlin/com/wangzan101/mika/core/learn/teach/TeachPendingTest.kt
git commit -m "feat(teach): summarize automatically after demonstration"
```

---

### Task 5: Page revision and copywriting

**Files:**
- Rewrite: `app/src/main/java/com/wangzan101/mika/teach/ui/TeachScreen.kt`
- Modify: `app/src/main/res/values*/strings_teach.xml`(12 files)
- Test: `app/src/androidTest/java/com/wangzan101/mika/ui/TeachScreenTest.kt`(New)

**Interfaces:**
- Consumes: Task 4 of `TeachUi`, `TeachRuntime.accept/discard/resume/end/pause`; `SkillReadingView(markdown)`, `skillPreviewBody(markdown)`, `FrontMatter.parse`.
- Produces(stateless, testable):
  - `internal data class TeachSummaryView(val display: String, val description: String, val body: String, val folded: List<String>, val basic: Boolean)`
  - `internal fun TeachSummaryPage(view, onAccept, onRedo, onDiscard)`
  - `internal fun TeachIntroPage(goal, hint, notice, onGoal, onStart)`
  - `internal fun TeachDonePage(name, description, onBackToChat, onTeachAgain)`
  - `TeachScreen` only does state distribution and runtime calls.

- [ ] **Step 1: Write UI failed test**

```kotlin
@Test fun summaryShowsTheSkillSectionsAndFoldedNote() {
    compose.setContent { MaxTheme { TeachSummaryPage(fixture(), {}, {}, {}) } }
    compose.onNodeWithText("入口").assertIsDisplayed()
    compose.onNodeWithText("怎样算办成").assertIsDisplayed()
    compose.onNodeWithText("已自动省掉 2 个只用手的步骤").assertIsDisplayed()
    compose.onNodeWithTag("teach-accept").assertHasClickAction()
}
@Test fun summaryWithoutFoldedStepsHidesTheNote() { /* folded = emptyList ⇒ 节点不存在 */ }
@Test fun summaryWithoutModelExplainsTheLocalSummary() { /* basic = true ⇒ 本机整理说明出现 */ }
@Test fun acceptButtonCallsBack() { /* 点 teach-accept ⇒ 回调 1 次 */ }
@Test fun introStartCallsBack() { /* 点 teach-start ⇒ 回调 */ }
@Test fun donePageOffersChatAndTeachAgain() { /* 两个按钮都显示 */ }
```

Run: `./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.hmx.assistant.ui.TeachScreenTest`
Expected: FAIL(TeachSummaryPage is undefined).

- [ ] **Step 2: Writing copy (zh benchmark)**

Add/Replace(`strings_teach.xml`):
- `teach_intro_body`"You do it completely first, I will watch from the side. After you finish it, it will be automatically sorted into skills and you can use them directly next time."
- `teach_disclosure_short`"Only watch the operations on this phone; passwords, verification codes, and payment contents are not recorded. Detailed description"
- `teach_summarizing`"Organizing into skills..."
- `teach_summary_head`"Organize according to MAX's own practice, not replay your operations."
- `teach_folded_n`"%1$d hand-only steps automatically eliminated"
- `teach_basic_note`"I didn't connect the model this time. I organized it according to the local rules. After the model is assembled, I can understand it in more detail."
- `teach_accept`"Accept this skill"
- `teach_redo`"Demonstrate again"
- `teach_retry`"Take it again"
- `teach_accepted_title`"Learned"
- `teach_accepted_body` "『%1$s』 is already available. Next time I talk about something similar, I will think of it first."
- `teach_back_chat`「Return to conversation」
- `teach_teach_again`「Teach me one more thing」
- `teach_no_steps_again`"I didn't see the operation this time, try again?"
- Delete `teach_review`, `teach_generate`, `teach_correct`, `teach_clarify`, `teach_remove`, `teach_insufficient_note`, `teach_draft_ready`, `teach_open_drafts` that are no longer used.

The remaining 11 languages ​​are translated with the same semantics; Arabic pays attention to the plural form and all `%1$s/%1$d` placeholders remain consistent.

- [ ] **Step 3: Rewrite `TeachScreen.kt`**

- 介绍:顶部栏 + 小卡说明 + 目标输入(App 现有输入样式)+ `开始示范`;开始后 `moveTaskToBack` 保持现状。
- Demonstration in progress and interrupted: Keep the existing `Live`/`Interrupted` layout and buttons (it has been confirmed not to be redone), and no step list will be displayed.
- Organizing: Description text + Cancel, no step list will be displayed.
- Summary: TeachSummaryPage(view, onAccept, onRedo, onDiscard); `display/description` is taken from `FrontMatter.parse(draft.markdown)`, and the text uses `skillPreviewBody`.
- Learned: TeachDonePage(name, description, onBackToChat, onTeachAgain); use `onBack` to reply.
- Demonstrate again: `runtime.discard()`, and then introduce the target `prefill` back.
- `testTag`:`teach-form/teach-goal/teach-start/teach-summary/teach-folded/teach-accept/teach-redo/teach-discard/teach-done`。

- [ ] **Step 4: Run the test with i18n**

Run: `./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.hmx.assistant.ui.TeachScreenTest` → PASS。
Run: `./gradlew :app:testDebugUnitTest` → PASS (including `StringResourcesTest`).

- [ ] **Step 5: Submit**

```bash
git add app/src/main/java/com/wangzan101/mika/teach/ui/TeachScreen.kt app/src/main/res/values*/strings_teach.xml app/src/androidTest/java/com/wangzan101/mika/ui/TeachScreenTest.kt
git commit -m "feat(teach): show an auto-written skill instead of raw steps"
```

---

### Task 6: Real machine end-to-end and regression

**Files:** No code changes (unless bug is found).

**Interfaces:**
- Consumes: All products of the first five tasks.
- Produces: Equipment verification conclusion; the discovered bug returns to the corresponding task for repair.

- [x] **Step 1: Install and run the real machine demonstration**

`./gradlew :app:installDebug`; Start by teaching MAX on A94VUT2C28001694 and demonstrate "Open Little Red Book → Search for decoration → Open the first item → Collection → Finished". Screenshot confirmation: The first step in summary is "Start Little Red Book", which does not include "Desktop/Icon"; the number of folding prompts is reasonable; the five sections of the main text are complete.

- [x] **Step 2: Acceptance and Availability**

Click "Accept this skill" → Learned page; go to Settings › Memory › Skills and confirm that it exists in trial status; return to the dialogue and say "Search again using the skill you just learned" to confirm that the skill can be retrieved/read.

- [ ] **Step 3: Web page example (this machine is limited and cannot be completed on a real machine)**

Demonstrate web page operation again (default browser search), confirm that the summary is written as "Open/Search", without the address bar step; if the model has not been rewritten, record prompt evidence and revise Task 3.

Actual measurement on this machine: Edge/WebView Clicks on the page do not generate TYPE_VIEW_CLICKED. When only demonstrating the browser, all collected are Window steps. There is no real operation after folding, and the page reports "no steps left" (the single test of adding window-only locks this behavior). Browser rewriting rules are currently only covered by `TeachDraftTest`; wait until the collection layer can receive the WebView event before completing this rule.

- [x] **Step 4: Failure and recovery**

- Step 0: End immediately after starting → "No operation seen" is displayed, you can try again.
- Killed during sorting: During sorting, press Return/Kill MAX, re-enter MAX → Automatically continue sorting or display retry, the track will not be lost.
- No model: Temporarily cut to a data without configured model? If the cost is high, directly use Task 3's local unit testing + code review instead, and only see the model path on the real machine.

- [x] **Step 5: Return**

Run: `./gradlew :core:test :app:testDebugUnitTest` → PASS。
Run: `./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.hmx.assistant.ui.TeachScreenTest,com.hmx.assistant.chat.ui.ChatAttachmentsTest` → PASS。
Run: `./gradlew :app:compileDebugKotlin :app:compileDebugAndroidTestKotlin` → PASS。
Not doing the full amount connectedAndroidTest.

- [x] **Step 6: Submit (minor revisions if needed)**

```bash
git add -A
git commit -m "fix(teach): device-test follow-ups"
```
