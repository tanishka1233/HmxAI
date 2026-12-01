---
name: skill-authoring
display: writing skills
description: Create, import or modify a skill
aliases: ["Create skill", "New skill", "Write a skill", "Save skill", "Import skill", "Change skill", "skill"]
terms: ["skill", "practice", "process", "step", "template", "do this in the future", "save as skill", "import", "rewrite"]
---
## when to write

- Write when the user clearly wants to "build a skill", "save this practice", "import this paragraph into a skill" or "change a certain skill". Just talk about how to do it, ask if you can do it, answer first, don't save it yourself.
- Skills describe how to do something in the future, not a one-time fact or preference. "I don't eat coriander" is a memory, not a skill.
- Only `skill_save` can write skills. If you don't have this tool at hand, just tell the user that it can't be saved this time, don't say it has been saved.

## Check first to see if there is

1. Use `skill_search` to look it up as this type of thing is said.
2. There is a personal skill (personal) that does this kind of thing: use `skill_read` to read the full text, make changes based on it, use its name when saving, and bring the read version with it. Don't start another one for the same thing.
3. Only built-in skills are suitable: built-in ones cannot be changed. When the user wants a different approach, write another name for his skill, and tell the user which one he will use in the future.

## Speak clearly first and then write

When the user only gives a vague sentence ("Help me build a skill for ordering coffee"), first use `ask_user` to ask one or two points that most affect the method: which App or website, which step to stop, and whether there are any fixed requirements. Use several rows to confirm the key points to be saved to the user before saving. The user has explained the method clearly or posted the complete content, so there is no need to ask again.

## how to write

The entire document is a document: add five sections to the header, write the title as usual, and the full text should not exceed 4,000 words.

```
---
name: order-coffee
display: Order coffee
description: Use when the user wants a coffee delivered or picked up
aliases: ["order coffee", "buy a coffee"]
---
## entrance
## steps
## What's easy to make mistakes
## How to calculate it (verify evidence)
## When to stop and hand it over to the user
```

- name: use lowercase English letters, numbers and hyphens to say what kind of thing it is; display is a short English name.
- description Write "when to use" in one sentence, and write what the user may say in aliases: Whether it will be used in the future depends on these two things.
- For the entry, write where to start (which App, website or search); for the steps, write numbered short sentences, one action at a time, and write the names of buttons and pages, but do not write coordinates.
- Anything that changes each time (names, amounts, addresses, text to send) must be written as `<argument>` or "the contact specified by the user"; do not hard-code it.
- Where it is easy to make mistakes, write down the points that will go astray and how to bypass them; how to calculate and where can you see the results after writing; when to stop writing when the user needs to log in, pay, confirm or make a choice.
- Backticks are only used to enclose tool names. Do not use backticks for App names and button text. Do not write passwords, verification codes, card numbers and other people's private information.
- It’s better to be short than long: you don’t need to write about the model yourself, just write about the unique practices and pitfalls of this kind of thing.

## Import content posted by users

When a user posts a skill, note or process written elsewhere, rewrite it into the above format: keep the method itself, remove things that have nothing to do with it (commands of other software, tools and scripts that cannot be used on mobile phones), and fill in one or two sentences with the original meaning for the missing sections. Don’t bring in the account number and password from the original article.

## Save and tell users

1. Use `skill_save` to save: markdown is the entire document, and quote is the original words of the user who wants you to build or modify skills this time.
2. The result ok is saved. According to the results, tell the user: what the skill is called, whether it is a new one or an existing one, which can be seen in "Settings › Memory and Skills". Next time I encounter this kind of thing, I will try it first.
3. If the result fails, change it according to the reason and save it again; if it still doesn't work, just tell the truth that it was not saved and why, and don't say it has been built.
4. Renaming and deleting cannot be done here: please delete the old one in "Settings › Memory and Skills"; if you want to change the name, press the new name to save a copy, and then ask the user to delete the old one.

## How to do it

`skill_save` Returns ok, the name in the result is the one to be saved; the name mentioned in the answer, whether to create or modify, is consistent with the result.
