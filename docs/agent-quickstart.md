# Agent Fast path

Simplified Chinese | [English](agent-quickstart.en.md)

给电脑上的 AI Agent：按下面的固定步骤安装 MAX 并连接手机，不用自己权衡方案。完整说明见[安装](computer-install.md)和[CLI](cli.md)。

## 1. Parse the latest version tag

```sh
curl -s https://api.github.com/repos/wangzan101/Mika/releases/latest   # 取 tag_name
```

```powershell
(Invoke-RestMethod https://api.github.com/repos/wangzan101/Mika/releases/latest).tag_name
```

Below `<tag>` is the value (such as `v0.1.31`), `<ver>` is the version number without `v` (such as `0.1.31`).

## 2. Select CLI or Skill

- Agent supports Skill: **installed by default Skill**, which comes with CLI script.
- Otherwise install CLI: `pipx install 'git+https://github.com/wangzan101/MAX.git@<tag>#subdirectory=companions/mika'`.

## 3. Install Skill

`<技能目录>` 是你所用 Agent 的技能目录，按该 Agent 自己的文档确定；Skill 装在它下面的 `mika` 文件夹里。

POSIX：

```sh
curl -L -o mika.zip https://github.com/tanishka1233/HmxAI/archive/refs/tags/<tag>.zip
unzip -q mika.zip -d mika-src
mkdir -p <技能目录> && cp -R mika-src/Mika-<ver>/companions/mika <技能目录>/mika
python3 <技能目录>/mika/scripts/mika_cli.py --version
```

Windows PowerShell：

```powershell
Invoke-WebRequest https://github.com/tanishka1233/HmxAI/archive/refs/tags/<tag>.zip -OutFile mika.zip
Expand-Archive mika.zip -DestinationPath mika-src
New-Item -ItemType Directory -Force "<技能目录>" | Out-Null
Copy-Item -Recurse mika-src\MAX-<ver>\tools\mika "<技能目录>\mika"
py -3 "<技能目录>\mika\scripts\mika_cli.py" --version
```

解释器：Windows 用 `py -3`，其他系统用 `python3`。下文 `mika` 在只装 Skill 时即 `python3 <技能目录>/mika/scripts/mika_cli.py`（Windows `py -3 ...`）。

## 4. Connect

Connect the way the user chooses on their phone (Settings › Connect to PC). Agent Can't see the phone: When the user doesn't say which one to use, ask once and don't guess.

1. USB: Use authorized ADB.
   ```sh
   mika devices --json
   mika connect --device SERIAL --json
   ```
   When more than one is online, the user is asked which one to use, and this one is used thereafter.
2. Wi-Fi / Private VPN: Use the HTTP address and token file path given by the user (the token is only read from the file and does not display the content):
   ```sh
   mika --url http://PHONE:8765 --token-file /path/to/token doctor --json
   ```

Status `unauthorized`: Let the user allow USB debugging on the phone. `offline`: Allow the user to replug and unplug the data cable. Unable to read connection information (`connection_info`): Ask the user to unlock the phone, open MAX once, and then run `connect`.

## Export running records

When the task is stuck or the result is wrong, pull down the desensitization record of this round (the same event as the "View Process" on the mobile phone, and does not include screenshots by default), and then compare it with `task status`:

```sh
mika task export TASK_OR_RUN_ID --json
```

`task_id`, `conversation_id`, run_id in the header indicate the corresponding relationship. `partial: true` means it is still in progress. The unknown number is a definite error, not an empty record.

## Note

- Do not submit mobile tasks, do not print, and do not post tokens.
- `connect` / `doctor` Success only indicates connectivity, but does not mean that the task will be successful.
