# How to choose language

There is no "language switch" layer in the plug-in: **You can say the language you want to translate into in the conversation**, and MAX passes it as a parameter to `translate`.
So it can be translated in any language, not limited to the ones in the list.

## How to say

| If you want | just say | MAX passed |
|---|---|---|
| 默认中文 | 「翻译这页」 | `target: 简体中文` |
| 繁体 | 「翻成繁体」/「转成台湾用语」 | `target: 繁體中文（台灣用語）` |
| English | "Translated into English" | `target: English` |
| 日文 | 「翻成日文」 | `target: 日本語` |
| Korean | "This page is translated into Korean" | `target: 한국어` |
| 其他任何语言 | 「翻成德语/法语/越南语/阿拉伯语…」 | `target: 德语` 等，用中文说也行，用原文拼写也行 |

## What does "Translate this page" translate to by default?

默认 **简体中文**。想改成别的默认，在 [设置 → 环境变量](minis://settings/environments) 里新建：

| Variable | Function | Example |
|---|---|---|
| `MIKA_TRANSLATE_TARGET` | 默认目标语言 | `繁體中文`、`English`、`日本語` |

After setting it, if you say "translate this page", it will be based on this language; if the language is clearly mentioned in the dialogue, the language will still prevail.

## Turn the same page in two languages

Just say it directly: "First translate the Chinese, and then give me the English copy" - MAX will translate the same page twice `translate`, using the same text both times.

## What language is the original text in?

Leave it alone. `translate` will make your own judgment; if you are worried, you can add "The original text is Japanese", MAX will be passed in as `source`,
The restoration of terminology and proper nouns will be more accurate.

## bilingual comparison

If you want the original text and the translation to be side by side, say "show them to me." MAX will list the original text and translation of each paragraph in pairs instead of just the translation.
(Only the translation is given by default - what the user wants is to understand, not to practice translation.)
