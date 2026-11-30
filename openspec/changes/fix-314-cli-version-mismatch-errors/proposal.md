## Why

#314: When the user installed MAX into the simulator and used the official CLI remote control through the bridge program, the two versions did not match, and the error was not enough to locate: the new version CLI only said "Update the phone app for the old App without `task_recovery` capabilities to submit a recoverable request" - does not name which ability is missing, does not report the current version of the phone (`discover()` obviously has `server_version` from `GET /api/v1`), let alone "remove `--request-id` Submit as usual" is an immediately available bypass method; steer / export / task_files The three access controls also only have a general sentence "update the phone app". The maintainer triage (TRIAGE-2026-11-18 §2.3) has delineated the scope: only do these two mismatched **explicit errors**, without touching the simulator scene itself.

## What Changes

- CLI When the four ability access control (`--request-id`→`task_recovery`, `steer`→`task_steer`, `export`→`run_export`, attachment/download→`task_files`) triggers `incompatible_api`, the error text will be unified as "Mobile phone MAX version (when known) + missing ability name + "Executable remediation"; `--request-id` remediation must indicate that this parameter can be removed and submitted as usual.
- Error JSON (`--json` output with exit code 2 stderr) adds structured fields `capability`, `server_version` (when known), so that the bridge program can automatically downgrade accordingly (the #314 reporter relied on the error code branch to bypass it).
- `companions/mika/SKILL.md` A row of `incompatible_api` in the error table is synchronized as pairing guide (capability → need to update the phone App / or remove the parameters and try again).
- Old CLI does not recognize `--request-id` (argparse rejects) Direction: The old CLI that has been released cannot be retroactively modified. It is only stated in the SKILL.md pairing description without changing the code.

## Capabilities

### New Capabilities
- `cli-capability-errors`: CLI Error reporting contract when mobile phone App has insufficient capabilities - must be diagnosable (including mobile version and capability name), actionable (give remediation), and provide structured fields for machine callers.

### Modified Capabilities

(None - `openspec/specs/` There is no main specification yet. This change establishes a specification for this ability for the first time.)

## Impact

- `companions/mika/scripts/mika_cli.py`: Added `incompatible(info, capability, remedy)` auxiliary function; replaced the `CliError` structure of 4 access control (`run_with_files`, steer/export branch of `execute`, `require_files`). `discover()` 404 / api_version If the two paths do not match, keep the original text (there is no server_version to report at this time).
- `companions/mika/tests/test_mika_cli.py`: There are 3 `incompatible_api` assertion supplements and structured field checks; a new export access control copy assertion is added.
- `companions/mika/SKILL.md`: error table 1 line + `--request-id` paragraph 1 sentence.
- Unmodified App side (Kotlin): API has correctly broadcast capabilities, the old APK cannot be retroactively modified; `RemoteCliContractTest`'s happy path will not be affected.
