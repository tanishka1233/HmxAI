# MCP Service Catalog and Guided Access

Date:2026-11-22
Status:Approved(2026-11-22)

## Intention and why

MAX can already connect to third-party servers as MCP clients, but now users are required to understand and fill in the name, URL, transmission method, authentication method, commands and advanced parameters. The goal is not to redo the MCP client, but to provide a complete preset directory based on existing capabilities: after the user selects a service, they only need to authorize or fill in API Key to connect; it can still be customized if there are no presets.

The catalog does not limit the online scope according to the first batch and the second batch. The universal access mechanism is only done once, and services are accessed in batches. The first version covers common services as much as possible, with a target scale of 200–300 available presets.

## target

1. After the user selects the default service, there is no need to fill in URL, select transport or understand the authentication protocol.
2. Supports three user actions: click authorization, fill in API Key, and direct connection without authentication.
3. After successful connection, the real tool directory is automatically read and enabled by default; in case of failure, the reason and executable next step are given.
4. Customized MCP The server entrance retains complete capabilities, covering services that are not included in the directory or require self-adjustment.
5. The default is just a unified configuration template, and no dedicated connections, tools or prompt word logic are written for individual services.
6. Added services can be tested, started and stopped, reauthorized or replaced Key, viewed with tools, adjusted and deleted.

## non-target

- Do not change the Computer Connection direction of MAX as MCP server.
- Existing Streamable HTTP, old SSE, stdio, OAuth, and task tool assemblies are not overwritten.
- No online marketplaces, ratings, reviews, third-party uploads, or remote directory forced updates.
- There is no guarantee that third-party services will remain online, and the preset quantity is not regarded as a verified quantity.
- The tool list or tool parameters are not hard-coded into the preset; tools are still discovered in real time by MCP.
- Do not trust a service's instructions, results, or tool risk annotations just because it is built in.

## Counter target

- One Kotlin branch, private authentication code, or private UI per service.
- Spell API Key into URL, command, common configuration, or log.
- The user fills in the key but the verification is not successful and "Connected" is displayed.
- Advanced fields such as first screen tiles URL, transport, tool whitelist, trust annotation, etc.
- Silently change the configured address or key delivery destination after directory update.
- Blocking directories, other services, or tasks from starting due to a single preset failure.

## constraint

- For general purposes Android;stdio can still only be launched in the Linux sandbox, and unsupported environments must display the reason and setup/usage guidelines.
- Reuse the `McpServerStore`, `McpEndpoint`, `McpConnection` and existing task `ResourceScope` lifecycles.
- All secrets go into encrypted storage; normal presets and user configurations may not save secrets.
- The remote default only allows the official endpoint of the service provider; the community hosting agent is not used as a secret delivery destination, and users can still choose by themselves through custom paths. stdio Accept official or verifiable, censored packages.
- stdio When a package needs to be downloaded for the first time, the package name, source and version will be displayed first and explicitly confirmed by the user, and then downloaded and cached; do not download silently and try to lock the version.
- The catalog is released with App and can be browsed offline; the catalog data and descriptions are organized by themselves, and external project text is not copied.
- All new user-visible strings cover all existing UI languages ​​of the project; the service proper name does not need to be translated, and the description text must be translated.
- New UI first provides local HTML prototype, and then implements App after user confirmation.
- Develop in the worktree branch and do not touch main; the version number will not be changed unless it is released.

## Options considered

### Only beautify the existing configuration pop-up window

The changes are minor, but users still need to understand the MCP address, transmission and authentication rules. It cannot solve the main problem and is not adopted.

### Built-in complete directory + guided authentication + customizable cover (selected)

A common preset format carries a large number of services; the preset is responsible for connection parameters and authentication rules, and the user only completes authorization or fills in the key. Custom paths retain full capabilities. The first version of the catalog is released with App and does not rely on remote services.

### The first version goes directly to the online MCP market

Dynamic updates can be solved, but it introduces auditing, caching, signature, supply chain and online availability issues, which exceeds the current goals and is not adopted.

## product design

### 1. MCP Home page

- Added services are still displayed on the homepage, including connection status, real tool number, and start and stop switches.
- The main operation is "Add MCP service".
- The empty state directly provides "Browse Service Catalog" and "Customized Server", and no longer only displays an empty description card.
- The failure of a single service does not affect other services; "all tests" are retained.

### 2. Service Catalog

- The first version directly presents the complete catalog, supports search and a few common category filters; there is no ranking or market operation position.
- Only the name, brief competency description, category and certification method are shown for each item.
- Do not display URL, transport, commands, or tools schema.
- Directory items have a unified status: available, local environment required, and temporarily unavailable. The reasons for unavailable items can still be viewed and cannot disappear silently.
- "Custom MCP Server" continues to be available at the bottom of the page.

