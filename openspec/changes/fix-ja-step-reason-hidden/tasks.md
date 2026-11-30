## 1. Implementation

- [x] 1.1 `ChatViewModel.StepRow.shouldHideRawReason`: The discrimination is changed to "including Chinese characters (U+4E00–U+9FA5) and excluding kana (U+3040–U+30FF)", and the comment also states that kana is the Japanese/Chinese discrimination signal
- [x] 1.2 `StepRowLanguageTest` Supplementary scene: non-Chinese interface + Japanese meaning (kanji + kana) → not hidden; non-Chinese interface + pure Chinese characters without kana → still hidden; Chinese interface + Japanese meaning → display

## 2. Verification

- [x] 2.1 `./gradlew :app:testDebugUnitTest` All green (including existing StepRowLanguageTest scenes without rollback)
- [x] 2.2 `./gradlew :core:test :core:cliTest` is not affected (pure app side changes, run through to find out)
- [x] 2.3 Evidence `evidence/evidence.md`: Discriminant before and after behavior matrix, test output summary
