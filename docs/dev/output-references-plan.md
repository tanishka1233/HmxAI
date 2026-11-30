# Output Reference Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Allows the files (charts/reports/audio/screenshots) produced by the model in `/workspace` to be referenced, rendered, and clicked like "user attachments" in chat.

**Architecture:** Three small pieces - ① Extract the `/workspace/...` reference from the Markdown returned by the model (pure logic, JVM testable); ② Parse the reference into "type + host file"; ③ The chat page reuses the photo grid/file card rendering of `AttachmentMessage` and clicks away `FileViewerScreen`. Add another prompt word to guide the model to use it this way.

**Tech Stack:** Kotlin + Jetpack Compose; commonmark (depends) does Markdown parsing; `SandboxPort.hostPath` does path parsing; `ViewerKinds`/`AttachmentMessage`/`FileViewerScreen` reuse.

**Spec:** `docs/dev/output-references.md`

## Global Constraints

- The reference is the `/workspace/...` path itself, without introducing URL scheme or adding a new line of text convention.
- Session level: Reuse the current status `workspace: () -> String` (dialogue ID), clear it when the dialogue ends, and do not persist across sessions.
- The sandbox security boundary is not changed: the parsed path still has to pass `SandboxPaths.normalize` / `hostPath` (cross-border and link escapes are not counted as references).
- All new strings go to `R.string`, and 11 languages ​​are added (i18n will be checked in the test).

## Review Focus

| Input/Situation | Desired Behavior |
|---|---|
| 引用是 `![alt](/workspace/a.png)`（图片）或 `[名](/workspace/a.csv)`（链接） | 两种都抽出 `/workspace/...` |
| `/workspace/c` are mentioned nakedly in the text (not Markdown pictures/links) | Do not count as quotations |
| Path with `..`, or `hostPath` returns null (out of bounds/escape/does not exist) | This reference does not render or crash |
| The file is non-media such as .csv/.pdf/.py | Draw a file card (not a photo grid) and click to preview |
| The file no longer exists (after clearing the session) | The card displays "Expired" or does not render or collapse. |

---

### Task 1: Extract the `/workspace` reference in Markdown (pure logic)

**Files:**
- Modify: `app/src/main/java/com/hmx/assistant/ui/MarkdownModel.kt`
- Test: `app/src/test/java/com/hmx/assistant/ui/MarkdownModelTest.kt` (add if already exists)

**Interfaces:**
- Produces: `fun MarkdownModel.workspaceRefs(markdown: String): List<String>` — Returns the paths starting with `/workspace` in `destination` of all `Image`/`Link` nodes in Markdown (in order of appearance, deduplicated, leaving the original with the `/workspace` prefix).

- [ ] **Step 1: Write failed test**

```kotlin
@Test fun workspaceRefsExtractsImageAndLink() {
    assertEquals(
        listOf("/workspace/a.png", "/workspace/b.csv"),
        MarkdownModel.workspaceRefs("看图 ![图](/workspace/a.png) 和 [报告](/workspace/b.csv)"),
    )
}
@Test fun workspaceRefsIgnoresBareTextAndHttp() {
    assertEquals(emptyList<String>(), MarkdownModel.workspaceRefs("文件在 /workspace/c 里，外链 https://x.com/a.png"))
}
@Test fun workspaceRefsDeduplicates() {
    assertEquals(listOf("/workspace/a.png"), MarkdownModel.workspaceRefs("![x](/workspace/a.png) ![y](/workspace/a.png)"))
}
```

- [ ] **Step 2: Failed to run test to confirm**

Run: `./gradlew :app:testDebugUnitTest --tests "com.hmx.assistant.ui.MarkdownModelTest"`
Expected: compilation failed / `workspaceRefs` undefined

- [ ] **Step 3: Implementation `MarkdownModel.workspaceRefs(markdown: String): List<String>`**

Use the used commonmark `Parser` to parse, traverse `Image` and `Link` nodes, take `destination` and those starting with `/workspace`, and remove duplicates in order. The rest Markdown (code blocks, plain text) naturally do not generate Image/Link nodes and require no special processing.

- [ ] **Step 4: Run the test to confirm it passed**

