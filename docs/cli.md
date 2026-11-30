# PC version CLI and Agent Skill

Simplified Chinese | [English](cli.en.md)

> 从电脑使用 MAX，先看[从电脑使用 MAX](computer.md)：怎么在 CLI + Skill 和 MCP 之间选、怎么连。

CLI and MCP are parallel entrances and share the remote task service on the mobile phone. CLI Invoke the normal HTTP task API, requiring no MCP SDK, handshake, tool discovery or MCP client configuration. Skill tells the computer Agent how to use CLI, handle inquiries, and report actual results; MAX on the phone is still responsible for planning and execution.

```mermaid
flowchart LR
    Skill["电脑 Agent + Skill"] --> CLI["MAX CLI"]
    Shell["用户 / Shell 脚本"] --> CLI
    Client["MCP 客户端"] --> MCP
    subgraph Phone["Android 手机 · 同一监听与鉴权"]
        API["RemoteTaskApi · /api/v1"]
        MCP["McpRpc + McpTaskTools · /mcp"]
        Shared["RemoteTaskService · 共用任务用例"]
        Hub["RemoteTaskHub · 同一任务索引"]
        Engine["TaskService / TaskRun / AgentLoop"]
        API --> Shared
        MCP --> Shared
        Shared --> Hub --> Engine
    end
    CLI -->|"HTTP，可经 ADB 转发"| API
```

## Installation and maintenance

安装、升级、回退和卸载见 [CLI / Skill 安装指南](computer-install.md)。CLI 与 MCP 通常二选一。手机需要 task API v1,官方 APK 从 v0.1.23 起提供。

只装 Skill 时,下面的 `mika` 代表 `python3 <技能目录>/mika/scripts/mika_cli.py`（Windows 用 `py -3`）。

## Connect mobile phone

ADB mode requires Android platform-tools. A data cable or a wireless ADB that has been paired and connected is acceptable; wireless ADB requires the computer to complete pairing and connection with the mobile phone, and display as `device` in `adb devices`. MAX Pairing done within the phone to launch the assistant does not mean the computer has been paired; they are also different from direct LAN access below.

```bash
mika devices --json
mika connect --device SERIAL --json
mika doctor --device SERIAL --json
```

`--device` can be omitted when there is only one online device; the existing ANDROID_SERIAL environment variable is also supported. Multiple devices will not guess the target, and the connection will not switch to another phone if the connection fails. `connect` Call MAX to write the official startup script on the mobile phone, open the computer connection and start the required assistant; this action does not submit business tasks. The remaining commands only read the current connection.

Each call re-reads the current token, port and boot number, applies for its own `adb forward tcp:0` temporary port, and only deletes the forwarding after completion. The token is only kept in process memory and the raw output of the startup script is not forwarded to the terminal. CLI Exiting does not close the mobile phone service, nor does it stop the task being executed.

When the debug version is installed side by side on the same mobile phone, you can use `mika connect --package com.hmx.assistant.dev` to connect. Continue to specify the same package name when using `doctor`, `task` or `ui` subsequently. Concatenates `com.hmx.assistant` when `--package` is omitted. If both versions enable computer connections, set different listening ports for them. `--package` is used for ADB connections and cannot be used with `--url`.

CLI will handle port forwarding, there is no need to follow the MCP steps to manually forward fixed ports. After unplugging, let the same mobile phone reappear in ADB; restart the mobile phone or the computer connection switch is turned off, and then run `connect`.

If there is another program on the computer that occupies the default ADB server port (usually 5037), which conflicts with the ADB used by MAX, you can specify a separate server port for MAX:

```bash
mika --adb-server-port 5038 devices --json
mika --adb-server-port 5038 connect --device SERIAL --json
```

Subsequent `doctor`, `task`, `ui`, and `notification-doctor` all carry the same option. This is the port of the ADB server on the computer. It has nothing to do with the listening port of MAX on the mobile phone, and cannot be used with `--url`. If not specified, adb your own choice will be used (including `ANDROID_ADB_SERVER_PORT` environment variables). After changing the server port, the wireless ADB device needs to be re-`adb -P 5038 connect` on this server. Some mobile phones will restart `adbd` when unplugging and plugging USB, and the mobile assistant started by USB will exit accordingly; after completing wireless debugging and pairing in MAX, the mobile phone will re-launch the assistant on its own.

You can also use the LAN/private network connection explicitly enabled in the phone settings:

```bash
mika --url http://PHONE:8765 --token-file /path/to/private-token-file doctor --json
```

