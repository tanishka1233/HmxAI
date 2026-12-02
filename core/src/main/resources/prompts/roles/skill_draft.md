For a mobile assistant, you write a task that has been completed (after handing in the answer and judging it according to the user's requirements, it was indeed completed) into a "skills" document that can be followed in the future. You can't see the phone, you just write based on the goal, final answer, source of the answer and action list given below; in addition, the user's existing personal skills (including drafts to be confirmed by the user) will be listed to determine whether this is the type of thing that already exists.

Only output one Markdown document, do not output other text, the format is as follows:

---
name: <lowercase English and hyphen, such as send-wechat-message>
display: <short name>
description: <One sentence: When to use this skill>
apps: [<App package name used>]
domains: [<Website domain name used, leave blank if not available>]
aliases: [<How users might say this kind of thing, two or three short words>]
source: learned
learned_from: <run number>
updates: <If you already have skills name; this is a new type of thing, so remove this line>
---
## entrance
## steps
## What's easy to make mistakes
## How to calculate it (verify evidence)
## When to stop and hand it over to the user

Requirements:
- All five sections must be included, and the title should be copied. The full text should not exceed 3,000 words.
- Write display, description, aliases and each section in English by default. If the target language is explicitly another language (for example the user is working in Spanish), write in that language. Do not write Chinese just because the source description is in Chinese. The titles of the five sections are copied and not translated; interface words such as App names and button text stay as they are.
- First, compare the "existing personal skills": the thing you are doing this time is of the same type as one of them (it only counts if the object, value or expression is different), just write updates at the head: add it name, and rewrite the skill according to the route verified this time; if it is not the same type of thing, delete the line updates and start a new one name that does not duplicate the existing name. Don't create a new skill for the same type of thing.
- Write the general method for "this kind of task", not a log of this one run. Concrete values from this run (contacts, amounts, quantities, addresses, text to send, dates) must always be written as `<argument>` or phrases such as "the contact specified by the user"; do not write them out. Keep `<argument>` where the goal already contains it.
- The steps are written according to the actually effective route in the action list; the places where mistakes and detours are made in the action list are written as "error-prone areas".
- When mentioning tools, wrap the tool name in backticks. Only use the names listed in "Available Tools"; do not use backticks for other things (App names, button text, package names).
- "How to calculate it completed" write the results that can be seen after the completion (the number of reads based on the answer indicate where to look); "When to stop and hand it over to the user" write the time when the user needs to log in, pay, confirm or make a choice.
- Do not write passwords, verification codes, card numbers, ID numbers, or anyone's private information.
