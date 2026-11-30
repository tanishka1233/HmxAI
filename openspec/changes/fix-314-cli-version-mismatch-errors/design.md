## Context

CLI (`companions/mika/scripts/mika_cli.py`, pure Python standard library) discovers phone capabilities via `GET /api/v1`: `server_version` + `capabilities` (`tasks` / `task_recovery` / `task_steer` / `run_export` / `task_files`…). The four-way access control throws `CliError("incompatible_api", …)` when the ability is missing, but the copy only has one sentence "update the phone app" and no structured fields - the bridge user of #314 can only rely on error codes to blindly guess the downgrade path.

Constraints: **Do not touch the simulator scene itself** (maintainer triage delineation); do not move on the App side (the old APK cannot be modified, the capabilities broadcast of the new App is correct); CLI is for agents/bridges, error reporting remains in English, stdout only the existing convention of JSON remains unchanged.

## Goals / Non-Goals

- Goals: Four access control errors can be diagnosed (version + capability name) and actionable (remedial sentence); `--json` error object has `capability` / `server_version` structured fields; SKILL.md error table synchronization.
- Non-Goals: Do not change the exit code (failed to maintain access control = 2); do not do CLI/App version number comparison table into the code (capability broadcast is already a contract, the version number is only readable by humans); do not change the argparse behavior (the old CLI rejects `--request-id` and cannot retroactively change it, only states it in SKILL.md.

## Decisions

1. **Single auxiliary function `incompatible(info, capability, remedy)`** Unified construction of four errors instead of inline splicing everywhere - ensuring that the three elements of "version (when known) + ability name + remedy" are not missed. `server_version` Only writes text and fields if it is a non-empty string.
2. **Remedial sentences are distinguished by operation**: `--request-id` In the scenario, write "You can remove this parameter and submit as usual" (the task will run, just disconnect and retrieve it); steer/export/files There is no parameter to go, it only means "Update MAX on the phone". This comes from the two ways out that reporter #314 actually needs.
3. **Structured fields go to `CliError(details)`** (existing mechanism: `**exc.details` merged into error object), zero text parsing on the bridge side. The field name is directly `capability` / `server_version`, which has the same name as the API broadcast field.
4. **The 404 of `discover()` does not match api_version and the two paths remain unchanged**: At that time, server_version could not be obtained, and the existing copy ("install a build with CLI support") was already a correct guide, but it was empty after adding it.
5. **Test the assertion using the existing fake server** (`api(respond)` + `DISCOVERY`, where `server_version` is `"test"`): The assertion copy contains the ability name, `"test"`, and key remedy words; assert `error.capability` / `error.server_version` field values. Don’t assert entire sentences (avoid the brittle copy test).

## Risks / Trade-offs

- [The wording of the copy is not reviewed] → Keep the same style as the existing English error report (imperative sentences, short sentences), PR The text is attached with real output samples for the maintainers to see.
- [`--json` Outputting new fields may surprise strict callers of schema → only new keys do not change existing keys; the error object has a precedent of being expanded by details (`http_status`, `task_id`).
- [SKILL.md is a document distributed with the skill] → Only change 1 row in the error table and 1 sentence in the `--request-id` paragraph, without rearranging the structure.

## Migration Plan

Pure CLI single file change, no state, no protocol change; neither App nor the old CLI require action. rollback = revert single commit.

## Open Questions

none.
