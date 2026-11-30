# PC CLI / Skill: Install, upgrade and uninstall

[English](computer-install.en.md) · [连接与任务命令](cli.md) · [MCP 配置](mcp.md)

从电脑使用 MAX 的总入口是[从电脑使用 MAX](computer.md)：在那里选好用 CLI + Skill 还是 MCP、经 USB 还是 Wi-Fi / VPN 连接。这一页只讲 CLI 和 Skill 怎么装、怎么升级和卸载；用 MCP 客户端的不用看本文，按 [MCP 指南](mcp.md)配置。

Agent 想走固定的最短路径：见 [Agent 快速路径](agent-quickstart.md)。

## before starting

- 让能执行命令、支持 Skill 的电脑 Agent 用 MAX：装 [Skill](#skill安装)，它自带 CLI 脚本，不必另装 CLI。
- 在终端或脚本里派任务：装 [CLI](#cli安装)，使用 `mika` 命令。

手机端的前提：装好 APK（[Releases](https://github.com/tanishka1233/HmxAI/releases/latest)）、打开过一次 MAX、配好模型。**只让 MAX 聊天、上网和处理文件时，可以不开无障碍、不启动手机助手，安卓 11 也能用**；要操作手机 App，才需要按[设置指南](setup-guide.md)完成手机操作设置（安卓 12+）。电脑端工具的安装和升级不会安装或更新手机上的 APK。

下文的 `<tag>` 指 [最新 release](https://github.com/tanishka1233/HmxAI/releases/latest) 的版本标签（页面标题里的 `v0.1.x`）。电脑端和手机上的 APK 尽量用同一个版本。

## CLI: Installation

Requires Python 3.10+, Git and pipx; ADB connections also require Android platform-tools. Installation:

```bash
pipx install 'git+https://github.com/tanishka1233/HmxAI.git@<tag>#subdirectory=companions/mika'
mika --version
```

The package name in pipx is `mika-phone-cli` and the command is `mika`. CLI has its own version number, which is different from the APK version. When checking out an existing warehouse, you can also run `python3 companions/mika/scripts/mika_cli.py` directly in the warehouse root directory `pipx install ./companions/mika` without installing it (Windows use `py -3`).

## CLI: upgrade, rollback and uninstall

Upgrade to the new `<tag>`, roll back to the original `<tag>`, and use `--force` to overwrite the installation:

```bash
pipx install --force 'git+https://github.com/tanishka1233/HmxAI.git@<tag>#subdirectory=companions/mika'
```

`pipx upgrade` will not switch to other tag. Use the above command when changing versions. Uninstall:

```bash
pipx uninstall mika-phone-cli
```

## Skill: Installation

Skill is the `companions/mika` folder in the warehouse: `SKILL.md` tells Agent how to use it. `scripts/mika_cli.py` comes with CLI and only relies on Python 3.10+ (ADB connection requires platform-tools).

1. 在 [最新 release](https://github.com/tanishka1233/HmxAI/releases/latest) 下载 **Source code (zip)** 并解压。
2. 把其中**整个** `companions/mika` 文件夹复制到你的 Agent 的技能目录（位置见该 Agent 自己的说明）。结果应该是 `<技能目录>/mika/SKILL.md`，不要多嵌套一层 `mika`。
3. Check that the built-in script can run:

   ```bash
   python3 <技能目录>/mika/scripts/mika_cli.py --version   # Windows 用 py -3 代替 python3
   ```

4. Reopen the Agent session and verify that it can see the Skill named `mika`.

When the `mika` command already exists on the computer, Skill will use it first; updating Skill will not update the global CLI, and both are maintained separately.

## Skill: upgrade, rollback and uninstall

- **Upgrade or rollback**: Move the old `mika` folder outside the skill directory for backup, and then copy the entire `companions/mika` folder of the target version. Do not merge and copy the old folder.
- **Uninstall**: Only delete the `mika` folder in the skill directory.

After making changes, you must reopen the Agent session.

## After installation: connection check

只装了 Skill 时，下面的 `mika` 换成 `python3 <技能目录>/mika/scripts/mika_cli.py`（Windows 用 `py -3`）。

Via USB or connected wireless ADB:

```bash
mika devices --json
mika connect --device SERIAL --json
mika doctor --device SERIAL --json
```

Directly via Wi-Fi/private network (first enable network access in your phone's Settings › Connect to Computer):

```bash
mika --url http://PHONE:8765 --token-file /path/to/private-token-file doctor --json
```

**`connect` 和 `doctor` 成功不等于任务做成。** 它们只说明接口连得上、能读到设备状态；`doctor` 把模型配置记为 unverified，也不说明 Agent 已加载 Skill。要验证真实任务，用 `mika task run` 派一个简单任务，再用 `mika task wait` 看到 `done` 并核对结果，见[任务命令](cli.md#任务命令)。

| Phenomenon | Treatment |
| --- | --- |
| `incompatible_api` | Phone APK is too old. The error report will indicate the mobile phone version and missing capabilities: update APK, or remove the corresponding parameters according to the error report and try again (such as `--request-id`, after removal, the task will be submitted as usual, but it will be lost and disconnected to retrieve). |
| `stale_connection` | The phone has been restarted and re-run `connect`. |
| `device_selection` | If more than one mobile phone is online, use `mika devices` to find the serial number and then add `--device SERIAL`. |
| `connection_info` | Unable to read the connection information of MAX (the phone is locked, has not been opened MAX, etc.): Unlock the phone, open it once MAX and then run `connect`. |
| `adb` / `adb_unavailable` | Confirm that adb is in PATH, the phone is displayed as `device` in `adb devices`, open MAX on the phone once and then run `connect`. |
| Agent cannot see Skill | Check whether there is an extra layer of nested folders, whether `scripts/` are copied together, and then restart the session. |

Uninstalling the PC tool will not delete the phone data, nor will it close the computer connection on the phone. To stop remote access, turn off the corresponding switch in Settings > Connect to Computer on your phone.
