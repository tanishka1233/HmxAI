## ADDED Requirements

### Requirement: The upper limit of the size of a single uploaded file can be set by the user

The upper limit of the size SHALL of a single file (chat attachment, device file import) that a user can import into the sandbox workspace is selected by the user from the fixed gears (200, 512, 1024, 2048 MiB) in the settings. The default is 200 MiB (consistent with the existing behavior). The gear level SHALL only restricts the two entrances of chat attachments and device file import (SAF authorization directory, mobile assistant), and each import SHALL takes the current gear level; WeChat pictures and computer sent task files SHALL maintain a fixed limit and are not affected by this setting. When a value outside the range appears in the storage SHALL, it will be processed as the default 200 MiB. The remaining space safety line of the device (500 MiB) SHALL is not affected by this setting and always takes effect.

#### Scenario: The default is consistent with the status quo

- **WHEN** User who has never set a single file limit attaches a 300 MiB file to the chat
- **THEN** The file was refused to be imported. The failure reason and prompt were the same as before the setting item was introduced.

#### Scenario: Allow larger files after adjusting the settings

- **WHEN** The user increased the single file limit to 1024 MiB files, and then attached the same 300 MiB file to the chat
- **THEN** The file was successfully imported into the workspace inbox/

#### Scenario: An illegal value is stored and falls back to the default value.

- **WHEN** The upper limit of a single file in storage is written as a value outside the range (such as 300)
- **THEN** Reading is processed as 200 MiB, and the settings page displays the default gear.

### Requirement: The upper limit of workspace space can be set by the user

The upper limit of space for a single workspace (conversation sandbox directory) SHALL is selected by the user from a fixed range (4, 8, 16, 32 GB) in the settings, with the default being 4 GB (consistent with existing behavior). The balance check for importing chat attachments and device files SHALL uses the current gear; the balance check for WeChat pictures and files sent from computers SHALL remains fixed at 4 GB. When a value outside the range appears in the storage SHALL, it will be processed as the default 4 GB.

#### Scenario: The default is consistent with the status quo

- **WHEN** The user has never set the upper limit of the work area, and a certain work area has occupied more than 4 GB
- **THEN** New files will no longer be imported into the workspace, prompting that the workspace has reached the upper limit. The behavior is the same as before the setting item was introduced.

#### Scenario: Continue importing after increasing the level

- **WHEN** The work area has occupied 4.2 GB, the user has adjusted the upper limit to 8 GB files
- **THEN** New files can continue to be imported into the workspace until it occupies more than 8 GB

#### Scenario: An illegal value is stored and falls back to the default value.

- **WHEN** The upper limit of the work area in storage is written as a value outside the range (such as 6)
- **THEN** Reading is processed by 4 GB, and the setting page displays the default gear.

### Requirement: Failure prompt reflects the actual upper limit

The failure prompt for a single file exceeding the limit SHALL indicates the actual configured upper limit value. Hard-coding 200 MiB is not allowed.

#### Scenario: Entrance outside the range is not affected by the gear position

- **WHEN** After the single file limit is adjusted to 1024 MiB files, the user sends a 201 MiB task attachment file from the computer
- **THEN** The computer transmission path is still rejected at a fixed 200 MiB. WeChat images are still restricted at a fixed 10 MiB protocol layer. The behavior is the same as before the setting item was introduced.

#### Scenario: 512 MiB Gear prompt

- **WHEN** The upper limit is 512 MiB files when the user attaches a 600 MiB file
- **THEN** The failure message for this file in chat states 512 MiB (or equivalent readable capacity) instead of 200 MiB