### 3. Default details and connections

The details page shows what the service can do, authentication methods, required third-party account/fee tips, and instructions on how data will be sent to the service.

- OAuth:The main button is "Authorize Login". Open the system browser and return to MAX to automatically verify and read the tool.
- API Key:Only displays the keys and other required fields of the default declaration, gets help and "Connect and Save"; supports multiple keys, as well as common fields such as tenant, region, self-created address, etc.
- No authentication: The main button is "Connect".
- stdio:Does not display commands; only required fields and native environment status are displayed. When a package needs to be downloaded, the package name, source and version are displayed first, and then the user confirms the installation and continues.

Cancel during connection. Only when the handshake, authentication and tool directory reading are successful will the success page be entered. The success page displays the actual number of tools and provides "Complete" and "View Tools".

Preserve non-secret drafts and saved configurations on failure, clearly distinguish: authorization denied, invalid key, network failure, timeout, protocol incompatibility, OAuth process is not supported, sandbox environment is not available. Offers to retry, reauthorize, modify keys or view technical details.

### 4. Customize the server

Custom paths retain the existing three transport and full authentication capabilities, but are re-layered:

- Basic area: address or command, authentication information.
- Advanced areas: transport, Tool Whitelist, Local HTTP, Trust Annotations, Timeouts, Results Preview, and Cost Estimates.
- Custom services and default services enter the same `McpServerStore`, and there is no source difference on the task side.

### 5. Service management has been added

Click on the service to enter the management page instead of popping up the complete technical form directly:

- Status, last verification time, tool list.
- Retest, reauthorize/rekey, start and stop.
- Advanced settings and custom parameters.
- Note before deletion that only the configuration in MAX will be removed and the third-party account authorization will not be revoked; if revocation is supported, a clear entrance will be provided but the results will not be forged.

## General technical design

### 1. Versioned default directory

The directory uses versioned data files and does not contain secrets. Each preset contains at least:

- Stable `id`, display name, description, category and local icon/universal icon.
- transport, and URL or stdio command templates.
- Authentication type: none, OAuth, fields.
- `fields` is an ordered dynamic form: each item has stable fields ID, user label, whether it is secret, whether it is required, checksum help; secret item declaration Bearer, specified request header or environment variable and other delivery targets, ordinary items can declare URL, header, argv or environment variables and other template locations.
- The default security policy and whether it depends on the stdio environment; stdio packages need to record the source, package name and version as fixed as possible.
- Optional custom request header template and OAuth discovery configuration.

Tool catalog, description and input schema do not enter the default, but still come from real-time tool discovery after connection. The default copy is written in your own words.

User configuration saves stable presets ID and user actual overrides. Subsequent scheduled updates will only affect newly added items by default; the addresses, transport, authentication destinations and commands of existing items will not be changed silently. Non-secret instructions can be updated with versions.

### 2. Unified authentication and secret delivery

Complete generic multifield and secret targets on top of existing Bearer and OAuth:

- A service can declare multiple secret fields and multiple common required fields; UI displays only the items actually declared by the preset.
- Secrets can be delivered to `Authorization: Bearer …`, a named secret request header, or stdio process environment variables.
- Normal fields can be filled in with default declarations of URL, request headers, argv or environment variable templates; secrets must not be entered in URL or argv.

The secret value is uniformly stored in encrypted storage according to "service configuration ID + field ID". Normal `headers` continues to store only non-secret values; secret request headers must not fall into this field. stdio launcher Get an explicit, minimal set of environment variables that does not inherit the MAX process or model service provider environment.

OAuth Continue to reuse existing discovery, dynamic registration, PKCE, callbacks and refreshes. When a third party does not support the required process, explicitly report and provide other authentication methods for the default declaration; do not implicitly downgrade to insecure endpoints.

### 3. Configuration and connection transactions

The default selection is to generate ordinary `McpServerConfig`, and then follow the same verification and connection path as the custom one:

```text
未配置 → 待授权/待密钥 → 正在连接 → 已连接并启用
                              └→ 连接失败(可修改/重试)
```

- Save configuration, save secret, and connection failures must not leave false success status.
- Failed configurations are deactivated and retained by default for easy repair; they can be deleted by the user.
- Tasks still only read services that are enabled and actually connectable; the existing 15-second total connection budget and failure isolation remain unchanged.
- Task end, cancellation, and failure are still closed by the existing scope HTTP session or stdio process.

### 4. Compatibility, backup and update

