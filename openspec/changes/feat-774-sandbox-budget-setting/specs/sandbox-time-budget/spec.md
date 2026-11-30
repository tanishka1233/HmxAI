## ADDED Requirements

### Requirement: The per-task sandbox time limit can be set by the user

The upper limit of the cumulative running time of the sandbox command in a task SHALL is selected by the user from a fixed range (30, 60, 120, 240 minutes) in the settings. The default is 30 minutes (consistent with the existing behavior). The settings take effect when the mission starts, and ongoing missions are not affected by changes. When a value outside the range appears in the storage SHALL, it will be processed according to the default 30 minutes.

#### Scenario: The default is consistent with the status quo

- **WHEN** User has never set a sandbox time limit
- **THEN** The sandbox command in the task will be refused to continue after 30 minutes have been accumulated. The behavior is the same as before the setting item was introduced.

#### Scenario: The next task will take effect after adjusting the gear.

- **WHEN** Task A is in progress and the user changed the upper limit from 30 minutes to 120 minutes
- **THEN** Task A is still rejected at 30 minutes; tasks started after B are executed at 120 minutes

#### Scenario: An illegal value is stored and falls back to the default value.

- **WHEN** The sandbox time limit in storage is written as a value outside the range (such as 45 or a negative number)
- **THEN** Reading is processed in 30 minutes, and the settings page displays the default gear.

### Requirement: exhaustion prompt reflects actual upper limit

The prompt SHALL returned to the model when the sandbox time is exhausted indicates the actual configured number of minutes. 30 minutes must not be hard-coded.

#### Scenario: 120 minute gear prompt

- **WHEN** The task sandbox command with a maximum limit of 120 minutes has accumulated 120 minutes.
- **THEN** The tool returns `sandbox_budget_exhausted`, and the prompt writes 120 minutes

### Requirement: Subtasks use the same gear

The sandbox time limit SHALL of the subtask (child agent) and the main task that initiated it use the same gear, and are accumulated independently without occupying each other's quota.

#### Scenario: Subtasks are accumulated independently

- **WHEN** The main task has used 25 minutes of sandbox time, configured as a 60-minute block, and then dispatched subtasks
- **THEN** This subtask accumulates from 0 and is rejected after 60 minutes; the main task still continues according to its own 60-minute accumulation.
