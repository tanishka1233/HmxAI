# WeChat result push + native task unlocking opt-in Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add the tool "The model can send results to the owner's WeChat when the intention is clear" to the Ui task; set the "Run local task when lock screen" switch is turned off by default, and open the localEnabled to unlock the authorization chain.

**Architecture:** F1 Walk ability plug-in mode: core New WechatOwnerCapability (port interface + intent gate + tool definition), app side AndroidWechatOwnerPort implementation (snapshot/recheck/Outbox idempotent), TaskRun injection by source + intent gate. F2 Reuse the TaskRelock/ guard system that has been integrated today, and only supplement the localEnabled configuration chain (DeviceAccess→DeviceAccessSettings→TaskUnlockPolicy→settings UI).

**Tech Stack:** Kotlin,coroutines,Jetpack Compose, existing Outbox/WechatStore/TaskRelock base.

**Spec:** `docs/design/specs/2026-11-21-wechat-owner-push-local-unlock-design.md`
**Research manuscript (interface and guardrail details):** In-session research notes (not included in the database); all required interfaces and guardrails have been copied above Spec, subject to Spec

## Global Constraints

- Generic AOSP, no brand exception; no external project names appear in code/comments/documentation.
- The visible strings for each new user must be complete in 11 language directories: values, values-zh, values-b+zh+Hant, values-ar/es/fa/in/ja/ko/pt/ru/tr.
- The tool description is `core/src/main/resources/prompts/tools/`; the gold sample regeneration command must contain two filters at the same time: `./gradlew :core:test --tests '*PromptSurface*' --tests '*PromptLayoutTest*' -PupdateSnapshots` (sizes.txt is owned by PromptLayoutTest.
- Return command: `./gradlew :core:test :app:testDebugUnitTest` (no nudity `:app:test`,OOM).
- To reuse the existing TaskRelock/ guard/recovery chain, you must not move another lockback implementation.
- ToolLabels New label must go through ToolLabelsTest for full coverage; new Risk.Write tools must go through ToolRiskTest whitelist.

## Review Focus

1. Clear intention in English ("send the result to my WeChat") must hit the gate, negative sentence ("Don't send me WeChat"/"don't send to my wechat") must miss - fork version only has Chinese mode, this plan will fix it (Task 1 test).
2. The same text sent for the second time within the same run must not be re-delivered and the old state will be returned (Task 2 sender test).
3. If the WeChat channel is changed/disabled during operation, unavailable must be returned when sending and not sent once (Task 2 sender test).
4. The user turns off the machine during wake-up and must stop before entering credentials (Task 3 DeviceAccess test).
5. Turning on the local switch must not drive the remote switch, and vice versa (Task 3 Set up persistence test).

---

### Task 1: F1 core——WechatOwnerCapability and intention gate

**Files:**
- Create: `core/src/main/kotlin/com/wangzan101/mika/core/cap/wechat/WechatOwnerCapability.kt`
- Create: `core/src/main/resources/prompts/tools/wechat_send_owner.md`
- Modify: `core/src/main/kotlin/com/wangzan101/mika/core/tool/AgentTool.kt`(Verb enumeration)
- Test: `core/src/test/kotlin/com/wangzan101/mika/core/cap/wechat/WechatOwnerRequestTest.kt`
- Test: `core/src/test/kotlin/com/wangzan101/mika/core/cap/wechat/WechatOwnerToolTest.kt`

**Interfaces:**
- Produces (Subsequent task dependency, signature crucifixion):
  - `interface WechatOwnerPort { suspend fun send(text: String): WechatOwnerResult }`
  - `data class WechatOwnerResult(val status: Status, val message: String? = null) { enum class Status { Delivered, Uncertain, Failed, Unavailable } }`
  - `fun explicitWechatOwnerRequest(goal: String): Boolean`
  - `class WechatOwnerCapability(private val port: WechatOwnerPort?) : CapabilityProvider`(id does not provide tools when `"wechat_owner"` is used as `"wechat_owner"`;port is null, and sections is also empty)
  - Tool name `wechat_send_owner`, parameters `text` (1–4000 words), Risk.Write, offScreen, logged
  - `Verb.WechatSendOwner`(AgentTool.kt Add one to the enumeration, and place them adjacent to each other alphabetically)

- [ ] **Step 1: Write failed test WechatOwnerRequestTest**

Assertion (Chinese and English models + negative exclusion + long sentences not truncated):
- `explicitWechatOwnerRequest("把今天的新闻摘要发到我的微信")` == true
- `explicitWechatOwnerRequest("查一下快递进度,结果发我微信")` == true
- `explicitWechatOwnerRequest("summarize my emails and send the result to my WeChat")` == true
- `explicitWechatOwnerRequest("把结果发到我的微信,顺便订个闹钟明早八点提醒我带上伞出门")` == true(长句超过 18 字窗口仍命中)
- `explicitWechatOwnerRequest("不要把结果推送到我的微信")` == false
- `explicitWechatOwnerRequest("don't send anything to my wechat")` == false
- `explicitWechatOwnerRequest("帮我看看微信里有什么新消息")` == false(读微信 ≠ 发到微信)
- `explicitWechatOwnerRequest("今天天气怎么样")` == false

- [ ] **Step 2: Run `./gradlew :core:test --tests '*WechatOwnerRequest*' -q` to confirm that all compilations failed (class does not exist)**

- [ ] **Step 3: Implementation WechatOwnerCapability.kt**

Three parts, all self-written annotations:
1. `WechatOwnerPort` / `WechatOwnerResult` (see Interfaces for signature).
2. `explicitWechatOwnerRequest(goal)`: Chinese mode (send verb group × "My WeChat/My WeChat") + English mode (send/deliver × my wechat), each with negative prefix exclusion (no/different/no need/don't/do not/never); **Do not do word distance window** (modify fork The defect of missing long sentences). The implementation uses two groups of Regex, and the mode table is file-level private val to facilitate future language expansion.
3. `WechatOwnerCapability`:sections Give a self-written code of conduct when port is non-empty and the tool is provided (only used once when explicitly requested by the user; only the final result and uncertainty are sent; the interface accepts ≠ read; failure/uncertainty is reported truthfully and will never be automatically resent; no WeChat App or browser is allowed to be used as a substitute. execute adjust port.send, press status to map ok true/false,message direct transmission.

- [ ] **Step 4: Write tool description `prompts/tools/wechat_send_owner.md`**

2–3 lines of English (same style as the existing tool description): Send the final result to the owner’s bound WeChat private chat; only use it once when the user explicitly requests it; do not send the same text repeatedly; delivered does not mean that it has been read, and if it fails, tell the truth.

- [ ] **Step 5: AgentTool.kt to Verb add `WechatSendOwner`; write WechatOwnerToolTest and run green**

When WechatOwnerToolTest:port is null, tools() is empty; when port is implemented as false, tools() contains wechat_send_owner and Risk.Write; text is rejected if it exceeds 4000 words; port returns Unavailable when the result is isError And the news is true.
Run: `./gradlew :core:test --tests '*WechatOwner*' -q` All green.

- [ ] **Step 6: Commit**

`feat(wechat): 机主结果推送能力与显式意图闸门(core)`

### Task 2: F1 app - sender, binding query, TOCTOU review, assembly

**Files:**
- Create: `app/src/main/java/com/wangzan101/mika/wechat/WechatOwnerSender.kt`
- Modify: `app/src/main/java/com/wangzan101/mika/wechat/WechatStore.kt` (add boundOwnerPeer to the end)
- Modify: `app/src/main/java/com/wangzan101/mika/wechat/WechatChannel.kt` (please add accepts before sending the text path for review)
- Modify: `core/src/main/kotlin/com/wangzan101/mika/core/assembly/TaskTools.kt`(toolDispatcher plus wechatOwner parameters + provider registration)
- Modify: `app/src/main/java/com/wangzan101/mika/task/TaskRun.kt` (gated injection at tool assembly)
- Modify: `app/src/main/java/com/wangzan101/mika/chat/ui/ChatViewModel.kt`(ToolLabels +1 line)
- Modify: `app/src/main/res/values*/strings_tools.xml`(11 directories, +1 entry each)
- Test: `app/src/test/java/com/wangzan101/mika/wechat/WechatOwnerSenderTest.kt`
- Modify: `app/src/test/java/com/wangzan101/mika/wechat/WechatStoreTest.kt`(+1), ToolRiskTest whitelist

**Interfaces:**
- Consumes: Task 1 of `WechatOwnerPort`/`WechatOwnerResult`/`explicitWechatOwnerRequest`/`WechatOwnerCapability`.
- Produces: `fun WechatStore.boundOwnerPeer(): WechatPeer?` (Four conditions: enabled + account + host contextToken non-empty + existing thread; if not satisfied, return null).

- [ ] **Step 1: Write failed test WechatOwnerSenderTest**

Use false store/ false channel (the current test of the project is the same fake, refer to the writing method of WechatStoreTest):
- Normal path: The host is bound when the snapshot is taken and is still there when sending → status Delivered, Outbox Delivery id is in the form of `owner-send:<runKey>:` prefix.
- Invalid binding: Change the bound account after the snapshot → send returns Unavailable, channel has not been called once (use count fake to assert 0 times).
- Idempotent: Same as runKey, the same text is called twice send → the second time returns the state of the first time, channel is only called once.
- uncertain No resending: The first delivery result is Uncertain, and then the same text → is still Uncertain, channel is still 1 time.

- [ ] **Step 2: Run `./gradlew :app:testDebugUnitTest --tests '*WechatOwnerSender*' -q` to confirm compilation failure**

- [ ] **Step 3: Implementation**

- `WechatStore.boundOwnerPeer()`(~10 lines, see Interfaces for semantics).
- `WechatOwnerSender.kt`:`class AndroidWechatOwnerPort(app: MaxApp, private val runKey: String) : WechatOwnerPort` - Snapshot during construction expectedAccount+expectedPeer; Reread when send store Compare (does not match → Unavailable, do not send); Delivery id `owner-send:<runKey>:<sha256(threadId+text).take(16)>`; Via outbox.deliver Idempotent; Delivered/Uncertain/Failed Mapping by delivery results.
- `WechatChannel.kt`:文本发送路径在真正调 API 前的 IO 块内补 `if (!store.accepts(peer, account)) return <失败>`(图片路径已有同款,照抄其判定形态;入口 isAlive 检查保留不动)。

- [ ] **Step 4: Assembly and Gating**

- `TaskTools.toolDispatcher(...)`: Add parameters `wechatOwner: WechatOwnerPort? = null`;providers The list follows the existing object: CapabilityProvider method and add `WechatOwnerCapability(wechatOwner)`;allTools (refer to the writing method of adjacent abilities).
- `TaskRun.kt` Tool assembly: `wechatOwner = if (provenance.origin == RunOrigin.Ui && !conditionCheck && explicitWechatOwnerRequest(task)) AndroidWechatOwnerPort(app, runKey) else null` (runKey Use the unique key that the run already has, if not, use conversationId+start time).
- `ChatViewModel.kt` ToolLabels:`"wechat_send_owner" to R.string.tool_wechat_owner`。
- Add `tool_wechat_owner` to each of the strings_tools.xml of the 11 values directories (the English default is "send to my WeChat" semantics, and each language will be translated according to the existing file style).

- [ ] **Step 5: Run test + Regenerate gold sample**

```
./gradlew :app:testDebugUnitTest --tests '*Wechat*' -q
./gradlew :core:test --tests '*PromptSurface*' --tests '*PromptLayoutTest*' -PupdateSnapshots -q
./gradlew :core:test -q
```
All green (ToolRiskTest If new tools are blocked, they will be registered according to the whitelist mechanism).

- [ ] **Step 6: Commit**

`feat(wechat): 机主结果推送发送器与门控装配(app)`

### Task 3: F2——localEnabled Unlock authorization chain and setting switch

**Files:**
- Modify: `core/src/main/kotlin/com/wangzan101/mika/core/device/DeviceAccess.kt`(store interface plus localEnabled/beginLocalAttempt;unlock remove local and shunt)
- Modify: `app/src/main/java/com/wangzan101/mika/settings/DeviceAccessSettings.kt`(config add fields, setLocalEnabled, beginLocalAttempt, persistence)
- Modify: `app/src/main/java/com/wangzan101/mika/task/TaskUnlockPolicy.kt` (add localUnlockEnabled parameter + Ui branch)
- Modify: `app/src/main/java/com/wangzan101/mika/task/TaskRun.kt` (unlock block selected by source unlockLocal; failed copywriting three branches)
- Modify: `app/src/main/java/com/wangzan101/mika/device/ui/DeviceAccessSection.kt` (plus localTasks variant)
- Modify: Set the "Task Run" page (`SettingsSubPages.DuringWorkScreen` and `SettingsScreen`, hang the local switch)
- Modify: `app/src/main/res/values*/strings_device_access.xml`(11 directories, +5 keys each: device_local_group/title/sub/foot/unlock_failed)
- Test: `core/src/test/kotlin/com/wangzan101/mika/core/device/DeviceAccessTest.kt`(+3)
- Test: `app/src/test/java/com/wangzan101/mika/settings/DeviceAccessSettingsTest.kt`(+1)
- Test: `app/src/test/java/com/wangzan101/mika/task/TaskUnlockPolicyTest.kt`(+2)

**Interfaces:**
- Produces: `DeviceAccessStore.localEnabled: Boolean`、`DeviceAccessStore.beginLocalAttempt(): Boolean`(接口默认实现都返回 false);`TaskUnlockPolicy(localUnlockEnabled: () -> Boolean = { false }, …其余不变)`。

- [ ] **Step 1: Write failed test (core DeviceAccessTest +3)**

- local Independent authorization: remote enabled=false, localEnabled=true, local shunt allowed() is true, remote shunt is false.
- Revoke rights during wake-up: allowed() Reread before each operation - when the first time is true and the second time is false, the process is terminated before credentials are entered (fake credential injection count is 0).
- It counts if the screen is turned off but not locked: when the screen is turned off but there is no security lock, performedUnlock is true (our `woke || !wasSecure` semantics are fixed by the use case).

- [ ] **Step 2: Write failed tests (app in two places)**

DeviceAccessSettingsTest +1: localEnabled independent persistence (writing true does not affect enabled; beginAttempt and beginLocalAttempt's blocked occupancy are not interoperable).
TaskUnlockPolicyTest +2: Ui source authorization is retracted and released in real time with localUnlockEnabled (lambda rechecked every time it is called); Mcp source is not authorized under any switch combination.

- [ ] **Step 3: Run three test classes to confirm compilation/assertion failure**

`./gradlew :core:test --tests '*DeviceAccess*' -q; ./gradlew :app:testDebugUnitTest --tests '*DeviceAccessSettings*' --tests '*TaskUnlockPolicy*' -q`

- [ ] **Step 4: Implement core + app authorization chain**

- `DeviceAccess.kt`:store Add two members to the interface (default false); `unlock(authorized)`/`unlockLocal(authorized)` merge into private `unlockUsing(local, …)`,`allowed()`/`prepare()` Press local to divert, enter the credentials and go to the corresponding begin*Attempt; Do not do the "local early return" branch (our performedUnlock semantics have been covered).
- `DeviceAccessSettings.kt`:config Add `localEnabled` (default false, persistence is backward compatible with the default); `setLocalEnabled` (close and delete the file when writing fails); `beginLocalAttempt` (independent blocked key).
- `TaskUnlockPolicy.kt`: add `localUnlockEnabled: () -> Boolean = { false }`;`origin == Ui && localUnlockEnabled()` → authorization (determine lambda to recheck each time it is called, without caching).
- `TaskRun.kt` Unlock block: `origin ∈ {Ui, Trigger} && settings.localEnabled` go unlockLocal; add `device_local_unlock_failed` branch to failure copy (guard/lockback/recovery logic will not change).

- [ ] **Step 5: Set UI + string**

- `DeviceAccessSection.kt`: Add `localTasks: Boolean = false` parameter variant (replace the group name/switch line/footnote with 5 new key text, and reuse the entire section in the credential editing area).
- The "Task Run" page hangs the local switch (pass DeviceAccessSettings, the footnote makes it clear that it does not affect each other with the "Connect Computer" remote switch).
- 11 Language strings_device_access.xml +5 keys each.

- [ ] **Step 6: All related tests for green running**

`./gradlew :core:test --tests '*DeviceAccess*' -q; ./gradlew :app:testDebugUnitTest --tests '*DeviceAccess*' --tests '*TaskUnlockPolicy*' -q`

- [ ] **Step 7: Commit**

`feat(device): 本机任务亮屏解锁 opt-in 开关与授权链`

### Task 4: Full return

- [ ] **Step 1:** `./gradlew :core:test :app:testDebugUnitTest --console=plain -q` All green (exit 0)
- [ ] **Step 2:** If TerminalHubTest hangs alone after 15s timeout and diff does not touch app/terminal:, handle it according to the known environment jitter (memory terminalhub-test-local-flake), rerun this type of confirmation
