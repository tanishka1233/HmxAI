# Set homepage information to be simplified Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Implement the confirmed settings homepage prototype as a single-line entry, while retaining all dynamic status and exception handling information.

**Architecture:** Only modify the parameters of the homepage `ListRow` call point and success status card, and do not change the shared components. Second-level and third-level pages continue to use their respective subtitles as they are.

**Tech Stack:** Kotlin、Jetpack Compose、Android Compose UI instrumentation tests。

**Spec:** `docs/design/specs/2026-11-22-settings-home-clarity-design.md`

## Global Constraints

- Only the homepage is changed and other pages are not processed.
- Preserve functionality, classification, navigation, dynamic values, and exception status descriptions.
- Do not delete string resources still used by other pages.
- Do not commit code unless the user requests otherwise.

## Review Focus

- Success status cards should be concise, but exception statuses still have problem details and fix actions; overridden by existing `statusCardTurnsIntoFixPrompt`.
- Static subtitles cannot remain when all optional entrances appear at the same time; this will be covered by the new test in this task.
- Dynamic values ​​such as models, phone actions, notifications, versions, capsules, and archives cannot disappear; they are covered by existing state tests and new assertions.
- Home page click and switch behavior cannot be affected by visual deletions; overridden by existing `homeRowsOpenTheirPages`.
- The description of the task run and other subpages cannot be changed; the file and call site are qualified by the final diff and the entire `SettingsScreenTest` is run.

---

### Task 1: Simplified static subtitle on home page

**Files:**
- Modify: `app/src/main/java/com/wangzan101/mika/settings/ui/SettingsScreen.kt:477-580,714-727`
- Test: `app/src/androidTest/java/com/wangzan101/mika/settings/ui/SettingsScreenTest.kt`

**Interfaces:**
- Consumes: Existing `SettingsContent`, `StatusSummary`, `ListRow`, `StateCard` interfaces.
- Produces: Does not add or change any interface; only reduces the optional subtitles passed in from the home page.

- [ ] **Step 1: Write failed test**

新增 `homeOmitsStaticEntrySubtitles`，用全部可选回调、`onPersonalStart`、`autoArchiveDays = 7` 渲染首页。断言以下文字均不存在：成功状态详情、模型目录、通话方式、微信说明、主动能力说明、任务运行目录、胶囊说明、人格说明、通知说明、个人助手复述、记忆目录、备份说明、归档说明、常用任务说明、应用访问说明、短信默认状态、高级目录。同时断言 `DeepSeek`、`可用`、`正常`、`7 天` 和版本值仍存在。

- [ ] **Step 2: Run the test and confirm failure**

Run:

```bash
ANDROID_SERIAL=A94VUT2C28001694 ./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.hmx.assistant.settings.ui.SettingsScreenTest
```

Expected: The new test failed because the static subtitle is still displayed on the home page.

- [ ] **Step 3: Streamline the homepage**

Omit model in `SettingsContent`, AI Static subtitle for making and receiving calls, WeChat, active ability, task running, suspension capsule, personality, notification, opening personal assistant at startup, memory and skills, backup and data, automatic archiving of conversations, common tasks, application access, SMS verification code login, and advanced entrance. The `first`, callback, switch, and trailing parameters are preserved. When the successful branch of `StatusSummary` calls `StateCard`, `settings_all_ready_detail` is no longer passed, and the abnormal branch remains unchanged.

- [ ] **Step 4: Run the target test and confirm it passes**

Run:

```bash
ANDROID_SERIAL=A94VUT2C28001694 ./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.hmx.assistant.settings.ui.SettingsScreenTest
```

Expected: `SettingsScreenTest` All passed, including new streamlined test, original navigation test and abnormal state test.

- [ ] **Step 5: Check the change range**

Run: `git diff --check` and `git diff --stat`, confirm that there are no blank errors, the product code only changes `SettingsScreen.kt`, the test only changes `SettingsScreenTest.kt`, and there are no changes to the second and third level pages. Not submitted.
