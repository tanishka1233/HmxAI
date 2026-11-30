# Teach MAX: and the demonstration will be automatically summarized into skills.

Date:2026-11-22
Status: Pending approval

## Intention and why

When a user teaches MAX one thing, what he expects is "I will do it again, and it will learn and summarize the skills on its own." The current actual experience is: the demonstration is over → the page lists the recorded original steps one by one, and each step is equipped with two input boxes of "change to what" and "need explanation" → the user clicks "Generate" → then search in the draft box of memory. The page is bare TextField with buttons added, like a debugging tool.

More fundamentally, the summary is wrong. What was recorded is "what people do": go back to the desktop, find the icon and click App, open the browser, click on the address bar, enter, and click search. These are just mechanical actions that people have to do, not knowledge; MAX can directly start App, directly open links or search results. What is really worth remembering is: which entrance to enter from, which button to click, what to fill in, how to calculate the completion, and when to stop and ask. The current model draft is not informed of this difference, and the original draft is copied point by point, so in summary, it is still a "human operation video".

## target

1. The demonstration will be automatically sorted out after the demonstration, and the user no longer needs to click "Generate".
2. The sorting results are directly presented in the form of finished products: structured, readable, and receptive; manual mechanical steps are omitted, and the direct method is written as MAX.
3. The entire process of teaching MAX is redone at the product level: introduction, demonstration, sorting, summary, and learned.
4. Structured skills (native organization + clear instructions) can still be given when there is no model, and there is no need to return to the original step list.

## non-target

- The specific text entered in the demonstration is not saved (passwords, verification codes, and search terms are not recorded); the skills are written as parameterized steps, and the specific content is provided by the request during execution.
- No screenshots/screen recordings are taken; the summary is only based on step text, package name, and interface name.
- The pipeline of "self-learning from completed tasks" will not be changed, and the skill execution and adoption mechanism will not be changed.
- Do not automatically accept: The summary is shown to the user first, and is activated after clicking to accept.
- The `TeachPhase` enumeration value name is not changed (compatible with old sessions), only the semantics and interface are changed.

## Counter target

- Write artificial mechanical actions into skills ("Return to the desktop → click the icon → click the address bar → enter → click search").
- Make up entrances, links or content that were not used in the demonstration for "direct access".
- The step-by-step editor or "Generate" button appears on the summary page.
- Silent failure: no model, cleanup failure, 0 steps, process killed, must be clearly stated and allowed to start again.
- Brand special case: desktops and browsers are recognized according to system intent, and package names are not hard-coded.

## constraint

- Android General: Use `ACTION_MAIN + CATEGORY_HOME` to check the desktop package; the browser uses the default handler of `ACTION_VIEW` for prompts; recognition fails fail-open (no folding, no accidental deletion).
- The existing privacy standards remain unchanged: the password field will not be recorded, sensitive content will not be recorded, and the original text entered will not be saved.
- 12 language files are added/deleted simultaneously; `StringResourcesTest` must be green.
- Develop in the worktree branch and do not touch main; the version number will not be changed unless it is released.

## Plan

### 1. New process

```
Idle/Ready(介绍) → Recording ⇄ Paused → [结束] → Drafting(自动整理中)
  → Reviewing(总结好了) → [收下] → Saved(已学会)
                          ├─ [再示范一次] → 回介绍(带回目标)
                          └─ [不要]       → 丢弃
```

- At the end, you no longer stop at "checking items one by one", but immediately enter into sorting.
- Arrangement completed: the draft is stored in pending, and the summary page directly renders the skill text.
- Accept → Take the existing `PersonalSkills.approve` and become a trial skill; the Saved page clearly says "learned".
- Compilation failed, 0 steps, model unavailable: display the reason and "try again/restart" on the summary page, and do not return to the original step list.
- The process is killed: `Drafting` will be reorganized during recovery; `Reviewing` will be displayed directly if there are already drafts. If the draft has been saved last time but the session has not had time to be placed, press `learned_from=<traceId>` to retrieve the existing pending draft without re-generating it.

### 2. Step normalization (two layers)

**a) Machine folding (deterministic, core, single testable)**

- Steps on the launcher package (desktop Window, click icon Click, etc.) are not routed.
- 经由桌面进入/切换 App 的机械段,折叠成一条合成步骤:`启动 <App>` / `改用 <App>` / `回到 <App>`。
- The collapsed original steps are saved as a list of human words (such as "I clicked "Little Red Book" on the desktop"), which is only used on the summary page to display "N hand-only steps have been omitted" and is not written into skills.
- The desktop package collection comes from `PackageManager`; when it cannot be recognized fail-open, the entire section will be retained as it is and will not be deleted by mistake.
- The browser role (default `ACTION_VIEW` handler) is passed to the model as a hint to help identify the address bar/search process.

