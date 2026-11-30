## Context

`StepRow.shouldHideRawReason` (app/src/main/java/com/wangzan101/mika/chat/ui/ChatViewModel.kt) is the pure function discrimination introduced by #765 (v0.1.50): non-Chinese interface + intended to contain Chinese characters → hidden. Both the caller `StepRow.text` and the closed state end-line summary rely on it. There are single tests `StepRowLanguageTest` (app/src/test/.../ui/StepRowLanguageTest.kt) that cover scenarios such as en hiding Chinese on the interface and zh not hiding the interface by injecting `isChineseLocale` parameters.

## Goals / Non-Goals

- Goal: The Japanese intention written according to the command in the Japanese interface will no longer be misjudged as Chinese and hidden; the original purpose of hiding the Chinese breach of contract intention in the non-Chinese interface remains unchanged.
- Non-Goal: Do not do "whitelist one by one according to interface language" (such as ja interface to allow everything); do not translate; do not change `languageDirective` and prompt words.

## Decisions

- **The judgment is tightened to "contains kanji and does not include kana"** (kana is an interval of `\u3040`–`\u30ff`, covering both hiragana and katakana), rather than special judgment based on the interface language:
  - Kana is the only reliable character-level discriminant signal for Japanese/Chinese, regardless of language;
  - Special judgment ja Interface release will be accompanied by en The Japanese breach of contract intention under the interface, the rules are more convoluted and still cannot solve the problem of "what language is this text in?"
- Residual limitations (Japanese strings with pure Chinese characters and no kana are still hidden) are accepted and documented truthfully in proposal/spec: no character-level distinction is possible, and the fallback title itself is localized, with limited information loss.
- By the way, should I fix the implicit global dependencies in the default parameters? **Don’t fix it**. `isChineseLocale: Boolean = uiLocale().language == "zh"` depends on `UiText.source` (the pile has been injected in the single test), maintaining the status quo with minimal changes.

## Risks / Trade-offs

- en Model default written in Japanese in the interface (originally hidden, displayed after revision): Displaying foreign languages ​​causes less information loss than discarding model explanations, and this scenario is far rarer than the main path of the ja interface.
- References to a single kana character in Chinese (such as "ナ" in a Chinese sentence) will be interpreted as Japanese and displayed: natural Chinese text does not contain kana, which only exists theoretically.

## Migration Plan

Stateless migration; the behavior will take effect directly with the next release. Historical steps already displayed are not affected (display is calculated while reading).
