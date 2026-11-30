# fix-361-user-ca-trust Real device verification record

Date: 2026-11-11 · Device: Huawei Mate X2 (TET-AN50, API 31, unlocked) · Branch: `fix/361-user-ca-trust` (based on origin/main c8178d21)

## method

Simulate the enterprise intranet scenario of issue #361, the entire process is on a real machine:

1. Use openssl on the computer to create "company internal CA" (`CN=MAX Test Internal CA`, for fingerprints see ca-fingerprint.txt) + the server certificate issued by it (SAN: IP 127.0.0.1), mock-endpoint.py create a OpenAI compatible HTTPS endpoint (GET /v1/models, POST /v1/chat/completions) listens on 127.0.0.1:8443.
2. `adb reverse tcp:8443 tcp:8443`, MAX on the mobile phone to add a custom service provider with `https://127.0.0.1:8443/v1`, the link does not depend on WiFi.
3. There is only one control variable: whether the user CA installed or not (System Settings › Security › More Security Settings › Encryption and Credentials › Install from Storage).

## timeline

| Time | Step | Result |
|---|---|---|
| 15:14 | Build the repaired debug packaging machine, add the service provider to point to the self-signed endpoint (**not installed CA**) | **"Connection failed: Unable to connect to this address, please check the network and interface address"**, there is no HTTP request from the server (TLS handshake rejected). Screenshot `02-before-ca-install.png` |
| 15:18 | In the system settings installation test CA, the credential list appears `cn=mika test internal ca` (user credentials) | — |
| 15:20 | The same App and the same address re-"test and save" | **"Connected · 1 model"**, the service provider saved successfully; the server received `GET /v1/models` and `POST /v1/chat/completions` (TLS trust link). The prompt "internal-test-model did not pass the test: it will not call the tool" is because mock will not return tool_calls at that time. It is a model capability verification and has nothing to do with the certificate; after upgrading mock, the final state is still connected. Screenshot `03-fixed-apk-ca-installed-connected.png` |
| 15:26 | (Supplementary control) Construct the same-origin APK installation with `<certificates src="user"/>` deleted, and replay the addition process | Compose Automation of the form tap Missed "Test and Save" multiple times and did not achieve a stable UI conclusion; this control was not included in the evidence chain. Install the repair package and recheck "Connected" in the final state. Note: "Explicitly declaring system the anchor will reject the user CA" is the documented behavior of the Android platform. The author of issue has also tested it and is trustworthy and does not rely on this comparison. |

## Conclusion

- In the repair package, the only variable before and after installation CA is that the user trust zone has an additional test CA, the behavior flips from "connection failed" to "connected", and the server log synchronization verification - `base-config` After adding `<certificates src="user"/>`, endpoints issued by CA within the enterprise can be connected root without root.
- Public endpoint regression: The user's "Zhipu Coding Plan" service provider before and after installing CA is always "Connected · 12 models" and is not affected.

## Site cleanup (completed)

The test provider has been deleted (only the user's original entry remains in the provider list); the test CA has been removed from the user's credentials; `/sdcard/Download/mika-test-ca.crt` has been deleted; `adb reverse` has been removed; mock endpoint has been stopped. CA The private key only exists on the local machine /tmp and is not stored in the database.
