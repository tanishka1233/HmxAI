## Why

The self-built OpenAI compatible endpoints (type GPUStack / vLLM in the enterprise intranet use the company's internal CA to issue certificates, and MAX cannot connect: `network_security_config` After explicitly trusting only the system certificate, Android no longer accepts CA installed by users (#361). The existing configuration has enabled global plaintext http (LAN model service) for the same scenario. HTTPS The posture of self-signing this path should be consistent - trusting CA that the user actively installs has lower risks (the installation itself requires user confirmation in the system settings).

## What Changes

- `app/src/main/res/xml/network_security_config.xml`: Add `<certificates src="user"/>` to `base-config`'s trust-anchors, and the system certificate is still trusted.
- Update the comment for this XML to explain why the user CA is accepted (same reason as the clear text http precedent: user's own device, own service).
- Single test: Guard test assertion configuration declares both `system` and `user` anchor points (to prevent future accidental deletion, regression #361).

## Capabilities

### New Capabilities
- `tls-trust`: Which certificate anchors (system + user installation) are trusted for outbound HTTPS connections, covering the certificate trust baseline for all outbound channels such as model API, search, download, browser, etc.

### Modified Capabilities

(None - `openspec/specs/` is currently empty, this is the first specification in the warehouse.)

## Impact

- Code: Only `app/src/main/res/xml/network_security_config.xml` one statement, no Kotlin behavior changes; all outbound HTTPS (model API, web search, APK update, browser, MCP, OTLP, etc. OkHttp trust chains take effect at the same time.
- Security trade-off: After accepting user-installed CA, someone with a malicious CA installed on the device can decrypt MAX traffic as a man-in-the-middle - the attack surface is not relaxed compared to the existing global plaintext http permission (plaintext is not even encrypted), and installation of CA requires the user to actively confirm in the system settings.
- Things not to do: No setting switches (OkHttp client is scattered in 12 places, and the switching range is out of control at runtime; issue #361 Plan 2/3 is left to the maintainer when needed); no changes to the core module.
