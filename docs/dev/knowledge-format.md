# Format with built-in knowledge and skills

Simplified Chinese | [English](knowledge-format.en.md)

Knowledge and skills are released with `core/src/main/resources/` and placed in `knowledge/apps/`, `knowledge/sites/`, `skills/` under `core/src/main/resources/`; the user's own personal skills are drafted by MAX through self-study on the mobile phone; App knowledge will also be supplemented by self-study on the mobile phone. The supplement is a list of only facts (each "- ” at the beginning), it also only writes facts, not practices and regulations, and is attached after the built-in APP.md (see `docs/dev/architecture.md` "Knowledge and Skills").

Three types of files, each responsible for one thing:

| File | Whatever | Whatever |
|---|---|---|
| `knowledge/apps/<id>/APP.md` | What is this App, how is the interface organized, what functions are there, what can be seen | Behavior regulations, methods of doing things |
| `knowledge/sites/<主域名>/SITE.md` | 这个网站是什么、页面和网址怎么组织、有哪些功能、公开接口 | 行为规定、做事方法 |
| `skills/<id>/SKILL.md` | How to do one type of thing (reusable method, can cross App/ websites) | Specialized practices of a certain industry or category |

## Common requirements

- **Just write facts**. Authorization, confirmation, stop conditions, "don't make it up" and "leave it to the user" and other regulations belong to the general standards and approval level and are not written in the knowledge.
- **Write in MAX’s own words**. Do not use these format words: "this batch", "evidence", "general provisions", "channel", "scope/stops/features".
- **说明不引用技能**。技能可以点名 App/网站(`app:<id>`、`site:<域名>`),App/网站说明里不出现「按 XX 技能」。
- **Phenomena is written as phenomenon**. "The "Takeout" in the homepage grid and the "Takeout" on the bottom label are two entrances. The former enters the takeout channel," rather than "Don't click on the bottom label."
- When talking about interface, we talk about "interface", "page", "entry" and "button", but not "looking at the screen".
- The main text should not exceed 2500 words; large sections of information (site name code table, URL format, search syntax) should be placed in `references/`, and clearly indicate when to read which attachment in the main text.
- Keep facts such as package names, domain names, URLs, interface addresses, and field names as they are; it is better not to write down uncertain facts.

## APP.md

```markdown
---
name: bilibili                     # 目录名,小写字母数字连字符
display: 哔哩哔哩
description: 视频、直播与动态(不超过 60 字,说这个 App 能做什么)
packages: ["tv.danmaku.bili", "com.bilibili.app.in"]
package_aliases: ["国际版 | com.bilibili.app.in"]     # 可选:某个叫法对应哪个包
aliases: ["B站", "哔哩哔哩"]
sites: ["bilibili.com"]            # 可选:对应的网站知识
open: 哔哩哔哩                       # 打开 App 时用的名字
pace: careful                      # 可选:这个 App 限制操作快慢(操作太快、看得太多会被拦、要验证或退出登录)
links: ["首页 | bilibili://... | tv.danmaku.bili"]       # 可选
---
## 是什么
一两句:这个 App 提供什么服务,有几个独立的包时各是什么。

## 界面
主要页面、底部标签、搜索入口、常用功能在哪个位置。

## 功能
- **功能名**:从哪进去;要不要登录;能看到哪些信息(价格、状态、字段)。

## 常用流程
可选:几步就能说清、经常被要求做的一件事(发朋友圈、转账、搜某类内容)。步骤少就写在正文;步骤多、要对照具体菜单名时,把步骤放 `references/` 附件,正文里写清什么时候去读哪个附件。没有就不写这一节。

## 已知现象
容易混的入口、常见弹窗、加载或刷新上的特点。没有就不写这一节。
```

## SITE.md

