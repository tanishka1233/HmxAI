## ADDED Requirements

### Requirement: Outbound HTTPS Trust user-installed CA

All outbound HTTPS connections of App (model API, web search, download, built-in browser, MCP, etc.), in addition to the system certificate, also MUST trust the CA certificate installed by the user in the system settings, allowing the enterprise intranet to self-sign endpoints (CA signed OpenAI compatible services) without root to connect directly. The express http permission is to maintain the status quo.

#### Scenario: Endpoint signed by CA inside the connection
- **WHEN** The user installed the company's internal CA in the system settings and configured the OpenAI compatible endpoint of the self-signed HTTPS as the service provider
- **THEN** Model connection and conversation sending and receiving work normally, but no certificate verification failure occurs.

#### Scenario: No device installed for user CA
- **WHEN** There are no user-installed CA on the device
- **THEN** All outbound HTTPS The behavior is exactly the same as before the change (only public endpoints that trust the system certificate can still be connected, and self-signed endpoints still fail)

#### Scenario: Public endpoints are not affected
- **WHEN** Connect to normal endpoints issued by Let's Encrypt and other public CA
- **THEN** Certificate verification passed as usual, no additional prompts or downgrades
