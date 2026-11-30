# Forensic: output quote percent sign escape is not decoded + main answer is not rendering the card

## 2026-11-20 AM (local + real machine Mate X2, HarmonyOS 4.2 / API 31)

### A. Empirical library behavior (root cause of defect 2)

`commonmark-0.30.1-destinations.txt`: The project runs directly with version commonmark-java 0.30.1,
`[x](/workspace/my%20file.csv)` of destination returns `my%20file.csv` as is, Chinese
`%E6%8A%A5%E5%91%8A.png` Same thing as it is - the parser doesn't decode it, and the application layer doesn't decode it and it won't match the real file name.

### B. Real machine inspection (defect found 1)

Install main (c4ef434c + decoding repair) → connect-computer Submit task "Generate /workspace/my report.csv
(with spaces) and /workspace/ report.png (Chinese name), reply with Markdown reference delivery, link target according to URL rule
"Percent encoding" → Task completed, answer contains `![…](/workspace/%E6%8A%A5%E5%91%8A.png)` and
`[my report.csv](/workspace/my%20report.csv)`。

- **01-before-main-answer-no-cards.png**: There is only inline text below the answer, **without any cards/thumbnails**——
  `OutputRefs` only answered the interjection reply (FinishedReply), but the task master replied (ExchangeStatus.Done) and did not answer.
  (This picture is taken from a build with only decoding repairs and is used to characterize missing wiring.)

### C. Real machine retest (wiring + decoding fully repaired version)

Rerun the same task (repair branch contains StatusCard wiring):

- **02-fixed-cards-rendered.png**: A green thumbnail and file card appear below the answer.
- Pixel scan: Cyan RGB(0,150,136) Bounding box 644×400px, aspect ratio 1.61 = 64×40 ✓
  (After decoding, the path is read through the file gate to the real image, not a placeholder).
- **03-fixed-filecard-decoded-name.png**: The file card name is displayed `my report.csv`
  (CSV type badge + filename, not `my%20report.csv`).
- **04-fixed-open-csv-viewer.png**: Click the file card → App View page opens, title `my report.csv`,
  The content `name,score / Alice,90` is correct (openSent → relative → file gate full link).
- **05-fixed-open-photo-viewer.png**: Click the picture card → the large picture view page opens (the green picture is displayed in its entirety).

### D. Single test

- `MarkdownModelTest` +3, `WorkspaceRefTest` +2 (decoding shape/naked form/literal + and illegal escape/encoding out of bounds
  discard/photo classification), both directed and full `:app:testDebugUnitTest`, `:core:test` passed.
