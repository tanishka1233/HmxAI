# MCP Service Brand logo

Date: 2026-11-22

## intention

MCP The service directory/list/management page now uses general classification icons (10 categories) and unified Link icons, making it impossible to tell which service it is. Change to each service’s authentic brand outline + official brand colors for instant recognition.

## target / non-target

- Goal: Branded remote services display brand outline + official brand colors; unbranded stdio packages and custom servers use existing icons for cover.
- Non-target: do not follow the official press-kit; do not pull the map online at runtime; do not touch the connection logic and secrets; do not add user-visible copy (no 12 language translation burden).

## constraint

- CLAUDE.md: The brand mark belongs to the respective brand, and the signature is entered into `licenses/THIRD_PARTY_NOTICES.md`; the source of the icon set is not included in the code/documentation/submission information (only notices is entered).
- The data is on the local machine: logo is packaged into assets and is not pulled during runtime (it can be used when disconnected from the Internet and does not leak browsing records).
- The existing UI icon slot is `ImageVector`; the project does not have an image loading library and will not be introduced.

## Scheme (selected: A + official brand color)

- Source: CC0 Brand icon set, nailed version. `tools/mcp/build_logos.py` is captured in one go, generating `app/src/main/assets/mcp/mcp-logos.json` (`id → {d, color}`), separated from `catalog.json` (the directory is only connected, logo is the display layer).
- Rendering: `McpLogos` Use Compose `PathParser` to convert path to `ImageVector` and cache it; the icon slot of the list row is still `ImageVector`, and the changes are converged at the calling location.
- Color/Dark Mode: Use official brand colors as is. Dark branding (GitHub black, Slack purple, Notion black, etc.) will not be visible in dark mode, so logo is placed on a fixed light color tile** (light color in both modes), with the brand color as the foreground - a common practice for all App "Connected Account" pages.
- Bottom line: custom server (no `presetId`) → Link; unbranded stdio package → category icon.

## left to implementers

- 212 个 `presetId → 品牌 slug` 的策展映射表（多数直映，少数要手配，约 22 个 stdio 无 slug）。
- PathParser → ImageVector for build details, cache, light color tile for token.
- Tests: `mcp-logos.json` parsing, slug coverage, fallback paths.
