---
name: page-translate
description: Translate the foreign web page being viewed in the MAX browser into the language the user wants (default is Simplified Chinese, but can also be Traditional Chinese, English, Japanese, Korean or any other language). It is used when users say "translate this page", "what is written on this page, turn it over", "translate it into English", "convert it into traditional Chinese", "translate this foreign text". Also used to translate only a small section of text selected by the user.
---

# Page translation

Plugin `mika.translate` has been installed. The tool `plugin_mika_translate_translate` (the user is required to nod once when called for the first time in this task) is responsible for segmentation and translation.
The skill is only responsible for the step of "reading the page → turning → how to show it to the user".

## 1. Read the page first

Try them in order, stopping on the first one that succeeds:

1. **The user selected text** → Only flip the selected paragraph (step 2 directly transfers this paragraph, do not read the entire page).
2. `web_read_page` (`maxChars` set `30000`): Read the entire page of the current tag. When the text exceeds 30,000 words, use the returned `nextOffset` to continue reading.
3. `web_read_page` is not available (returns `background_read_unavailable` or `page_not_loaded`) → use `run_command` instead and pull HTML to get the text:
   ```
   curl -sL --max-time 30 "<页面网址>" | sed -e 's/<script[^>]*>.*<\/script>//g' -e 's/<[^>]*>/ /g' | tr -s ' \n' ' \n'
   ```
   Pages that require login status cannot get the main text this way, and directly tell the user "This page requires login. I can't turn it in the conversation, please post a paragraph."

Don’t use screenshots + picture-viewing routes: they’re slow and inaccurate.

## 2. Translation

First determine the target language - **If the user says it, follow what he said, if not, use Simplified Chinese**:

- 「翻译这页」「翻成中文」→ `target: 简体中文`
- 「翻成繁体」「转成台湾用语」→ `target: 繁體中文`
- 「译成英文 / 日文 / 韩语 / 德语…」→ 用他说的那个词原样传，`target: English` / `日本語` / `한국어` / `德语` 都行
- He wants two kinds at a time ("one each for Chinese and English") → transfer twice, the same text, `target` replace

Do not translate the language name into English before uploading it; upload it as the user says, and the script will normalize it by itself (simplified, traditional, Japanese, Korean, and English all have aliases,
Other languages are handed over to the model for recognition as they are). Simplified Chinese is used when the user does not mention the language and does not configure the default setting.

Calling `plugin_mika_translate_translate`:

- `text`: Page text, **pass the entire segment as it is** (you don’t need to cut it yourself, the plug-in will cut it into segments according to the natural boundaries, and call the interface one segment at a time).
- `target`: Fill in according to the rules of "Determine the target language first" above; leave it blank if the user does not say it (the script falls back to `MIKA_TRANSLATE_TARGET`, and then falls back to Simplified Chinese).
- `source`：能判断就填（`English`、`日本語`），判断不了留空。
- `style`: Generally left blank; if the user clearly wants a "literal translation", fill in `literal`, and if the user wants "smooth reading", fill in `polish`.

Only call it once in a task (twice when the user wants two languages). **Don't** split the text into many calls - the segmentation and current limiting are all done in the plug-in.

There are two types of returns:

- `mode: "translated"` → Use the `translation` field directly.
- `mode: "segments"` → It means that the user is not equipped with a translation interface. At this time **you translate it yourself**: press `n` to spell back the translation of each paragraph.
  The terminology and proper nouns are consistent, and the URLs, codes, and names in the original text remain unchanged. After reading, add this sentence at the end of your reply:
  "This time it is translated by the main model in the dialogue. If you want to make the page text without dialogue, faster and more economical, just follow the instructions of `translate_setup` to configure three environment variables."

Look at `error` when an error occurs:

- `api_failed` → Tell the user the HTTP status code and the original words of the server in `message` **as is** (mostly Key is invalid or the model name is wrong),
  Then ask him if he wants to reconfigure; don't retry the same mistake over and over again.
- `too_long` → The page is too long, use `web_read_page`'s `offset` paging instead, and read about 20,000 words at a time. After reading, continue reading the next page.
- `empty_text` → The text has not been read, go back to step one.

## 3. How to show it to users

What users want is to "understand this page", not a report. By default it gives:

1. In the first line, give a **one-sentence conclusion**: What is this page about (judge from the first paragraph of the text and the title, do not make up content that is not in the title).
2. Then give the translation according to the chapters/paragraphs of the original text. **Do not post the entire page for long pages (the text exceeds 3,000 words)**: Give "the complete translation of the first 3~5 paragraphs + a one-sentence summary of each section following",
   At the end, ask, "Which verse do you want me to translate completely?"
3. Short pages (within 3,000 words) can be posted in their entirety, retaining the subtitles and lists of the original text.
4. Glossary/Data/Date: **None of the numbers, URLs, codes, and product models in the original text shall be changed**.

**Don't** things to do: Don't say things like "I can't access the webpage" (try the steps first); don't post a large paragraph of the original text and then post the translation (the user wants Chinese);
Don’t add your own comments to the translation; don’t sum it up with clichés like “This article discusses…” – just translate.

## 4. You can do it easily after turning over

- The user said "Save it for later reference" → Write the translation to the workspace file of `write_file` and give the file name in the reply.
- Turn the same page over and over again → remind him that "this page has just been turned" and give him the last result directly.
- The user asked "How to make it turn faster/without going through a dialogue" → Adjust `plugin_mika_translate_translate_setup` and read the three environment variables to him.
- Users ask "What languages ​​can be translated?" "How to change the default language?" → Adjust `plugin_mika_translate_translate_languages` and answer according to the explanation inside.
