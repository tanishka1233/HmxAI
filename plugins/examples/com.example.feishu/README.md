# Feishu Message (example of capability package)

```
manifest.json         P1a：只带技能，可以直接安装
manifest.full.json    P1b：加 send 工具（webhook），当前会以 only_skills_supported 拒绝
skills/feishu/SKILL.md
scripts/send.py       工具脚本：POST 到飞书自定义机器人 webhook
build.py              打 zip（只用 Python 标准库）
```

## build

```bash
python plugins/examples/com.example.feishu/build.py
# 只打技能版:
python plugins/examples/com.example.feishu/build.py --only skill
```

zip entries are uniformly used as `/`, including only manifest, `skills/` and (tool version) `scripts/`.

## Post-installation behavior

### P1a (skill)

- The plug-in skill name is `com.example.feishu/feishu`, `skill_read` can be written `plugin:com.example.feishu/feishu`.
- After deactivating the plug-in, it will not be found in the next mission; uninstalling it will delete the skill.

### P1b (Tools)

- The `send` in manifest changes to `mcp_com_example_feishu__send`, and the risk presses `external` to go through the existing approval.
- Script convention: The parameter JSON is written by P1b to the temporary file pointed to by `MIKA_PLUGIN_ARGS`, and the last line of the script outputs JSON.
- You cannot connect to the Internet without `network` permission; if you have permission, use the global proxy of MAX.

### P3（secret）

- Formal usage is to put webhook/secret into the plugin settings (`secrets.bin`) and the script to read from `MIKA_PLUGIN_SECRETS` instead of putting webhook in the tool parameters every time. The current way of writing parameters is just the transition of the P1b stage.

## Manual verification tool script

```bash
echo '{"webhook":"https://open.feishu.cn/open-apis/bot/v2/hook/xxx","text":"来自 MAX 的测试"}' \
  | python plugins/examples/com.example.feishu/scripts/send.py
```

Real webhook will actually send a message; confirm the target and content first. The script does not print webhook/secret and the last line on failure is `{"ok": false, "error": ...}`.
