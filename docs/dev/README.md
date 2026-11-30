# Development documentation

Simplified Chinese | [English](README.en.md)

写给想读代码、改代码、补知识的人。怎么构建、怎么提 PR，先看[贡献指南](../../.github/CONTRIBUTING.zh-CN.md)。用户文档在[上一级](../README.md)。

## Read first

| Documentation | What to say |
| --- | --- |
| [architecture.md](architecture.md) | The overall structure written according to the current status of the code, with class name and file path: main loop, tools, mobile operation, browser, sandbox, computer connection, knowledge and skills |
| [roadmap.md](roadmap.md) | Completed, Next, Known Issues, and Suspended |

## Write about knowledge and skills

| Documentation | What to say |
| --- | --- |
| [knowledge-format.md](knowledge-format.md) ([English](knowledge-format.en.md)) | Format of built-in App knowledge (`APP.md`), website knowledge (`SITE.md`) and skills (`SKILL.md`) |
| [skill-scripts.md](skill-scripts.md) | How to place the scripts that come with knowledge and skills and how to run them in the sandbox |

## Special topic description and verification record

| Documentation | What to say |
| --- | --- |
| [sms-login.md](sms-login.md) | User controllable SMS verification code login, permissions and privacy boundaries |
| [app-access.md](app-access.md) | Application access rules, active sharing authorization and restriction boundaries of standard mobile tools |
| [foldables.md](foldables.md) | Folding screen layout rules, hinge avoidance, state continuity and equipment acceptance |
| [persona.md](persona.md) | Personality (nameable custom command): prompt word location, storage, dialogue binding and safety boundaries |
| [account-signin.md](account-signin.md) | The design of logging in to the model service provider with an account (leaving Key blank), and the parts that are clearly not to be done |
| [chatgpt-signin-check.md](chatgpt-signin-check.md) | Before using the mobile phone, use App on the computer to go through the same set of codes "Use ChatGPT to log in" |
| [remote-device-access-check.md](remote-device-access-check.md) | Verification records of remote screen lighting and unlocking |
| [personal-agent.md](personal-agent.md) | Long-term personal master session, independent task delegation and result reflow |
| [remote-mcp.md](remote-mcp.md) | Deployment, mobile phone authentication and disconnection semantics of self-hosted remote CLI / MCP |
| [teach-mika.md](teach-mika.md) | Manual demonstration of how to harvest knowledge-based skills to be confirmed |
| [anywhere.md](anywhere.md) | Read-only Web Mobile endpoint of the console: Contracts for conversation and runtime, security boundaries, known limitations, and verification |

## Development documentation elsewhere in the repository

- [`eval/README.md`](../../eval/README.md): Real device evaluation.
- [`tools/sandbox/README.md`](../../tools/sandbox/README.md): Reconstruction of sandbox native programs and built-in running environment.

Development documents are currently only available in Chinese except for knowledge format.
