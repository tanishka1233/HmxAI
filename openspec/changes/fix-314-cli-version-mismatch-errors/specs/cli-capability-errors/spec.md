## ADDED Requirements

### Requirement: Error reports for lack of capabilities must be diagnosable and actionable
CLI When the capabilities broadcast by the mobile phone MAX App lacks the ability required for the current operation and throws `incompatible_api`, the error message MUST also contains: missing ability name (`task_recovery` / `task_steer` / `run_export` / `task_files`), the ability name that the mobile phone has broadcast `server_version` (if and only if `GET /api/v1` has returned this field), and an executable remedy (update MAX on the phone, or remove the corresponding parameters and execute as usual).

#### Scenario: explicit --request-id hits old App without task_recovery
- **WHEN** `mika task run --request-id UUID` and `GET /api/v1` return capabilities without `task_recovery` (including `server_version`)
- **THEN** Exit with `incompatible_api` (do not initiate POST), the error message includes the ability name `task_recovery`, the `server_version`, and states that `--request-id` can be removed and try again to submit as usual

#### Scenario: steer hits old App without task_steer
- **WHEN** `mika task steer` and capabilities without `task_steer`
- **THEN** `incompatible_api` Error message includes ability name `task_steer` and remediation instructions

#### Scenario: export / Attachment download encounters missing corresponding capabilities
- **WHEN** `mika task export` without `run_export`, or with attachment/`download` without `task_files`
- **THEN** `incompatible_api` error messages include `run_export` / `task_files` and remediation instructions respectively

### Requirement: Error output carries structured capability fields
`incompatible_api` Wrong JSON output (`--json`'s stdout with non-zero exit stderr documentation) MUST comes with `capability` field (missing capability name); MUST comes with `server_version` field when the phone has a broadcast version, for bridge programs to automatically downgrade by field.

#### Scenario: Bridge downgrade by structured field
- **WHEN** Missing ability triggers `incompatible_api` and `--json` output
- **THEN** The output `error` object contains `capability` (and `server_version` when available) without parsing the free text

### Requirement: No version can be reported to maintain clear guidance
`GET /api/v1` 404 (old APK No task API) or `api_version` does not match, the error message MUST maintains the "installation with CLI supported builds" guidance, MUST NOT omits remedy or throws an undefined error due to lack of `server_version`.

#### Scenario: old APK 404
- **WHEN** `GET /api/v1` returns 404
- **THEN** Report `incompatible_api` and guide the installation of a build with CLI support. The version field does not appear and does not crash.
