# model group

A model group is an optional layer above "purpose → one or more specific models". Members of a group choose one to answer according to the strategy; when a call fails, they can continue with the next member of the group without failing the entire task.

The single model configuration remains as is. Groups are only used when you want to equip a main model, a graphical model, or a lightweight model with a secondary model.

## Configuration

- Settings › Models › Model Groups: New, Edit, Delete.
- Each group has a name, policy, and member list; members can be started and stopped, and their order can be adjusted up or down.
- The group can be selected for any of the three purposes and is displayed alongside the specific model on the purpose selection page.
- The main model group requires all enabled members to support tool calls; the picture viewing group requires at least one member to be able to view pictures. Lightweight groups are not mandatory, and members who do not support tools will be skipped if they require tools.

Storage remains at `files/settings/providers.json`:

```json
{
  "groups": [
    {
      "id": "g-...",
      "name": "主力兜底",
      "strategy": "failover",
      "sticky": true,
      "members": [
        {"config": "c-...", "priority": 0, "weight": 1},
        {"config": "c-...", "priority": 1, "weight": 1}
      ]
    }
  ],
  "uses": {
    "Main": {"use": "group", "group": "g-..."}
  }
}
```

Group members reference configuration id in `providers`. Therefore, the configuration has a life cycle of "referenced by the group". `ProviderStore.prune` will count the group members as "used".

## Strategy

- `failover` (default): In ascending order `priority`, the next one will be used only if the previous one fails.
- `weighted`: New dialogue selects a member based on weight and sticks to it; instead of polling for each request.
- `least-latency`: Sorted by recent success rate and delay, members with few samples are retained for exploration.
- `cost-first`: According to the member's fee bracket; there is currently no interface to fill in the fee bracket, so first press the priority.

`sticky` Default on: the same conversation is fixed on one member, protecting the prefix cache. Will only change if it fails.

## failover

| Error | Retry with same member | Change member |
| --- | --- | --- |
| Current limiting, 5xx, network, stream interrupted, agent unable to connect | Only try once when there are multiple candidates in the group | Yes |
| Authentication, quota, model does not exist/unavailable, tool not supported, login invalid | No | Yes |
| Content review rejected | No | No (not looking for a more lenient service provider) |
| Context too long | Leave to compression process | No |
| The request itself is incorrect, parsing failed, canceled | No | No |

Changing members occurs before the request is started. If you want to change people after the streamer has spoken, the preview on the interface will be cleared first; half-answers will not be entered into the history. Tools that have already been executed will not be redone due to model changes.

## Per-member context and private data

`ModelCaller` Already saves the compression state and usage anchor points separately per model; the group just lets it be selected per member in one call. After a member is selected, the compression window, compression trigger point, and image upper limit all use the member's own abilities. The `vision` ability of the main model group takes the top member: the main member will not take a screenshot if he cannot see the picture, to avoid permanently excluding the main member after the first picture enters the history; real requests with pictures are still only sent to members who can see the pictures.

The thinking content and tool call private fields of different service providers cannot be sent to others. `ModelCaller` Write down who sent each assistant message. When changing members, remove `Part.Thinking` and `Part.ToolCall.opaque` from others. Go to `GroupPool.complete` without going through `ModelCaller`'s one-time call (title, classification, verification, picture viewing), and only strip these fields uniformly when a transfer occurs.

## health and cooling

`ModelHealthRegistry` Press "Service Provider + Model" to record continuous failures, when to cool down, and recent delays; share within the process and clear after restart. Press `Retry-After` to limit the current (30 seconds if not), 5 minutes of cooling for authentication/quota type, and double the other consecutive failures, up to 10 minutes. After the cooling is over, put a request in it and restore it if it succeeds.

Members who are cooling down do not participate in the selection. `ModelError.GroupUnavailable` is thrown when all members are unavailable, and the task ends according to the model failure and the reason is explained.

## observation

- The usage ledger remains unchanged: each member's call is recorded under "Service Provider × Model × Purpose".
- 运行记录里 `ModelReply` 增加 `group`；换成员时写一条 `RunEvent.State("model_route", "组 成员A -> 成员B 原因")`。不记录消息内容。
- The group editing page displays member start, stop, and strategies; the run details display the actual answer model.

## Don't do it

- No answer merging or voting.
- Do not perform cross-service provider tool schema conversion.
- Not polled on a per-request basis (which breaks the prefix cache); weighting is assigned on a per-conversation basis.
- Do not do parallelism racing; leave `ModelGroup.raceReadOnly` field, v3 and then implement it.

## test

- `core`：`ModelGroupTest`、`ModelCallerGroupTest`、`FailoverPolicyTest`、`StripForeignPrivateTest`。
- `app`: `ProviderStoreGroupTest` (storage round trip, prune, group withdrawal, service provider deletion, per-member context).
- Existing `ModelRouterTest`, `AgentLoopLightTest`, `PrefixStabilityTest` remain passed; single-model behavior remains unchanged.

## Related documents

- `core/src/main/kotlin/com/hmx/assistant/core/model/ModelGroup.kt`: group, member, policy, `ModelNeed`, `MemberKey`.
- `core/src/main/kotlin/com/hmx/assistant/core/agent/ModelPool.kt`: `ModelPool`, `SingleMemberPool`, `GroupPool`, health/stickiness, `FailoverPolicy`.
- `core/src/main/kotlin/com/hmx/assistant/core/agent/ModelCaller.kt`: Routing by member, trying one by one, and preparing history when changing members.
- `app/src/main/java/com/hmx/assistant/settings/ProviderStore.kt`: Group storage, `RoleChoice.Group`, `modelFor` pool creation, prune.
- `app/src/main/java/com/hmx/assistant/settings/ui/models/ModelGroupScreen.kt`: Group list and editing.

## Follow-up (v2/v3)

This PR only does v1 (runtime basics of failover, stickiness, health cooling, weighting/delay). The following **are not implemented**, press v2/v3 to open another PR:

**v2**

- The member weight input on the group editing page changes the "weighting" from the current rotation by conversation to true distribution by weight.
- Member-level thinking level/expense level editing entrance (the field is already there, but there is no UI).
- Group-level limit execution: `GroupLimits`'s RPM, concurrency, and daily token/ charges are currently only saved and not implemented.
- The usage ledger adds a group dimension: now it is only recorded according to "Service Provider × Model × Purpose", and the same model cannot be distinguished inside and outside the group.
- Delay strategy refinement: first word delay, recent window, configurable exploration rate, half-open detection.
- Optional: Remove health/cooldown status and avoid known bad members after restarting.

**v3**

- The user manually fills in the cost bracket/unit price, revealing cost-first; the service provider's price list is not captured.
- Parallel racing / best-of: Only tool-less, read-only requests are allowed, each group is explicitly enabled, and the default is off; it must be prompted that the same content will be sent to multiple people.
- Aggregation/voting: There is no good definition when it comes to tool calls, and it is not recommended to do it; if it is done, it is only plain text without tools and is turned off by default.
- Group import/export/template: only import group structure and member names, excluding Key; display members and privacy tips before importing.
- Group-level expense budget: relies on expense data.

**Explicitly not done**: Changing models mid-stream, automatic conversion of cross-service provider tools schema, using content review rejection as a reason for failover, and doing dialogue page model switching/thinking gears/Skill/MCP mounting in the model group PR (see the subsequent PR1/PR2 design for these).

When restoring, first complete the real machine acceptance, upstream review and CI; v2 will be done after #288 is merged and stabilized, and v3 will be designed separately.