- Old `mcp-servers.json` When there is no preset field, it is read according to the custom configuration, and the original behavior remains unchanged.
- New fields use default values ​​and explicit serialization strategies; old versions must not expose secrets to ordinary fields when reading new configurations.
- Existing encrypted secret backups are extended to new secret types; restoration still requires verification via a real connection and is not directly declared available.
- Directory snapshot has a formatted version, damaged or unknown entries are skipped and recorded, and other entries are not affected.

### 5. Security Boundary

- Default services use the same URL, redirect, private network HTTP and OAuth endpoint checks as custom services.
- Built-in does not mean trusted: the default is still `Restricted`, and the result and instructions are still marked as untrusted.
- High-risk services do not automatically receive payment, confirmation, or other additional authorizations because they are built-in.
- Remote defaults only allow official endpoints; verifiable stdio packages must be sourced, community hosting agents are not used as default secret destinations.
- Directory does not contain a custom executable installation script; stdio only launches declared argv, secrets do not enter argv.
- stdio When a package needs to be downloaded, the user must first confirm the package name, source and version, and then execute it through the unified package installation/cache path; it is not allowed to include a download command in each preset or to download silently for the first time.
- Directory verification or real service acceptance may not use user private accounts, keys, or task content.

## implementation scope boundaries

Expected to reach:

- App's default directory data, parsing and verification.
- `McpServerStore` / Configure the model's default associations, universal secret delivery, and OAuth boot reuse.
- stdio launcher's explicit environment variable passing, sandbox adaptation, and user-confirmed unified package installation and cache paths.
- MCP Home, Catalog, Details/Connections, Success and Management pages.
- All existing language resources, backup and recovery.
- JVM, UI, directory integrity and real service contract testing.

Do not modify inbound `McpRpc`, `McpTaskTools` or computer connection permissions policies.

## Verification and Acceptance

### Automation

- Directory format, ID uniqueness, URL/ command templates, authentication targets, icons, and overall language integrity.
- Secret storage, request/environment injection, backup and recovery, and log leak prevention for each authentication target; dynamic form and template verification of multiple secrets and common required fields.
- Old configuration migration, damaged directory single item isolation, unknown versions and scheduled updates do not change existing secret destinations.
- OAuth, API Key, no authentication, custom, connection failure/cancel/retry state machine.
- stdio argv Without shell, environment whitelist, process and lease cleanup; package must be confirmed before downloading, cancellation will not be executed, cache reuse is consistent with version prompts.
- Catalogs and custom services end up with the same `McpConnection`, and the existing Agent tool assembly returns unchanged.
- `:core:test`, `:app:testDebugUnitTest`, and related UI/androidTest; operate as agreed upon by existing projects.

### Real service acceptance

- Perform batch, secret-free endpoint and protocol checks on directories, differentiate between "verified" and "not yet verified", and do not consider directory existence as proof of connectability.
- Use a dedicated test account to cover representative services of OAuth, API, Key, no authentication, and stdio; do not write logic that can only be used by a certain company.
- Covers incorrect keys, deauthorization, token refresh, service offline, tool paging, and large results.
- Real machine verification completes the adding process, real calls in the task, cleanup at the end of the task and the basic layout of all UI languages.

### User acceptance criteria

1. The first version can browse and search the complete preset catalog, and the service is not locked by batch.
2. By default users do not need to fill in URL or select transport.
3. OAuth The user's main operation is authorization; API Key The user only fills in Key by default.
4. After success, the real number of tools is displayed, and failure has clear reasons and next steps.
5. Custom portals retain full capabilities.
6. The failure of any single preset does not affect other services or tasks.
7. Secrets do not appear in the directory, normal configuration, argv, URL, or logs.

## Decision confirmed

1. Adopting "complete built-in directory + customized access", it is not only for form beautification, but also for the first version of the online market.
2. The first version does not limit the catalog size based on the first/second batch; the general mechanism is implemented once and the service is batch sorted and verified.
3. Users only need to understand "authorize/fill in Key if there is a default, and customize if there is no default".
4. The default is not to create a new MCP implementation, and ultimately share the existing connection and task path with the custom service.
5. App UI Confirm local HTML prototype before implementation.
6. The remote default only accepts the official endpoint of the service provider; stdio can accept official or source-verifiable and reviewed packages; the community hosting agent can only be customized by the user and is not used as a default secret destination.
7. stdio When a package needs to be downloaded, the package name, source and version will be displayed. After the user explicitly confirms, the package will be installed and cached uniformly, and will not be downloaded silently.
8. Default schema and dynamic forms support multiple secrets and common required fields such as tenant, region, self-created address; users only see the items required for the service.