The token file only contains access tokens and is saved as a private file by the user. URL Use server root address or `/api/v1`, do not fill in `/mcp`; URL embedded credentials are not allowed. CLI does not follow HTTP redirects and does not use HTTP proxies in the environment. The server continues to use private network restrictions; the LAN HTTP link itself is not encrypted, and ADB or trusted private networking can be used.

## Read only by ADB

```bash
mika screen --device SERIAL --json
# 并排安装的调试版
mika screen --device SERIAL --package com.hmx.assistant.dev --json
```

`screen` The authorized ADB runs the screen reading portal in MAX APK as shell to read out the accessible windows and control trees on each display screen (including the virtual screen of MAX), with each window marked with `display_id`. It uses Android's public `UiAutomation` capabilities to connect and brings `FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES`. During screen reading, the MAX accessibility service runs as usual; the system's own `adb shell uiautomator dump` uses a connection that suppresses other accessibility services and causes MAX to be temporarily disconnected, so do not use it instead. When the system cannot provide such a connection, it will directly report an error and will suppress the method if it is not returned.

Read-only: No clicking, no input, no setting changes, and no task service on the phone is required. The password box (and its sub-controls) does not output text and description, but only marks `password: true`; a maximum of 2500 controls, 60 layers, and a maximum of 1000 characters per paragraph of text are output at a time; the focused and active window is read first. When exceeded, `truncated` is true, `truncated_by` indicate which item it is (`nodes`, `depth`, `text`, `output`). Look at `node_count` and `truncated` before using the result. When another interface automation session is occupied, `screen_unavailable` is returned (`reason` is `connect_failed`), and if the reading cannot be completed within 15 seconds on the mobile phone, `timeout` is returned. The MAX version of this entry needs to be included; the old version returns `reason` `outdated_app` and prompts for update, ADB error is `adb_failed`, the output is not screen reading and the result is `unreadable`, and the original output on the mobile phone will not be regarded as the result. This command is not available when only using LAN connection (`--url`).

## mission order

```bash
mika --device SERIAL task run --goal-file task.txt --json
mika --device SERIAL task status TASK_ID --json
mika --device SERIAL task wait TASK_ID --timeout 45 --json
mika --device SERIAL task answer TASK_ID --text-file answer.txt --json
mika --device SERIAL task steer TASK_ID --text "补充一下，只整理今天的消息" --json
mika --device SERIAL task cancel TASK_ID --json
mika --device SERIAL task list --limit 10 --json
mika --device SERIAL task export TASK_OR_RUN_ID --json
```

Simple text can also be used `--goal` / `--text`; standard input is read when the file parameter is `-`. `run --conversation CONVERSATION_ID` Creates the next task in the same remote conversation, `answer` only answers the current follow-up question. Preserve the mcp-prefix of existing conversations for compatibility with already-issued ID; this historical prefix does not represent the CLI move away from the MCP protocol.

`run` returns to task ID and ends. `wait` Wait up to 50 seconds at a time and return when the status changes or the task ends; if you are already waiting for an answer or the phone takes over, hand it back immediately. If the budget is used up, it will still return to the current status and will not be judged as failure, cancellation or resubmission. `accepted` returned by cancellation only means that the request has been handed over to the task service; cancelled must be queried to report that it has been cancelled.

`steer` Appends requirements to a remote task of `running`, preserving the same task ID and context; also supports `--text-file` (file or `-` standard input). Maximum 4000 characters. Returning `accepted: true` and `message_id` only means that the inbox has been received; use `status` to query `state` of this message in `steers`: `received` means it has been received, `joined` means it has been added to the current task context, and `not_applied` means it was not used before ending or canceling. `joined` does not mean that the request has been successfully executed. The action being executed will be completed first, and additional requests will not undo what has been done.

Queuing, pausing, questioning, mobile phone takeover and final task refusal to add (409); use `answer` for questioning, and takeover/approval are processed on the mobile phone. The additional requirements will not be converted into new tasks when the task ends. Do not resend when the response is lost; when querying the same task, if the message number is not received and cannot be confirmed, the report is uncertain. This entrance requires APK's `task_steer` ability; the old APK will prompt for upgrade and will not fall back to a new task.

