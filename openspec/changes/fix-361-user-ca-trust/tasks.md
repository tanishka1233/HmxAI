## 1. Configuration and guard testing

- [ ] 1.1 Pull branch `fix/361-user-ca-trust` from the latest main (use worktree to leave uncommitted changes in the user workspace unchanged)
- [ ] 1.2 `network_security_config.xml`: trust-anchors Add `<certificates src="user"/>`, update the comment to explain the reason (same origin as the plaintext http precedent)
- [ ] 1.3 `app/src/test` Add guard test: parse the XML, assert that trust-anchors contains both `system` and `user`, `cleartextTrafficPermitted` is still true

## 2. Verification

- [ ] 2.1 `./gradlew :app:testDebugUnitTest` All green
- [ ] 2.2 Real machine verification: Self-signed HTTPS endpoint from this machine → When CA is not installed App, internal connection fails → Success after installing user CA (need to unlock the phone); screenshot/UI dump Obtain evidence and save `openspec/changes/fix-361-user-ca-trust/evidence/`
- [ ] 2.3 Public endpoint regression: normal service provider connection is not affected (connect the model or the built-in browser to open the https page)

## 3. Finishing

- [ ] 3.1 Submit in Chinese, write PR description (relevant to #361, put measured evidence on the first screen, state security trade-offs and Non-Goals), wait for user confirmation before pushing fork to build PR
