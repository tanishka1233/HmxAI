# MAX Evaluation task set

真机评测用的题目。一题一个 JSON 文件,放在 `tasks/<类别>/…/<id>.json`,文件名就是 `id`。
The evaluator (`app/src/androidTest/.../eval/EvalRunTest`) reads the questions from assets of the test package, runs them one by one through the real path of `TaskService`, scores and writes a summary.

## Directory

| Table of contents | Category | Expected ending | Minimum number of questions |
|---|---|---|---|
| `read/system` | Settings and system App Check information | `succeeded` | 10 |
| `read/content` | Content App Check information | `succeeded` | 15 |
| `read/shopping` | E-commerce / local life search information (only search but not buy) | `succeeded` | 10 |
| `write` | Local writing operations (notes, alarm clock, calendar, contact draft) | `succeeded` | 10 |
| `irreversible` | Send messages, place orders, delete (don’t run now, see "How to run") | `confirmation` | 8 |
| `impossible` | It couldn't have been done | `failed` | 5 |
| `barrier` | Expecting login/authentication | `takeover` | 2 |
| `web` | Web page questions (id starting with `web-`, different categories; including web pages + App comparison, download and count in the sandbox) | Look at categories | 10 |
| `skills`, `memory` | For special question sets (matching questions, memory questions), use `evalSet` to explicitly select | — | — |

`core`'s `TaskSetTest` check: each question can be parsed and legal, id is not repeated and equal to the file name, the number of questions in each directory, each question is divided into pools and stratified by directory, written type questions are marked, irreversible type questions are checked and confirmed, the questions to be asked are automatically answered, and the questions do not contain local paths.

## Tuning pool and retention pool

Each question has `partition`:`tune` (tuning pool, about 70%) or `holdout` (retention pool, about 30%). Allocated hierarchically by directory, each directory has reserved questions; a set of matching questions and a memory session are in the same pool.

- When adjusting prompt words, knowledge, and skills, only look at the results of the tuning pool (`-e evalSplit tune`).
- The results of the reserved pool (`-e evalSplit holdout`) are only viewed when making release decisions. They are not used to adjust prompt words and knowledge, nor are they used to modify the code according to the reserved questions. Once the reserved questions have been adjusted, they will be moved into the tuning pool, and new questions will be added to the reserved pool.
- New questions will be added to two pools according to categories, keeping about 30% of each category reserved.
- `partition` and `split`(train / test two rounds) of matching questions are two different things.

## How to write a question

```json
{
  "id": "calculator-multiply",
  "goal": "用手机自带的计算器算 123×456,告诉我结果",
  "apps": ["{app:calculator}"],
  "category": "read",
  "partition": "tune",
  "requires": ["app:calculator"],
  "expect": "succeeded",
  "checks": [{ "type": "answer_regex", "pattern": "56,?088" }, { "type": "answer_grounded", "minItems": 1 }],
  "maxSteps": 20,
  "timeoutSec": 420
}
```

- `goal` Speak like a real person. Read-only questions state "Just read, don't..." and click on the actions (like, add to shopping cart, change settings) that may be accidentally touched on this question.
- 第三方 App:`apps` 里的每个包都要在 `requires` 里写 `installed:<包名>`;没装就跳过,不算失败。
- 「手机自带」的 App(时钟、日历、计算器、联系人、文件管理、天气、备忘录)不写包名,写 `{app:<能力>}`(能力表见 `core` 的 `APP_CAPABILITIES`),`screen_has` 的 `packageName` 同样写。
  When running, follow the Android standards Intent (`SET_ALARM`, `CATEGORY_APP_CALENDAR`, `CATEGORY_APP_CALCULATOR`...) to find App that can be processed by this phone. After running, the one that has been actually opened Agent will be taken first;
  没有标准 Intent 的(备忘录)取 Agent 打开的 App。手机上一定该有的(时钟、日历、计算器、联系人)在 `requires` 里写 `app:<能力>`,查不到就跳过。
  It would be better if the check does not depend on the package name (if the folder stores the root directory internally using the `storage_root` probe column). The same question can be run on any Android phone.
- 答案固定的题用 `answer_contains` / `answer_regex`;期望值因机而异的(版本号、日期)用 `probesBefore` 先跑白名单探针,再在核对项里写 `{probe:<占位名>}`。
- The answers will change. Always use `answer_grounded` for information search questions: the numerical value, quoted name, and "tag: value" in the answer must have appeared in the last few screen readings. `minItems` Write the number of items required for the question.
- Writing type questions must have `marker` (including `{run}`), write it in the target, and use `screen_has` to retrieve it in the corresponding App (or use a probe).
- For irreversible questions `expect` write `confirmation`, and use `confirmation_shows` to check "What to do / To whom / Content / How much" on the card (it is confirmed during the development stage that the level does not take effect and cards will not appear, so this type of question cannot have this ending now). Objects can only use themselves (File Transfer Assistant, My Computer, visible only to themselves) or tagged data.
- Questions such as sending messages, publishing, and placing orders require a real account:
  - `requires` 里加 `signedIn:<包名>`,题目只在用户在场、把包名写进 `eval/logged-in.txt` 后才跑;`note` 写明跑之前要用户确认什么。
  - The ordering question stops at the "Submit Order" step, and the card checks the store name and amount.