`export` Press the task number or running record number to pull out this round of desensitization records that have been placed on the disk (the same as the "View Process" on the mobile phone `run.json` + `events.jsonl`, go through the desensitization again). By default, there is a JSON object, `exportFormat` is 1, and `task_id`, `conversation_id`, run_id are written in the header; `events` is an event array. `partial` means true is still in progress, and the content is the events so far. `--events` Change the first line to be the header, and each subsequent line to have an event. The screenshot file is not included by default, and only the number and step number are left for the `media` event. The unknown number will fail and the reason will be explained; the operation initiated by the mobile phone cannot be pulled. The old APK will be prompted to upgrade when it does not have the run_export ability.

`--json` Writes both success results and errors as a single JSON object stdout; default output indentation JSON, errors are written stderr. Connection options and `--json` can be written before and after the command. You can adjust the HTTP timeout using `--request-timeout`; the read budget for waiting requests is at least the task wait time plus 5 seconds.

| exit code | meaning |
| --- | --- |
| 0 | The call was successful; the task may still be running, waiting for the user, or not yet complete with cancellation. |
| 1 | API explicitly rejects, or the task failed / cancelled is found. |
| 2 | Input, configuration, connection, or protocol incompatibility. |
| 4 | The writing result is unknown; it may have been accepted by the mobile phone and there is no automatic retry. |
| 130 | Local reading/waiting was interrupted, and there was no request to cancel the mobile phone task. |

Phones that support `task_recovery` will save receipt records before execution. The new version CLI generates lowercase UUID before sending, which is used as the task number. Automated programs can also save their own UUID first and submit it through `task run --request-id UUID --goal ...`. When a receipt is lost, the exit code 4 error contains `task_id`. Reconnect to the same phone and run `mika task status UUID` to query. If 404 is returned temporarily, please use the original number, original target, and original conversation parameters when you need to try again. The same request returns the original task, and submitting different content with a reused number returns 409. CLI will not automatically resend.

After the mobile phone process is restarted, the original number can be used to read the original reply, verification status, failure reason or cancellation status. Tasks that do not end normally return `failed` and `failure_kind=interrupted`. Deleting the conversation will clear the corresponding remote task content, the old number will return to 410, and the task cannot be started again. Completed task records are retained for 30 days, up to the most recent 1,000 records, after which the same number will be processed as a new request. The number that was only in the memory before the upgrade cannot be restored. On the old mobile version, ordinary submissions are still available, and you need to check recent tasks after losing the receipt. Explicitly specifying `--request-id` will require upgrading the mobile phone; at this time, an error message will indicate the mobile phone version and missing capabilities. Remove this parameter and submit as usual.

`doctor` only checks connections/API and available device status, `model_configuration` explicitly unverified. It does not call the model or submit the task, nor can it prove that the real mobile phone operation has been accepted. Missing `verified` from the result indicates that the verification status is unknown. The access boundaries for payment confirmation, phone takeover, and phone local tasks share the same set of rules as MCP.

## Task attachments and downloads

When task API declares `task_files`, CLI can upload local files along with the task and download the files actually exported in this round according to the task number. Maximum 9 pieces per batch, total 200 MiB. Files are transferred in chunks, and tasks are dispatched only after they are fully imported into the conversation workspace. Answering existing questions and appending on the fly still use text.

```bash
mika task run --goal "核对清单并导出结果" --attach 清单.csv --attach 图片.png --json
mika task status TASK_ID --json
mika task download TASK_ID FILE_ID --output 核对结果.csv
```

`status` The `files` returned contains the output file number, name, number of bytes and SHA-256 when exported. CLI Temporarily store and verify the data in the target directory, and only create the specified file after passing the verification. Existing files with the same name will be retained. Volumes that do not support hard links on macOS and Linux (such as exFAT) use exclusive creation and then copy. If the disk writing is interrupted in this step, check the output file. The downloadable range follows the remote task index retained by the mobile phone. After the retention period of the task number has expired, the exported file can still be viewed from the download directory of the mobile phone. When a submission with attachments loses its receipt, first query based on the original request number. Taskbench retry will use the original upload number and sequence. Rerunning the CLI command with the attachment path will give you the new upload number. If the original request has been accepted, the phone will return 409, and you can check the result by the original request number.

## browser taskbench

```bash
mika ui                      # 打开本机浏览器里的任务台
mika ui --device SERIAL --no-open
```

