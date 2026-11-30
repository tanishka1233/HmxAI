## Why

v0.1.50's #765 (f010acab) added two mutually canceling things to the same commit:

1. `SystemPrompt.languageDirective("ja")` 指示模型「すべての思考、進捗メモ、ツールの理由…は日本語で」——日语界面下步骤用意（reason）按指令用日语写；
2. `ChatViewModel.StepRow.shouldHideRawReason` (app/src/main/java/com/wangzan101/mika/chat/ui/ChatViewModel.kt:142) In order to "not be obtrusive when the model does not follow the instructions and writes Chinese in a non-Chinese interface", the entire intention of **any** containing U+4E00–9FA5 Chinese characters is hidden and falls back to the localized action title.

判别式只有汉字区间一个信号，而**日语书面语几乎每句都含汉字**（検索、設定、連絡先……只有假名才能区分日/中）。结果：日语界面的用户几乎永远看不到模型的步骤解释——模型越守指令，信息丢得越干净。日语之外的语言不受影响（韩语谚文、西文都不在汉字区间；中文界面恒显示）。

There are two places to display the intention of a step `StepRow.text` (ChatViewModel.kt:135): the step line body and the last line summary of the collapsed state (`:254`). Hiding will eat up both places at the same time.

## What Changes

- `shouldHideRawReason`'s "like Chinese" judgment is tightened from "contains kanji" to "**contains kanji and does not include kana**" (hiragana U+3040–U+309F, katakana U+30A0–U+30FF): Japanese sentences must be mixed with kana (particles/conjugations), so there is no misjudgment.
- Behavior matrix (revised):

| Interface language | Intentional language | Before revision | After revision |
|---|---|---|---|
| ja | Japanese (obey instructions) | Hide ✗ | Show ✓ |
| en and other non-Chinese | Chinese (default) | Hide ✓ | Hide ✓ (original purpose reserved) |
| en and other non-Chinese | Japanese (default) | Hide | Show (rare corner; display is less lossy than discarding information) |
| zh (Simplified/Traditional) | Any | Display ✓ | Display ✓ (unchanged) |

- The remaining limitations are recorded truthfully: Japanese short strings with pure Chinese characters and no pseudonyms (such as "Settings Confirmation") are still indistinguishable from Chinese and remain hidden - such intentions are rare and the fallback title itself has been localized.

## Capabilities

### New Capabilities

- `step-reason-language`: In the non-Chinese interface, the step intention is only hidden and falls back to the localized title when it is "like Chinese (including Chinese characters and excluding kana)"; text containing kana (Japanese) is no longer misjudged as Chinese.

### Modified Capabilities

(None - The hidden fallback for `StepRow` is behavior newly introduced in #765 with v0.1.50, there is no earlier existing specification.)
