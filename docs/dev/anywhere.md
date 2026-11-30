# Read-only Web Console: Read-only endpoint on mobile phone (MAX Anywhere P0)

This is the first stage of "MAX Anywhere". This article only talks about **mobile terminal**: three read-only interfaces for the Web console. The browser page and gateway session are in another change; design and staging are discussed upstream in issue #372, and on the gateway side in PR #374 (another change from `companions/relay`.

Read only - no dispatch, no answers, no cancellations, and no touching of any settings on your phone.

## range

- **Three new read-only endpoints are added to mobile phones**: conversation list, turns of a conversation (pagination), and running tasks.
- **Execution path will not be changed**: No new tools will be added, approval will not be relaxed, payment and takeover will not be touched; existing tasks will still be answered, dispatched, and canceled API.
- **Gateway side**: `/app` pages, login sessions, and `/web/api` read-only proxies are provided by another change of `companions/relay`; the phone is only responsible for the endpoints below.

## trust boundary

```text
浏览器 ──HTTPS/Cookie──> relay 网关 ──WSS（已配对设备通道）──> 手机
                                   │
                          网关内存里保存会话对应的手机令牌
```

- 手机仍然只认 `Authorization: Bearer <手机访问令牌>`，并且**拒绝带 `Origin` 的请求**（防 DNS 重绑定）。网关负责去掉浏览器发来的 `Origin` 和 Cookie，换上网关保存的令牌后转发。
- Therefore, the gateway changes from "transparent forwarding only" to "holding the mobile phone token during the session"; if the token is not dropped, it will become invalid after the gateway restarts. The gateway can still see the forwarded content (same as the existing CLI / MCP, not end-to-end encrypted). It is a prerequisite to use your own, trusted gateway.
- There is no new trust judgment for these three endpoints: they use the same `RemoteAccess` as the existing `/api/v1`, and the failure cooling and private address restrictions remain unchanged.

## HTTP Contract

The authentication method is the same as task API (`RemoteAccess`), failure cooling, and private address restrictions remain unchanged. The read-only endpoint hangs under `/api/v1`:

### `GET /api/v1/conversations?limit=20`

`limit` 1–50, default 20. Most recent first; conversations with no content are not listed.

```json
{
  "conversations": [
    { "conversation": "8f…", "title": "订一张高铁票", "updated_at_ms": 1762400000000,
      "pinned_at_ms": 1762400001000, "turn_count": 6 }
  ]
}
```

### `GET /api/v1/conversations/{id}?from=0&limit=10`

- `limit` 1–10, default 8; `from` returns to the last paragraph if not passed (open the conversation to see the latest rounds first).
- 返回的 `from` 是实际起点，`total` 是总轮数；往前翻用 `from = 当前 from − limit`。
- If the field is too long, it will be truncated and marked with `truncated`: the user's original words are 2,000 words, the answer is 4,000 words, the remarks are 500 words, and the single interruption is 500 words, with a maximum of 10 interruptions. Truncating code points will not cut out half emoji.
- There are at most 10 rounds in one page, and the total of each round in a single round is about 35 KB (estimated by CJK 3 bytes/character), and the whole page stays within relay single frame 1 MiB.

```json
{
  "conversation": "8f…", "title": "订一张高铁票", "total": 6, "from": 4,
  "turns": [
    { "index": 4, "user_text": "帮我改签到下午", "outcome": "改好了…", "status": "succeeded",
      "run_id": "…", "steers": ["顺便选靠窗"], "truncated": false }
  ]
}
```

`status` is consistent with the dialogue file: `succeeded` / `unverified` / `failed` / `cancelled`.

### `GET /api/v1/running`

At this moment, tasks that are running, queuing, and waiting for users, including ** initiated on the mobile phone. `status` follows the description of task API (`running`, `queued`, `paused`, `waiting_for_answer`, `waiting_on_phone`); `needs_you` means that the user is required to be present for processing (answer, confirmation, takeover). Target 1,000 words, progress 500 words, super long tags `truncated`; maximum 20 entries.

```json
{
  "running": [
    { "conversation": "8f…", "goal": "整理昨天会议的待办", "status": "running", "run_id": "…",
      "step": 4, "progress": "正在读会议记录", "needs_you": false, "truncated": false }
  ]
}
```

`/api/v1`'s `capabilities` will have more `conversations` and `running`.

## Gateway side

Browser pages, login sessions, and `/web/api` read-only proxies are in another change to `companions/relay` (PR #374. Key points: The browser uses the same mobile phone access token to log in once, and the token is only stored in the gateway memory; only these read-only paths are allowed and only GET is allowed; the console is enabled only when `conversations` and `running` appear in `/api/v1` of the mobile phone `/api/v1`, `running`, otherwise it will prompt the mobile phone to upgrade.

## Safety red line (at this stage and beyond)

- Payment confirmation and takeover can still only be done on the mobile phone; remote operation must be started by asking.
- Model Key, OAuth tokens, lock screen PIN, ADB keys are never delivered to the browser.
- Web Sessions cannot be opened or expanded phone capabilities (accessibility, wireless debugging, Root, sandbox networking, application access list).
- The console can only read and cannot dispatch, answer, interrupt, or cancel via these endpoints.

## Known limitations

- Read-only: Cannot send messages, dispatch work, answer, interrupt, cancel, or change settings.
- There are no screens, files, file cards, running processes, scheduled tasks, memory/skill settings.
- The conversation content is read as it is: the screen marks, attachment lines, etc. sent by the user at that time are still in the text; each round is truncated (see the upper limit above), and the complete content is still only on the mobile phone.
- There is no streaming output; the answers seen by the caller appear only after the conversation has been written.
- The list is sorted by the modification time of the conversation file; there is no search, top priority, or filtering by task.

## Verify

```sh
# Kotlin 只读 API 与 App 读取
./gradlew :core:test --tests "com.hmx.assistant.core.remote.CompanionApiTest" \
  :app:testDebugUnitTest --tests "com.hmx.assistant.chat.RemoteConversationReaderTest"

# 编译
./gradlew :app:compileDebugKotlin
```

## Next step

P1 If you want the browser to send messages/dispatch work, interrupt, answer, cancel: In addition to the gateway's controlled POST whitelist and CSRF, you must first determine the task API How to operate the normal conversation on the mobile phone - the existing remote portal only recognizes conversations with the `mcp-` prefix and cannot be directly written into the conversation on the mobile phone. Screen preview, file chunking, SSE and beyond.