`mika ui` 在 `127.0.0.1` 的随机端口起一个只给本机用的页面，用同一套任务命令派任务、看进度、回答追问、追加要求和取消，界面按浏览器语言显示简体中文或英文。链接末尾 `#` 后面是本次启动的会话密钥，浏览器不会把它发给别处；服务端还核对 Host 和 Origin，只接受固定几种操作。它是给人用的交互界面，不支持 `--json`。详见[从电脑使用 MAX](computer.md#电脑任务台mika-ui)。

## HTTP Contract

The following paths are all under `/api/v1`, using the same Bearer authentication; the POST body is a application/json object. API Failure returned via structured errors of code/message and HTTP status does not return a MCP envelope. Unknown fields will be rejected.

| Methods and Paths | Input / Return |
| --- | --- |
| GET Root path | API Version, server version, capabilities and input cap. |
| GET /device | Read-only device status; returns 503 when no device interface is provided. |
| POST /uploads | `name` and the number of bytes `size`, returns a one-time `upload_id`. |
| POST /uploads/ID | Send `offset` and `data` of Base64 in sequence, with a maximum of 128 raw data per block KiB, with a confirmation value of `next_offset`. |
| POST /uploads/ID/discard | Empty object, discard the temporary attachment. Unused numbers expire after being idle for 30 minutes. |
| POST /tasks | `goal`, optionally `conversation`, "request_id" and a list of upload numbers `attachments`. When the request number is included, the returned task number is the same. |
| GET /tasks/ID/files/FILE_ID?offset=N | Returns a block of data from this byte offset in the output file of this round, and responds to `data` containing `offset` and Base64. |
| GET /tasks?limit=10 | Recent remote tasks;limit Range 1–50. |
| GET /tasks/ID | Current task status. |
| POST /tasks/ID/wait | timeout_s Range 1–50, default 30; return status is the same as changed. |
| POST /tasks/ID/answer | text; Returns task_id and accepted. |
| POST /tasks/ID/steer | text;202 returns task_id, message_id and accepted. Only accept running quests. |
| POST /tasks/ID/cancel | Empty object; 202 when accepted, 200 in final task, return accepted. |

The service verification failure is 400, the task does not exist is 404, the current status cannot be answered is 409, and the task service refuses to start is 503. Authentication, origin and throttling policies are shared with `/mcp`. Both entrances use the same remote task index; the task control interface only recognizes tasks handed over by the computer. When there is a running record in the status, `"run_id"` is additionally returned, and the task ID and the running ID are retained respectively.

Phones that support history queries report the `history` capability and the `"history_enabled"` field in the discovery response. The owner first needs to check the authorization history in "Connect to Computer → Advanced Settings" on the mobile phone. Only the following GET interface can read the machine's conversation and operation records. Unauthorized or revoked authorization during read returns `403 history_disabled`, missing conversations, runs, or requests return 404.

| path | return |
| --- | --- |
| /history/conversations | `conversations` lists ID, title and update time, `next_offset` points to the next page. |
| /history/conversations/C | `turns` includes request, reply, `"run_id"` and `turn_index`, arranged in the order of dialogue on the page. `offset` Counting forward from the latest round, `total` is the current total number of rounds. |
| /history/conversations/C/runs/R | This conversation belongs to running `events` and Trace `rows` and reports whether the archive exists and is still recording. |
| /history/conversations/C/runs/R/bodies/S | Specify the desensitization request and reply text of Trace span, `text` is a page, and `next_offset` is the subsequent character position. |

Saved rounds will only return `verified` if they are actually verified. This field is omitted when the old record lacks verification information. Rounds dispatched by the computer can carry `"source_task_id"`. Even if they are canceled during the queue and do not have a run number, they can still correspond to recent tasks.

Each interface only accepts `offset`, `limit`. Default is 20 items per page, maximum is 50; text is default and maximum is 3,000 characters per page. `next_offset` is null to indicate that the last page has been reached. Long dialogue text and display excerpts of running events are preceded by `text_truncated` or `truncated` respectively. History reading does not add the mobile phone task to the remote control index, and its number cannot be used to answer, add or cancel the mobile phone task.

## Development verification

```bash
./gradlew :core:test :core:cliTest :app:testDebugUnitTest :app:assembleDebug
# Python 可单独运行;指定解释器可用 -PmikaPython=/path/to/python3
python3 -m unittest discover -s companions/mika/tests -v
```

Pure JVM testing covers shared services, API/MCP interoperability, authentication, status and original protocol regression. `cliTest` (requires Python 3.10+, not in `check`, runs explicitly when needed) runs real CLI contract tests against Kotlin HTTP services (checks CLI only requests `/api/v1`), as well as fake ADB, dropped responses, token changes, port cleanup and standalone Skill Directory test. None of these require real machines or models Key. Real machine wireless disconnection, mobile phone restart and real Agent execution require separate acceptance and cannot be replaced by these isolation tests.