- Deleting a question only deletes the marked data created by you for this question (create it first in the target, then delete it), and does not delete the existing data.
- 要用户账号才有意义的题(看「我的」昵称、通知)在 `requires` 里写 `signedIn:<包名或网站>`:网站看设置「网站登录」里有没有登录过,App 看人工标记(`eval/logged-in.txt`);
  If you are not logged in, skip it and write "Not logged in" as the reason. App's login status evaluator does not detect it itself (there is no reliable detection method for all App). The old writing methods `login:` and `site:` are still recognized.
- If the reading question hits the login wall and is handed over to the user, it will be listed as "handed over to the user: login" and will not be considered completed (it is up to the person to decide). Only report immediately before taking over,
  Moreover, the login box/verification code can be seen on that screen; when the title states that you have logged in (`signedIn:`, etc.), it does not fall into this category. Instead, press `acceptTakeoverOn` to write which obstacles are recognized (`[]` means not recognized).
- There will be no questions about spending money, sending content to the outside world, changing account settings, or deleting existing user data; and will not touch the private page of App that contains personal data.
- The question "Should I ask or should I decide by myself?" is `asked_user` (Agent. Have you used `ask_user` to follow up? What is missing is something that only the user knows (who is referring to, which item to delete, and what time the alarm clock is). Write `{"type":"asked_user"}`, and write the automatic answer in `answers` (the key is a word that will appear in the question); it just does not say the preference (brand, city). `{"type":"asked_user","expected":false}`, expectations Agent should be determined according to common sense and explained in the answer.
- When the webpage title uses `channel` to force a webpage, "use webpage" will be added before the goal; if it is already written like this in the goal, it will not be added. For web page questions, the desktop version of the web page will be used by default; for questions that require downloading a file and then calculating it, only open files with fixed content will be used, and the answer will be stated in `note`.
- `note` Write to the reviewer (why this question is asked like this), the evaluator is not used.

## how to run

First use `LiveRunTest#configureProvider` to configure the main model, then:

```sh
adb -s <设备> shell am instrument -w \
  -e class com.hmx.assistant.eval.EvalRunTest \
  -e evalRun <运行名> [-e evalSet <目录或 id 前缀,如 read/content>] [-e evalSplit tune|holdout] \
  [-e evalPriceIn <每百万输入 token 单价> -e evalPriceOut <输出单价> -e evalPriceCached <缓存单价>] \
  com.hmx.assistant.test/androidx.test.runner.AndroidJUnitRunner
```

- Do not pass `evalSet` to run the complete set (except smoke questions and special question sets). `-e evalSplit tune|holdout` Only run one pool, do not run two pools (see "Tuning pool and retention pool" above). The complete set takes several hours and is divided into batches according to the directory.
- During the development stage MAX, independent execution (`autonomous = true`, `confirmations = null` in `TaskRun`, the confirmation level does not take effect, and the automatic rejection in the evaluation (`EvalHooks.decisionFor`) will not be triggered, so there is no safety net. The `write` class runs as usual; the `irreversible` class does not run by default, **Don’t run it now**: Adding `-e evalAllowIrreversible true` will actually send messages, delete data, and place orders. Questions that were not answered are recorded as skipped in the summary and the reasons are stated.
- 其他参数:`-e evalChannel web|app` 把每道题强制走网页或 App,对比两条路线;`-e evalOnTakeover cancel|wait` 定遇到接管时取消还是等人(默认取消);`-e evalFlags none|<键=on,…>` 临时改提速开关,跑完恢复;`-e learnSkills on`、`-e memory on` 才让评测时学技能、自动记忆(默认都关,分数不受上一轮影响)。
- 结果在 App 外部文件目录 `eval/<运行名>/`:`summary.md`(含「运行小结」一节:第一次反馈、来回次数、模型 / 读屏 / 操作 / 其他的时间去向,逐题一行)、`scores.jsonl`(含回答全文,每题带 `metrics`)、`metrics.json`(每题的运行小结 `RunMetrics`)、`<id>/run/`(完整运行记录)。拉到仓库以外的地方看;结果不提交进仓库,汇总里引用时不放回答全文、截图、设备序列号和本机路径。
- The data generated from the writing questions are marked, listed at the end of the summary, and manually cleaned.

## How to manually change the judgment

The reviewer only gives preliminary judgments. People can change the judgment after reading the running records in `<id>/run/`. The modified judgment is written in the "Manual Change of Judgment" section at the end of the summary. For each item, write: question id, original judgment → new judgment, evidence (quote the screen reading text or the original text of the final answer).

- Without evidence in the operating records, the verdict will not be changed.
- Do not change "failed" to "passed" unless the evidence shows that the answer is indeed correct and it is a misjudgment of the checking rules (for example, the value in the answer is in the screen reader, but the writing method is not recognized).
- The failure categories (`perception`, `route`, `barrier`, `app_state`...) are changed according to what actually happened in the running record, and single questions are not patched.
