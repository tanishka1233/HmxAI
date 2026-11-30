## ADDED Requirements

### Requirement: The service step card does not lose the intermediate status line

In the task step card (`VoiceCallFeed`) MUST on the voice call page, add each new task in the task snapshot (`DeskTaskView`)
The ** status lines that appear are arranged into corresponding cards: when a single snapshot carries multiple lines of new status, these lines MUST all become steps (sequence
retained); the snapshot's recent rows rolled out of the scrolling window MUST from the snapshot's own `steps` history completion - that is, regardless of
How many intermediate snapshots have been lost in the collector's merger, and the steps MUST on the card are consistent with the front-end ledger. When the snapshot does not bring new rows MUST NOT
Generate new steps; the existing progress MUST carried when the task is first uploaded directly becomes the onboard step.

#### Scenario: The collector merges and loses the intermediate snapshot and the window rolls out of the intermediate step.
- **WHEN** The task continuously produces multiple pieces of progress, and the recent window capacity (3 pieces) is exceeded between two `desk.active` collections.
  The intermediate step has scrolled out of the recent window
- **THEN** The next snapshot collected will be based on the entire process `steps` and all the steps for rolling out of the window will be added to the card without missing any step.

#### Scenario: Progress has been made when the task is first uploaded
- **WHEN** The task is already in progress when the call starts (the whole process of the snapshot `steps` has multiple steps), and the task is stuck for the first time.
- **THEN** The card is opened with a snapshot of the entire process, instead of just the latest few lines.

#### Scenario: New status of multiple rows in a single snapshot
- **WHEN** `recent`/`line` of a snapshot carries multiple rows of new status (StateFlow merged snapshot)
- **THEN** These lines all become steps and the order is preserved

#### Scenario: Snapshots without new rows do not generate steps
- **WHEN** The status line carried by a snapshot has no new lines compared with the existing steps on the card (duplicate notification)
- **THEN** The content of the step card remains unchanged
