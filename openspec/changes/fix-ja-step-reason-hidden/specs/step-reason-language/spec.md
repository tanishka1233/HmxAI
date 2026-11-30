## ADDED Requirements

### Requirement: Non-Chinese interface only hides the purpose of the "Like Chinese" steps

When the interface language is not Chinese, the step intention (reason) written in the model can only be judged as "like Chinese" - **including CJK Chinese characters (U+4E00–U+9FA5) and not containing kana (U+3040–U+30FF)**——The entire line is hidden and falls back to the localized action title; text containing kana is regarded as Japanese and displayed as usual. No intention is hidden when the interface language is Chinese (Simplified/Traditional).

#### Scenario: Japanese interface displays Japanese meaning
- **WHEN** 界面语言为日语，某步的用意是「検索ボタンをタップして連絡先を探す」（含汉字也含假名）
- **THEN** This step displays this sentence in the step line and closed summary, and does not fall back to the localized title.

#### Scenario: Non-Chinese interface still hides Chinese intention
- **WHEN** The interface language is English, and the purpose of a certain step is "Click the search button to find contacts" (including Chinese characters, no pseudonyms)
- **THEN** This step returns to the localized action title (such as Tap · WeChat), without displaying the original intention.

#### Scenario: The Chinese interface does not hide any intention
- **WHEN** The interface language is Simplified or Traditional Chinese, and the intention is any language
- **THEN** Always show the original intention (the existing behavior remains unchanged)

#### Scenario: Text with pure Chinese characters and no pseudonyms is still processed as Chinese
- **WHEN** The interface language is not Chinese, and the meaning is "setting confirmation" (with Chinese characters, no kana, and cannot be distinguished from Chinese)
- **THEN** Maintain hidden fallback (remaining limitations of the actual preservation, such intention is rare)
