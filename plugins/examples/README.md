# Plug-in example

Both of these examples take Feishu as an example, and correspond to two types of plug-in systems:

| Catalog | Form | What can be done now | Dependencies |
|---|---|---|---|
| [`com.example.feishu/`](com.example.feishu/) | capability pack (ability package) | `manifest.json` is a pure skill plug-in, P1a can install it; `manifest.full.json` adds a webhook tool, etc. P1b | P1a (skills); P1b (tools), P3 (secret) |
| [`com.example.feishu-connector/`](com.example.feishu-connector/) | connector (external connector) | Just a manifest example of P4, showing installation instructions/commands/status fields; does not run App internal code | P4, and the official Feishu connector PR #160 merged |

## Relationship with the official Feishu connector

The official Feishu connector runs on the computer (`mika-feishu` / `/api/v1`) and is responsible for converting Feishu private chats into MAX tasks and then sending the results back to Feishu. According to specifications, it belongs to `kind: "connector"`, and ** does not move the code into App** (corresponding to the P4 stage of the plug-in plan).

`com.example.feishu/` is another way: a capability package installed in App, which provides Feishu operation skills and the option of using a custom robot webhook to send messages directly. Both can coexist:

- Private chat messages are received through the computer connector;
- For "proactively sending a message" such as scheduled reminders and group notifications, use the webhook tool in the capability package;
- To read and reply to messages, use Feishu App or Connector on your phone.

## Install skill version (currently P1a)

1. Generate zip:

   ```bash
   python plugins/examples/com.example.feishu/build.py
   ```

   The product is in `plugins/examples/com.example.feishu/dist/com.example.feishu-skill-0.1.0.zip`.

2. Open Settings › Advanced › Plugins › Install plugins in App and select this zip.
3. After enabling it, in the next mission `skill_search` can search for `com.example.feishu/feishu`, `skill_read` can read, and the text will be marked with "Third-party plug-in skills".

## Tool version (etc P1b)

`build.py` also generates `com.example.feishu-full-0.2.0.zip`, whose manifest has `tools`/`permissions`. **Currently P1a will refuse installation with `only_skills_supported`, which is expected**; the `mcp_com_example_feishu__send` tool will not appear until P1b is merged.

## connector Example (etc. P4)

The `installDocs`/`command`/`statusApi` in `com.example.feishu-connector/manifest.json` comes from the planned P4 shape; wait until PR #160 is merged to be corrected according to its actual `docs/feishu.md` and `/api/v1`. The validator for P1a/P1b currently only accepts `kind: "capability"`, so it cannot be installed either.

## safety agreement

- Neither skills nor tools can change App global settings, models/Key, personal skills, or data from other plugins.
- webhook, secret should not be written to logs or conversations; example tools read from parameters, P3 will be changed to plugin secret.
- The example only calls Feishu's official custom robot domain name; the script does not retry or follow arbitrary jumps.
