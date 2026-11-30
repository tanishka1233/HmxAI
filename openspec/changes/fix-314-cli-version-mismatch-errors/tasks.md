## 1. CLI Error reporting implementation

- [x] 1.1 `mika_cli.py` Added `incompatible(info, capability, remedy)`: Take `server_version` from `info` (when it is not an empty string), and construct a copy containing capability name + version (when known) + remedy, `CliError("incompatible_api", …, capability=…, server_version=…)`
- [x] 1.2 Use this function for four access control: `run_with_files` explicit `--request-id` (remedy = remove parameters and submit as usual), `execute`'s steer branch, export branch, `require_files`
- [x] 1.3 `discover()` 404 / api_version The non-matching paths remain the same and there is no regression.

## 2. Test

- [x] 2.1 `test_explicit_request_id_never_downgrades_on_an_old_phone` Supplementary assertion: The copy contains `task_recovery`, `"test"` (DISCOVERY version), `without --request-id`; `error.capability`/`error.server_version` fields are correct
- [x] 2.2 `test_steer_requires_capability_and_never_falls_back_to_run` Supplementary assertion: The copy contains `task_steer`, `error.capability` is correct
- [x] 2.3 Added export access control assertion (hanging in the first paragraph of the existing `test_export_requires_capability_and_unknown_id_is_explicit`): the copy contains `run_export`
- [x] 2.4 Newly added/expanded scenarios without `server_version`: fields and version phrases do not appear, but guidance remains
- [x] 2.5 Run `companions/mika` full CLI test (including existing `RemoteCliContractTest` covered by cliTest

## 3. Documentation and Verification

- [x] 3.1 `companions/mika/SKILL.md`: The `incompatible_api` line in the error table is changed to matching guidance; the `--request-id` paragraph adds the sentence "You can remove this parameter when reporting incompatible_api on the mobile phone and submit it as usual"
- [x] 3.2 Local running CI Four sets of corresponding items: `python3 -m unittest discover -s companions/mika`, `:core:test`, `:core:cliTest` (cliTest covers the real CLI × real service contract)
- [ ] 3.3 Open branch `fix/314-cli-version-mismatch-errors`, submit in Chinese, PR related to #314, with a sample of measured error output attached to the text