**b) Semantic rewriting (model)**

The input to the model becomes: goal + App and character + folded route + omitted manual steps. Rules are written into `teach_skill` Prompt words:

- To open App:, write "Start/Open <App>", do not write it back to the desktop, find the icon, and click.
- Web page: Write "Open <link>" or "Search <keyword> in <site>", do not write the address bar, enter, and click search; the link/keyword demonstration is not saved, write the content provided by the request.
- Only write "Click "<control>" when you must click a specific control within App.
- Search/Form: Click input box + input + submit to combine one step "enter <content> and submit".
- Keep the decision points: entrance, specific buttons, options, criteria, and stop conditions; delete waiting, repeated scrolling, and meaningless returns.
- Follow the rules: Don’t make up entrances you didn’t reach, and don’t claim the test run was successful.

**c) No model**

This machine organizes and uses the folded route, and writes it into plain sentences according to the existing five sections; the summary page indicates "I did not pick up the model this time, and organized it according to the machine's rules", so as not to throw the original step list to the user.

### 3. Summary page

- Top: Skill name (display) and when to use it (description), one line "Organize according to MAX your own way, rather than replaying your operations."
- Folding prompt card (only when folding occurs): "N hand-only steps have been omitted", which can be expanded to see details.
- Text: Reuse `SkillReadingView` to render five sections (entrance/steps/error-prone areas/how to calculate it/when to stop and hand it over to the user) without displaying frontmatter.
- If there is no model, add a line of explanation above the text.
- Operation: accept (primary)/demonstrate again/don’t (minor, need to confirm).
- After accepting Saved page: "Learned "<Skill Name>"" + reply to the conversation / teach one more thing.

### 4. Other pages

- Introduction page: one-sentence description + target input + start demonstration; privacy description is put into a light-colored card (expandable), no longer a whole paragraph of text.
- Demonstration in progress and interruption: **Retain the existing implementation** (there are prompts at the top of the screen, pause/end/abandon), and the layout and copywriting will not be redone.
- Under preparation: progress description + abandonment.
- Interruption: description + continue/end/give up, using existing semantics.
- Suspension Capsule and Notification: The copy text is changed to "It's over when you're done, I will automatically sort it out", but the behavior remains unchanged.

### 5. Data and Compatibility

- `Drafting` = Under preparation, `Reviewing` = Summarized (draft already exists); the enumeration values will not be renamed.
- `TeachUi` Added `draft: PersonalSkill?`, `folded: List<String>`, `basic: Boolean`, `acceptedName: String?`.
- `TeachSession` Added `acceptedName: String? = null` (old JSON default compatible).
- Delete the runtime public entries related to item-by-item editing/generation (`generate`/`annotate`/`remove`) and the corresponding UI; data model fields remain compatible.

### 6. Acceptance

- Real machine demonstration "Open Little Red Book → Search for decoration → Open the first item → Collection": To summarize, the first step is to "Start Little Red Book", which does not include "Desktop/Icon"; the search is a direct step; the collection is saved; it can be seen and accepted in the skill list.
- Demonstrate a webpage operation on a real machine (with model): the summary is written as "Open/Search", excluding the address bar steps.
- No model: still get structured skills, the page has "local organization" description.
- 0 steps, sorting failed, process killed during sorting: all have clear status and can be retried/restarted.
- `:app:testDebugUnitTest` is related to androidTest which is all green; i18n which is all green.

## test

- core Single test: `TeachRouteTest` (desktop folding, switching midway, recognition failure fail-open, empty track, browser role), `TeachDraftTest` (request including direct rules and folding list, assemble not including desktop and reserved caveats).
- UI Test: Five sections of summary page rendering and folding prompts, accept/demonstrate again/no callback, no model description, learned page, introduction page start callback.
- Real machine E2E: above acceptance; regression `:app:testDebugUnitTest` + correlation androidTest; not doing full quantity connectedAndroidTest.

## Decision(2026-11-22 confirmed)

1. **The input text will not be entered**: Confirmed. The content input in the demonstration is usually just an example, and the skills are summarized according to a general route (enter the content the user wants to check / open the link given by the user); in the future, if a certain type of skill really requires the reproduction of fixed content, it will be discussed separately.
2. **Accept still manually**: Confirmed. The summary is shown to the user first, and then they can be enabled by clicking "Accept this skill".
3. **No changes during demonstration**: Confirmed (2026-11-22). Now there is a prompt at the top of the screen during the demonstration. This mechanism and page are enough. Keep the status quo; only the introduction, sorting, summary, and learned have been redone.
