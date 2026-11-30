## ADDED Requirements

### Requirement: Task answer rendering output reference card

The answer contains the final answer of the task (`Done`) and the explanation after the stop (`Cancelled`'s summary quoted by `/workspace`.
SHALL Render quotation cards (photo grids, document drawing cards) below the answer text, and interrupt replies
(`FinishedReply`) The same rendering entry; click SHALL to use the file gate to read the dialog workspace. If the file cannot be read, it will prompt that the file does not exist.

#### Scenario: Task answer with coded reference
- **WHEN** 任务最终回答含 `![图](/workspace/%E6%8A%A5%E5%91%8A.png)` 与
  `[my report.csv](/workspace/my%20report.csv)`
- **THEN** Answer below to render a blue image thumbnail and a file card named `my report.csv`; click on the file card to go through the file
  The gate opens to `my report.csv` in the workspace

#### Scenario: Account after stopping with reference
- **WHEN** The explanation written after the task was stopped (summary) contains references to `/workspace` Markdown
- **THEN** Explain that the reference card is also rendered below

### Requirement: Output references are decoded with percent escapes

The `/workspace` link/image target extracted in the answer, before rendering SHALL press URI percent sign escape tolerant decoding: legal
The `%HH` sequence is decoded as UTF-8; illegal escape sequences and literals `+` SHALL are retained as they are; the decoded path remains SHALL
Out-of-bounds filtering (references to `..` or circled workspaces are discarded).

#### Scenario: spaces are written as %20
- **WHEN** 模型回复含 `[报告](/workspace/my%20report.csv)`
- **THEN** The reference card displays the file name `my report.csv`, click on the file gate to read in the workspace
  `my report.csv`

#### Scenario: Chinese file names are encoded by URL
- **WHEN** 模型回复含 `![图](/workspace/%E6%8A%A5%E5%91%8A.png)`
- **THEN** 解析出的引用路径为 `/workspace/报告.png`，按照片渲染缩略图

#### Scenario: Literal plus signs are not treated as spaces
- **WHEN** The reference target is `/workspace/a+b.png`
- **THEN** The parsed path is still `/workspace/a+b.png`

#### Scenario: Illegal percent sign sequences are left as is
- **WHEN** The reference target is `/workspace/100%.csv` (`%.c` is not a legal escape)
- **THEN** The parsed path is still `/workspace/100%.csv`, and the reference is not discarded due to decoding failure.

#### Scenario: still subject to out-of-bounds filtering after decoding
- **WHEN** The decoded reference target contains `..` or points outside the work area.
- **THEN** This reference is not rendered as a card