Run: Same as above
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/hmx/assistant/ui/MarkdownModel.kt app/src/test/java/com/hmx/assistant/ui/MarkdownModelTest.kt
git commit -m "feat(markdown): 抽出回复里的 /workspace 引用"
```

---

### Task 2: Parse the reference into "type + host file"

**Files:**
- Create: `app/src/main/java/com/hmx/assistant/chat/ui/WorkspaceRef.kt` (or merge into existing attachment file, see below)
- Test: `app/src/test/java/com/hmx/assistant/chat/ui/WorkspaceRefTest.kt`

**Interfaces:**
- Consumes: `MarkdownModel.workspaceRefs(markdown)`（Task 1）
- Produces:
  ```kotlin
  data class WorkspaceRef(val path: String, val host: java.io.File, val kind: ViewerKind)
  fun resolveWorkspaceRefs(sandbox: SandboxPort, workspace: String, refs: List<String>): List<WorkspaceRef>
  ```
  `kind` Use `ViewerKinds` (Image / others), the audio can be merged later; `host` is obtained from `sandbox.hostPath(workspace, ref, forWrite=false)`, and when it is null, the reference is discarded.

- [ ] **Step 1: Write failed test** (use fake `SandboxPort`, `hostPath` to return `File` for existing paths, and null for out-of-bounds/`..`)

```kotlin
@Test fun resolveWorkspaceRefsDropsInvalid() {
    // fake hostPath: /workspace/a.png -> file, /workspace/../x -> null
    val r = resolveWorkspaceRefs(fake, "conv1", listOf("/workspace/a.png", "/workspace/../x"))
    assertEquals(listOf("/workspace/a.png"), r.map { it.path })
}
```

- [ ] **Step 2: Failed to run test to confirm**

Run: `./gradlew :app:testDebugUnitTest --tests "com.hmx.assistant.chat.ui.WorkspaceRefTest"`
Expected: FAIL (type/function undefined)

- [ ] **Step 3: Implementation `resolveWorkspaceRefs`**

For each ref: first `SandboxPaths.normalize(ref)` determines whether it still starts with `/workspace`, then `hostPath`, and discards null; `kind = ViewerKinds.of(null, host.name)`.

- [ ] **Step 4: 跑测试确认通过** → **Step 5: Commit**（`feat: 解析 /workspace 引用为宿主文件与类型`）

---

### Task 3: Chat page rendering output reference

**Files:**
- Modify: Rendering entry for helper messages (`ChatScreen.kt` or Message rendering near `MarkdownText.kt`, and rendering primitives for `AttachmentMessage.kt`
- Test: manual verification + Task 1/2 of the JVM test cover (Compose UI do not build instrumentation)

**Interfaces:**
- Consumes: `MarkdownModel.workspaceRefs`（Task 1）、`resolveWorkspaceRefs`（Task 2）

- [ ] **Step 1: Connect the reference at the assistant message rendering**

If there is a `/workspace` reference in the model reply, press the `AttachmentMessage` photo grid (picture) + file card (non-picture) rendering under the Markdown text; click to open `FileViewerScreen` (reuse the existing opening logic, including workspace addressing).

- [ ] **Step 2: 手动/UI 验证**：让模型写 `![图](/workspace/a.png)` 与 `[表](/workspace/b.csv)`，确认聊天里分别渲染成照片缩略图与文件卡片、点开能预览。

- [ ] **Step 3: Commit**（`feat: 聊天渲染 /workspace 产出引用`）

---

### Task 4: Prompt word guidance

**Files:**
- Modify: Paragraph related to "File/Workspace" in the system prompt (corresponding file under `core/src/main/resources/prompts/`)

- [ ] **Step 1: Add a guide**

告诉模型：写到 `/workspace` 的图片/文件，在回复里用 Markdown `![描述](/workspace/xxx.png)` 或 `[文件名](/workspace/xxx.csv)` 写出来，就会在聊天里渲染；展示给用户时优先用它而不是 `share_file`。

- [ ] **Step 2: Run prompt-surface / DocsConsistency related tests**

Run: `./gradlew :core:test`
Expected: If relevant prompt snapshot test is updated, the rest PASS

- [ ] **Step 3: Commit**（`feat(prompt): 引导模型引用 /workspace 产出`）

---

## Self-Review Conclusion

- Cover spec three small blocks + prompt words, no omissions.
- Task 1 is pure logic, JVM testable, and is the anchor point of the entire link; Task 3 is Compose UI, which is mainly based on manual verification, so the testable logic (parsing/analysis) is reduced to Task 1/2.
- Review Focus The five items fall into Task 1 (bare text/http no accidental drawing, de-duplication), Task 2 (cross-border/non-existent discard), Task 3 (non-media card drawing, no collapse after failure).
