# MCP Service Brand logo Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the MCP universal category icon for directory/list/admin pages with real brand outline + official brand colors.

**Architecture:** A Python build script that grabs each preset `path d` + brand color from a pinned version of the CC0 brand icon set, yielding `assets/mcp/mcp-logos.json` (`presetId → {d, color}`, separate from catalog.json. The App layer `McpLogos` parses the JSON and lazily loads path into `ImageVector` (cache) using Compose `PathParser`. Three pages hit with `logo(id)` are branded logo (light tile + self-coloring), otherwise fall back to the existing icon.

**Tech Stack:** Python 3 (generate script), kotlinx.serialization (parse), Compose `PathParser`/`ImageVector` (render).

**Spec:** `docs/design/specs/2026-11-22-mcp-service-logos-design.md`

## Global Constraints

- Brands belong to their respective brands; icon set sources and license attributions are only written in `licenses/THIRD_PARTY_NOTICES.md`, not code/comments/submission information.
- logo is packaged into assets, and will never be pulled online when running (it can be used when disconnected from the Internet, and browsing records will not be leaked).
- The image loading library is not introduced; the icon slot remains `ImageVector`.
- No user-visible copy will be added (no 12-language translation burden); connection logic, secrets, and `McpPreset` model fields will not be touched.
- The official brand color is used as it is; logo is placed in a fixed light color tile (light color in both modes), and the dark brand is still readable in dark mode.
- Tip: When `logo(id)` is null (stdio package without slug, custom server), the existing category icon / `MaxIcons.Link` is returned.

## Review Focus

1. **The nearly white brand color is washed out on the light color tile** → The generator suppresses the excessively bright hex to a lower limit to ensure contrast (test pin).
2. **presetId No match slug** → `logo(id)` Return to null, the page returns to the category icon and does not crash (test pin `logo(unknown) == null`).
3. **mcp-logos.json Damaged/missing fields/illegal hex** → Relaxed parsing skips bad entries and returns available subsets without crashing (test pin).
4. **Custom server (presetId = null) or existing server presetId None logo** → List/admin page returns `MaxIcons.Link` (test pin selection logic).
5. **Dark mode readability** → tile Always light color, icons are self-colored (design decision, no runtime branch required).

---

### Task 1: logo generate script with `mcp-logos.json`

**Files:**
- Create: `tools/mcp/build_logos.py`
- Create: `tools/mcp/tests/test_build_logos.py`
- Create (generated, committed): `app/src/main/assets/mcp/mcp-logos.json`

**Interfaces:**
- Consumes: `app/src/main/assets/mcp/catalog.json` (read `presets[].id` and `presets[].name`).
- Produces: `mcp-logos.json`，形状 `{"formatVersion":1,"logos":{"<presetId>":{"d":"<svg path d>","color":"<6位hex>"}}}`。

- [ ] **Step 1: Write failed test** — `tools/mcp/tests/test_build_logos.py` (`python3 -I -m unittest discover -s tools/mcp/tests -p 'test_build_logos.py'`)

Assert with fixed fixture:
- `slug_for("openai") == "openai"`, `slug_for("google-gemini") == "googlegemini"` (default to hyphenated lowercase), `slug_for("brave-search") == "brave"` (override table override).
- `parse_svg('<svg><path d="M0 0"/></svg>') == "M0 0"`; if there are multiple `<path>`, take the first `d`.
- `clamp_color("FFFFFF")` returns a darker value (the brightness is pushed to the lower limit), `clamp_color("181717")` returns it unchanged.
- End-to-end: Given a fake catalog with only `github`/`filesystem`, `generate(...)` yields `{"github": {...}}` without `filesystem` (no slug skipped).

- [ ] **Step 2: Run confirmation failed**

Run: `python3 -I -m unittest discover -s tools/mcp/tests -p 'test_build_logos.py' -v`
Expected: FAIL (`build_logos` undefined / ImportError).

- [ ] **Step 3: Implementation `tools/mcp/build_logos.py`**

Content (in the style of `build_catalog.py`):
- `ICON_SET_VERSION` constant (crucify a recent version, use `unpkg.com/simple-icons@<ver>/` to confirm its existence and write it into the script when implementing it).
- `SLUG_OVERRIDES: dict[str, str]`（`presetId → 图标集 slug`）策展表；默认规则 `presetId.replace("-", "").lowercase()`。
- Download `_data/simple-icons.json` (cruciated version) to build `slug → hex` (slug is obtained from title by "removing non-alphanumeric, lowercase", `old` containing aliases); parse slug one by one preset, and download `icons/<slug>.svg` to get `d` if hit.
- `clamp_color(hex)`: If the brightness (such as `0.2126 R + 0.7152 G + 0.0722 B`) exceeds the threshold, it will be darkened proportionally.
- `generate()` writes `app/src/main/assets/mcp/mcp-logos.json`; `--check` is inconsistent with the submitted file exit 1.

- [ ] **Step 4: Run confirmation passed + product generated**

Run: `python3 -I -m unittest discover -s tools/mcp/tests -p 'test_build_logos.py' -v` → PASS; then `python3 -I tools/mcp/build_logos.py` to generate `mcp-logos.json`; `python3 -I tools/mcp/build_logos.py --check` → `ok`. Spot check that `color` of `github` in `mcp-logos.json` is `181717` and `d` starts with `M`.

- [ ] **Step 5: Commit**

```bash
git add tools/mcp/build_logos.py tools/mcp/tests/test_build_logos.py app/src/main/assets/mcp/mcp-logos.json
git commit -m "feat(mcp): 生成服务品牌 logo 资产(mcp-logos.json)"
```

---

### Task 2: `McpLogos` Model + Parse + ImageVector Build

**Files:**
- Create: `app/src/main/java/com/wangzan101/mika/mcp/ui/McpLogos.kt`
- Test: `app/src/test/java/com/wangzan101/mika/mcp/ui/McpLogosTest.kt`

**Interfaces:**
- Consumes: Asset `mcp/mcp-logos.json` (Task 1 shape).
- Produces:
  - `data class McpLogoData(val d: String, val color: String)`
  - `class McpLogos(val formatVersion: Int, val logos: Map<String, McpLogoData>)`, accompanied by `parse(text: String): McpLogos` (loose, skipping bad entries), `load(context: Context): McpLogos`.
  - `fun McpLogos.logo(id: String): ImageVector?`（`PathParser` 建 24×24 `ImageVector`，`fill = SolidColor(解析后的 color)`，内部 `mutableMapOf` 缓存；未知 id / 非法 color 返回 null）。

- [ ] **Step 1: Write failed test** — `McpLogosTest.kt`

- Parsing loopback: `McpLogos.parse("""{"formatVersion":1,"logos":{"github":{"d":"M0 0","color":"181717"}}}""").logos["github"] == McpLogoData("M0 0","181717")`.
- Relaxed parsing: Inputs containing one `{"d":"","color":"181717"}` and one `{"d":"M0 0","color":"zzz"}` are skipped after parsing and the rest are retained.
- `logo("github")` is not null and `width == 24.dp && height == 24.dp && viewportWidth == 24f`; `logo("filesystem") == null` (unknown id).
- Color parsing: `color("181717") == Color(0xFF181717)`, `color("zzzzzz")` throw an error or process it as null (make `logo` return null).

- [ ] **Step 2: Run confirmation failed**

Run: `./gradlew :app:testDebugUnitTest --tests com.hmx.assistant.mcp.ui.McpLogosTest`
Expected: FAIL (`McpLogos` / `McpLogoData` is undefined.

- [ ] **Step 3: Implementation `McpLogos.kt`**

`logo(id)` Use `ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).apply { addPath(PathParser().parsePathString(d).toNodes(), fill = SolidColor(color)) }.build()`; `color(hex)` to manually parse `#RRGGBB`/`RRGGBB` → `Color(0xFF000000L or hex.toLong(16))`, non-6-digit hex throw `IllegalArgumentException`. `load(context)` Read `context.assets.open("mcp/mcp-logos.json")`, exception (missing/corrupted file) returns empty `McpLogos`.

- [ ] **Step 4: Operation confirmation passed**

Run: `./gradlew :app:testDebugUnitTest --tests com.hmx.assistant.mcp.ui.McpLogosTest`
Expected: PASS。

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/wangzan101/mika/mcp/ui/McpLogos.kt app/src/test/java/com/wangzan101/mika/mcp/ui/McpLogosTest.kt
git commit -m "feat(mcp): McpLogos 解析并懒加载品牌 logo 为 ImageVector"
```

---

### Task 3: `IconTile` / `ListRow` Brand self-coloring support

**Files:**
- Modify: `app/src/main/java/com/wangzan101/mika/ui/components/Rows.kt`（`IconTile`、`ListRow`）

**Interfaces:**
- Produces:
  - `IconTile(icon: ImageVector, tone: TileTone = TileTone.Neutral, brand: Boolean = false)`: `bg = BrandTileBg` (fixed light color `Color(0xFFF4F4F5)`), `fg = Color.Unspecified` (rendering vector's own color) when `brand=true`; otherwise maintain `tone.colors(...)`.
  - `ListRow(icon: ImageVector?, ..., brand: Boolean = false, ...)`: Transparently pass `brand` to `IconTile`.

- [ ] **Step 1: Modify `IconTile`** and add `brand` parameters and `BrandTileBg` constants (semantics above).

- [ ] **Step 2: Modify `ListRow`** to add `brand: Boolean = false` parameters and transparently transmit them (`if (icon != null) IconTile(icon, tone, brand)`).

- [ ] **Step 3: Compilation verification**

Run: `./gradlew :app:compileDebugKotlin`
Expected: BUILD SUCCESSFUL (There is no independent JVM test for this task. The behavior is verified on the Task 4/5 page and on the real machine.

- [ ] **Step 4: Commit**

```bash
git add app/src/main/java/com/wangzan101/mika/ui/components/Rows.kt
git commit -m "feat(ui): IconTile/ListRow 支持品牌自着色浅色 tile"
```

---

### Task 4: Three page access logo

**Files:**
- Modify: `app/src/main/java/com/wangzan101/mika/mcp/ui/McpCatalogScreen.kt` (preset near line 170)
- Modify: `app/src/main/java/com/wangzan101/mika/mcp/ui/McpServersScreen.kt` (line 111 server)
- Modify: `app/src/main/java/com/wangzan101/mika/mcp/ui/McpServerManageScreen.kt` (status line 94)

**Interfaces:**
- Consumes: `McpLogos.load(context)`、`McpLogos.logo(id)`、`ListRow(..., brand = ...)`。
- Rules (three places consistent): `val logo = presetIdOrNull?.let { logos.logo(it) }`; `ListRow(icon = logo ?: fallbackIcon, brand = logo != null, ...)`.
  - Directory: `fallbackIcon = McpCategory.icon(McpCategory.of(p))`, key is `p.id`.
  - List: `presetIdOrNull = server.presetId`, `fallbackIcon = MaxIcons.Link`.
  - Management page: `presetIdOrNull = config.presetId`, `fallbackIcon = MaxIcons.Link`.
- `val logos = remember(context) { McpLogos.load(context) }` (`context = LocalContext.current`) per screen.

- [ ] **Step 1: Access the directory page** (`McpCatalogScreen`).

- [ ] **Step 2: Access list page** (`McpServerList`).

- [ ] **Step 3: Access the management page** (`McpServerManageScreen`).

- [ ] **Step 4: Compilation + existing tests**

Run: `./gradlew :app:compileDebugKotlin :app:testDebugUnitTest --tests com.hmx.assistant.settings.McpCatalogAssetsTest`
Expected: BUILD SUCCESSFUL (the existing catalog test does not regress).

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/wangzan101/mika/mcp/ui/McpCatalogScreen.kt app/src/main/java/com/wangzan101/mika/mcp/ui/McpServersScreen.kt app/src/main/java/com/wangzan101/mika/mcp/ui/McpServerManageScreen.kt
git commit -m "feat(mcp): 目录/列表/管理页显示服务品牌 logo"
```

---

### Task 5: Signature notices + real machine verification

**Files:**
- Modify: `licenses/THIRD_PARTY_NOTICES.md`

- [ ] **Step 1: Add a signature entry** (Source / License: CC0 / Usage: `mcp-logos.json` The brand outline glyph in `mcp-logos.json`; indicate that the brand trademark belongs to the respective brand).

- [ ] **Step 2: Build APK**

Run: `./gradlew :app:assembleDebug`
Expected: BUILD SUCCESSFUL。

- [ ] **Step 3: Real device verification**

Install to the test machine, go to Settings › MCP Server › Service Directory, confirm: ① GitHub/Slack/Notion and other display brand outline + brand color (light color tile); ② A stdio default (such as Filesystem) without logo, return to Terminal/ classification icon; ③ Switch to dark mode, the dark brand (GitHub) is still readable on the light tile; ④ The connected GitHub (if any) in the server list displays the brand logo, and the custom server displays Link.

- [ ] **Step 4: Commit**

```bash
git add licenses/THIRD_PARTY_NOTICES.md
git commit -m "docs: 品牌 logo 第三方署名"
```

---

## Self-Review

- **Spec coverage**: Brand outline + brand color (Task 1/2), light color tile self-coloring (Task 3), three-page access (Task 4), signature (Task 5), pocket rules (Task 4 three places + Task 2 `logo==null` test), no Internet connection/no reference to image library/no touching of model fields (Global Constraints).
- **Type consistency**: `McpLogoData(d, color)`, `McpLogos.parse/load/logo(id): ImageVector?` are defined in Task 2, Task 4 is consumed in `logo(it)`, and the names are consistent.
- **Review Focus**: 5 each pin to Task 1 (clamp_color), Task 2 (unknown/ damaged/illegal hex), Task 4 (presetId null Return Link), Task 3 design (light color tile).