```markdown
---
name: bilibili.com                  # 主域名
display: 哔哩哔哩
description: 视频、搜索与用户主页
domains: ["bilibili.com", "b23.tv"]
aliases: ["B站", "bilibili"]
apps: ["bilibili"]                   # 可选:对应的 App 知识
open: bilibili.com                  # 打开时用的网址
mode: desktop                      # desktop / mobile:用哪种页面
pace: careful                      # 可选:这个网站限制浏览快慢(看得太快、太多会被拦)
links: ["..."]                     # 可选
---
## 是什么

## 页面与网址
主要页面、网址的写法(带参数的格式)、搜索入口。

## 功能
- **功能名**:在哪个页面;要不要登录;能看到哪些信息。

## 接口
可选:公开接口的地址、参数、返回格式。

## 已知现象
可选。
```

`pace` is a fact of this website, not a rule for the model: you can only write `careful`, which means that this website limits the browsing speed of a visitor (turning pages, clicking on details too quickly or too many will be blocked and requires verification); if you don't write it, there is no such restriction. I wrote a website called `careful`. MAX pauses longer before changing pages on the same website (about 10-22 seconds, the more you look at it, the longer it takes, up to 30 seconds), but by default there is no limit on how many pages you can read in a task (stopping hard to ask someone will make tasks such as reading and summarizing and tasks with no one around you unfinished; the page limit mechanism is still there, and `PagePacing.Limits.pageCap` will only take effect after a value is given). Verification during build: App and the website can be written (skills cannot be written), but the value is written incorrectly and the build fails.

App's `pace` is the same fact: `careful`'s App is written to limit the speed of an account's operation (clicking too fast or scrolling too much will result in being blocked, requiring verification, or even logging out). MAX Recognize it by the package name in this App (any one in `packages` counts), pause longer before each step (about 2.5-5 seconds for a new screen, press the number of words on this screen plus a reading time, at most 15 seconds; continue to do about 1-2 seconds on the same screen seconds), occasionally swipe down a little while staying, and typing becomes slower; by default, there is no limit on how many screens can be changed in a task (the mechanism of upper limit of the number of screens is still there, and it will only take effect after `AppPacing.screenCap` is given a value). None of these will be done when "Fast" is selected for the operating rhythm in the settings.

There can be `scripts/` in the website directory: site commands (.js with `/* mika-command` header) or sandbox scripts (listed in `scripts/manifest.json`).

## SKILL.md

The same format as self-study personal skills (see `prompts/roles/skill_draft.md`):

```markdown
---
name: pdf-text
display: 取 PDF 文字
description: 一句话:什么情况下用这份技能
aliases: ["读 PDF", "PDF 转文字"]
apps: []                           # 可选:用到的 App 知识名
sites: []                          # 可选:用到的网站知识名
---
## 入口
## 步骤
## 容易出错的地方
## 怎样算办成(核实证据)
## 什么时候停下交给用户
```

The skill is about how to do "this kind of thing", regardless of industry or category; you can bring `references/` attachments and `scripts/` scripts.

## Retention and removal of header fields

Remove: `risk`, `status`, `updated`, `verified_on` (metadata not used at runtime).
`terms` is only reserved for skills; App and websites rely on `aliases`.

## Agent How to use these files

Knowledge (App, website) and skills each have a pair of "find/read" tools:

| Tools | What to look for | Parameters |
|---|---|---|
| `knowledge_search` | App and website knowledge, up to 10 items `{name, display, kind, description}` | `query`; optional `kind`(`app` / `site`) |
| `knowledge_read` | 读一份 App 或网站知识,或它的附件 | `name`(可写成 `app:<id>`、`site:<域名>`);可选 `file_path`(`references/` 里的附件) |
| `skill_search` | Skills, built-in and user's personal skills are checked together, up to 10 items | `query` |
| `skill_read` | Read the full text of a skill, or its attachment | `name` (can be written as `skill:<id>`, personal skill `personal:<id>`); optional `file_path` |

- When you enter a certain App or website, its knowledge text has been automatically given to the model. `knowledge_read` is mainly used to read attachments or read App/ websites that have not yet been entered.
- The results of `knowledge_read`, `skill_read` will list runnable scripts and their `scriptSource`; use `run_bundled_script`(`source`, `script`, `args`) to run in the sandbox, see `docs/dev/skill-scripts.md`.
- The site command of the website is run by name with `web_run_site_command`, which is read-only like `web_evaluate_js`.
- The tool name appearing in the knowledge, skills, and prompt words must be the currently registered tool and will be checked by the test.

