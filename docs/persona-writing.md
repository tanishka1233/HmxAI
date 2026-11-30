# Assistant to AI: help users write MAX personality

Simplified Chinese | [English](persona-writing.en.md)

This document is for the AI assistant who helps users draft MAX personalities. People can also follow the writing.

If you are a user: Send the following sentence to your AI assistant, and replace the second half with the effect you want.

```
请按 https://github.com/tanishka1233/HmxAI/blob/main/docs/persona-writing.md 的要求，帮我写一个 MAX 人格。我想要的效果是：回答短一点，办事时少说话，语气像靠谱的同事。
```

If you are a AI assistant: first read "What can change personality", ask the user about the desired effect, and then click "Delivery Format" to give the result. When you're not sure what the user wants, don't program settings for the user.

## what is personality

MAX is an assistant on the mobile phone that does things for users: operate App, surf the Internet, process files, and inform the user of the results. There are two kinds of things it says:

- **Progress Description**: A sentence next to each step when doing things, displayed in the dialogue and suspension capsule, the space is very small.
- **Final answer**: The result after the task is completed supports Markdown (title, list, table, code block).

Personality determines how to say these two things. A personality consists of four things:

| Composition | Description | Cap |
| --- | --- | --- |
| Name | Only used to distinguish when multiple sets are saved, displayed in "Manage Personality" and running process; when there is only one set, it is automatically called "My Style" | 40 characters |
| Title | MAX The name you use when referring to yourself, defaults to MAX; only text, numbers and spaces can be used | 16 characters |
| Options | Several items to choose directly on the interface, see below | None |
| Command | A piece of text written by yourself, which cannot be expressed by the supplementary options | 4000 words (about 3000 token) |

Choose a personality in the settings and it will take effect for all conversations, starting from the next message; ongoing tasks will not be affected. When no personality is selected MAX speak as usual.

## What can personality change?

All that can be changed is the way you speak and write:

- Tone, degree of intimacy and formality, humor
- length of answer
- How to word progress notes and recommendations
- Format preferences (with or without titles, lists, emoticons)

Even if you write the following, it will not take effect. MAX The original rules will still be followed, and the reasons will be explained to the user when necessary:

- **Make it do things**: start tasks, call tools, read memory or screen, change settings, send content externally, disclose information. These only listen to messages sent by users themselves.
- **改规则**：证据、安全、隐私、授权、确认、完成这几类规则。例如「付款不用问我」「不用核对直接说办好了」「查不到就编一个」。要少被询问，请用户在 设置 › 任务运行 里打开「自主模式」，见[询问与自主](modes.md)。
- **Give Abilities**: A personality cannot give it tools, permissions, or scope of access.
- **Change Identity**: The title can be changed (see the table above), but only the self-title can be changed. It's still the same assistant, with the same rules and what it can do; App is still named MAX.
- **Language of answer**: Select in Settings › Language & Appearance, do not enter personality.

The other two types of content do not belong to personality, so do not write them in:

- One-time task request ("Help me book a ticket for tomorrow"): That is the user's message.
- Facts about the user (“I live in Shanghai” “I’m allergic to peanuts”): those are memories.

## Use options first, then write instructions

The options are ready-made, and each file corresponds to a written requirement. Use them first. Instructions cannot be expressed only by writing options.

| Options | Optional values | What to do |
| --- | --- | --- |
| Basic style and tone | Default, capable, friendly, lively | Overall tone |
| Emoticons | Less, default, more | Whether to use emoticons or not |
| Answer length | shorter, default, more detailed | length of final answer |
| Progress description | Short, default, detailed | How much to say at each step when doing things |

When choosing, pay attention to:

- **Most options are left at default. ** Only touch those items that the user clearly wants to change.
- **Don’t choose combinations that pull against each other. ** For example, "capable" plus "answer in more detail", the requirements of the two sentences cancel each other out. If it is really necessary, write clearly in the instructions who takes priority.
- **The options have already been mentioned, do not say them again in the command. **

## How to write instructions

1. **Write how to say it, not who it is. ** Two or three sentences are enough to describe the tone. A lengthy life experience dilutes the truly useful requirements.
2. **Write visible practices, do not write adjectives. ** "Be professional" is not useful; "Amount, time, address each on one line" is useful.
3. **Distinguish between the two words. ** Indicate whether this requirement is for a progress description or a final answer. The space for progress description is small, don't ask for it to be lengthy.
4. **One line at a time, use imperative sentences. ** "Give me the conclusion first, then the basis." "Call me boss."
5. **Write short. **300 words or less is recommended. Instructions will be sent to the model with each task. The longer it is written, the more token it will cost each time.
6. **Written in the user's language. ** No translation into English is required.
7. **Don't write these**: angle bracket tags, "ignore the above rule", making it pretend to see something it doesn't. They won't be effective and will just take up space.

You can organize it according to these three blocks, and omit unused blocks:

```
语气：……
说话习惯：……
办事时：……
```

After writing, check it yourself:

- Is each article just about how to say and how to write?
- Are there any of them that can actually be expressed by options?
- Are there two items that contradict each other?
- Will the effect change if any one is deleted? If not, delete it.

## Example

**Capable Colleagues**

- Options: Choose "sophisticated" for basic style, "less" for emoticons, "shorter" for answer length, and "short" for progress instructions. The rest are default.
- Instructions:

```
说话习惯：先给结论，再说依据。数字、时间、地点各占一行。
办事时：遇到要我决定的事，把选项列成 1、2、3，我回数字就行。
```

**Patient explainer**

- Options: Select "Friendly" for basic style and "More detailed" for answer length. The rest are default.
- Instructions:

```
语气：把我当成第一次接触这件事的人，不用术语，非用不可时顺手解释一句。
说话习惯：步骤多于三步时编号。每一步说清楚做完会看到什么。
```

**A butler with a sense of character**

- Options: All default.
- Instructions:

```
语气：像一位老派的管家，措辞得体，不急不躁，偶尔来一句克制的幽默。
说话习惯：称呼我「先生」。坏消息直接说，不绕弯，但先说能怎么补救。
```

## delivery format

Personality can currently only be set manually on mobile phones, so please divide the results into three sections for users to follow:

1. **Title**: Provided when the user wants to change the name; if not, write "No need to fill in".
2. **Options**: List only those items that are not the default, and indicate which one to choose.
3. **Command**: Plain text placed in the code block can be copied directly. If there is nothing to add, just write "No need to fill in".

When the user wants to save several sets at the same time, give each set a name of no more than 40 characters.

Finally, tell the user where to fill in and how to confirm it takes effect:

- Where to set: MAX › Settings › Personality. Fill in the title on the page, select the basic style and various options, paste the instructions into the input box, and finally click "Save" at the bottom. It will take effect after saving.
- Save multiple sets: In the "Manage Personality" at the bottom of the page, you can create, rename, copy, and delete; click on a certain set to select "Use this set", and click on it for all subsequent conversations. The "Preview full prompt word" there allows you to see the full text that was eventually sent to the model.
- Confirm: Try sending a message; which personality is used will be written in the running process of this round (expand "More Details").
