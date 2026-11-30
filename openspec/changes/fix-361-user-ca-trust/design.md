## Context

`app/src/main/res/xml/network_security_config.xml` Currently `base-config`: `cleartextTrafficPermitted="true"` (open text for LAN http model services, see notes and `LocalHosts` tips), trust-anchors declares only `system`. Android Rules: Users CA will not believe it after explicitly declaring the anchor, so they cannot connect to the self-signed endpoint even after installing the company CA (#361). There are many outbound HTTPS channels (model API, search, download, browser, MCP, OTLP...), OkHttp clients are built separately at 12 (although there is a `NetProxy.shared.client()` packaging point, not everyone uses it).

## Goals / Non-Goals

**Goals:**
- The CA installed by the user is trusted by all outbound HTTPS channels, and self-signed endpoints in the enterprise intranet are available without root.
- Minimal changes (one declarative line + comment), no Kotlin networking code left.

**Non-Goals:**
- Do not set the switch / press the endpoint pinned trust (issue Solution 2/3): The client build is scattered and the hot switch range is out of control at runtime; the maintainer can tighten it on this basis when necessary.
- Leave the existing permissions of plaintext http untouched and the core module untouched.

## Decisions

**Add `<certificates src="user"/>` to `base-config` instead of runtime customizing TrustManager. **
- One statement covers all channels (including new clients added in the future), and no aspects are missed; TrustManager The plan requires 12 changes on a client-by-client basis, and the omission of one point is the incurable problem of "some can connect and some cannot."
- Consistent with existing precedents: the configuration has enabled global plaintext http for "user-built services"; trusting users CA is the same attitude, with a smaller relaxation (installation of CA requires active operation confirmation by the user in the system settings, while plaintext has zero threshold).
- debug/release Sharing main this configuration will also benefit from debugging and exploration.

**The guard test puts `app/src/test` (Robolectric/JUnit read resource parsing XML) and does not perform behavioral-level real machine automation. **
- The certificate trust behavior is determined by the system network stack parsing the XML and cannot be created in a single test; the real machine hand test (installing CA → connected to the self-signed endpoint) is responsible for behavioral verification, and the test only prevents the rollback of "accidentally deleting this line in the future".

## Risks / Trade-offs

- [The traffic can be decrypted after the device is installed with a malicious user CA] → The premise of the attack is that the attacker has been able to install the certificate in the system settings of the victim device; under the same premise, the clear text permission has already allowed unencrypted direct connection, so the attack surface will not be expanded. PR Make this trade-off clear to maintainers in the description.
- [Maintainers may prefer to set the switch (default off)] → This change does not conflict with it: when the switch scheme is implemented, the anchor point can be changed back to system, and the switch is hung user; PR as explained in PR.
- [Robolectric Parse resources Whether it reads xml/] → xml/ The resource can be read through `XmlResourceParser` or direct file stream in a single test; when implementing, verify the read path first, if not, it will degenerate to reading the file assertion from the warehouse relative path (still protecting the same fact).

## Migration Plan

It takes effect immediately after merging, no data migration; rollback = delete that row.
