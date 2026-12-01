package com.hmx.assistant.cap.sandbox

import com.hmx.assistant.core.workspace.SandboxTree
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.hmx.assistant.core.workspace.GatedFile
import com.hmx.assistant.core.workspace.SandboxPaths
import com.hmx.assistant.core.workspace.WorkspaceFileGate
import com.hmx.assistant.core.cap.sandbox.ShareRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream

/** A batch of files attached: [added] is (sandbox path, size), [rejected] is the name of the confiscated file (too large or unreadable). */
data class ImportResult(
    val added: List<Pair<String, Long>>,
    val rejected: List<String>,
    val failures: List<AttachmentFailure> = rejected.map { AttachmentFailure(it, AttachmentFailureReason.IO_ERROR) },
)

data class AttachmentFailure(val name: String, val reason: AttachmentFailureReason)

enum class AttachmentFailureReason { TOO_LARGE, LOW_DEVICE_SPACE, WORKSPACE_LIMIT, IO_ERROR }

/** There are two storage limits for a single file and a workspace; it is injected by the caller after setting the file, and the default is consistent with the historical hard-coded value. */
data class AttachmentLimits(
    val maxFileBytes: Long = Attachments.MAX_BYTES,
    val workspaceMaxBytes: Long = Attachments.WORKSPACE_MAX,
) {
    companion object { val DEFAULT = AttachmentLimits() }
}

/** Files attached by the user in the chat: copied into the current conversation workspace inbox/, and in the sandbox at /workspace/inbox/. */
object Attachments {
    const val MAX_BYTES = 200L shl 20
    const val MIN_FREE = 500L shl 20
    const val WORKSPACE_MAX = 4L shl 30
    private const val CHECK_EVERY = 16L shl 20
    private const val MAX_NAME = 120
    private const val TAG = "MaxAttachments"

    /** Remove path separators, control characters and format characters, retain Chinese characters and spaces, and no more than 120 characters; when there is nothing left, it is called attachment. */
    fun safeName(display: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < display.length) {
            val cp = display.codePointAt(i)
            i += Character.charCount(cp)
            if (cp == '/'.code || cp == '\\'.code || ShareRules.hiddenChar(cp)) continue
            sb.appendCodePoint(cp)
        }
        val name = sb.toString().trim().trimStart('.')
        // The length of the file system is calculated in bytes: the Chinese name is 120 characters and may exceed 255 bytes; the extension is retained when truncated
        return ShareRules.fitName(name.ifEmpty { "attachment" }, maxChars = MAX_NAME)
    }

    /** If there is already a file with the same name, add "(2)" "(3)"... and leave the extension at the end. */
    fun numbered(name: String, n: Int): String = WorkspaceFileGate.numbered(name, n)

    /**
     * Copy to inbox/; each file ≤ [AttachmentLimits.maxFileBytes](files exceeding it are deleted and recorded in rejected) under [workspace].
     * Check the space before starting each file (every 16 MB during copying): If the available space on the mobile phone is less than 500 MB, or the workspace exceeds [AttachmentLimits.workspaceMaxBytes], it will not be collected.
     * After [gate] create a new file in inbox/ (without overwriting, verify by handle): inbox cannot be written even if it is replaced by a link by the command in the sandbox; when it fails, only the file you created will be deleted.
     */
    suspend fun importInto(
        context: Context, uris: List<Uri>, workspace: File, gate: WorkspaceFileGate, tree: SandboxTree,
        freeBytes: () -> Long = { workspace.usableSpace }, workspaceBytes: () -> Long = { 0L },
        limits: AttachmentLimits = AttachmentLimits.DEFAULT,
    ): ImportResult = tree.shared { withContext(Dispatchers.IO) { // Written into files/sandbox/: mutually exclusive with reset
        val added = mutableListOf<Pair<String, Long>>()
        val failures = mutableListOf<AttachmentFailure>()
        for (uri in uris) {
            currentCoroutineContext().ensureActive()
            val display = displayName(context, uri) ?: uri.lastPathSegment ?: "attachment"
            val base = safeName(display)
            val result = importOne(workspace, gate, base, freeBytes, workspaceBytes, {
                context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open attachment")
            }, logFailure = { e ->
                Log.w(TAG, "Attachment import failed for \"$base\" (${e.javaClass.simpleName}: ${e.message})")
            }, limits = limits)
            added += result.added
            failures += result.failures
        }
        ImportResult(added, failures.map { it.name }, failures)
    } }

    private fun roomFailure(freeBytes: () -> Long, workspaceBytes: () -> Long, limits: AttachmentLimits): AttachmentFailureReason? = when {
        freeBytes() < MIN_FREE -> AttachmentFailureReason.LOW_DEVICE_SPACE
        workspaceBytes() > limits.workspaceMaxBytes -> AttachmentFailureReason.WORKSPACE_LIMIT
        else -> null
    }

    internal suspend fun importOne(
        workspace: File, gate: WorkspaceFileGate, base: String,
        freeBytes: () -> Long, workspaceBytes: () -> Long, open: () -> InputStream,
        onCopied: (Pair<String, Long>) -> Unit = {},
        logFailure: (Exception) -> Unit = {}, limits: AttachmentLimits = AttachmentLimits.DEFAULT,
    ): ImportResult {
        fun failure(e: Exception): ImportResult {
            logFailure(e)
            val reason = (e as? AttachmentLimitException)?.reason ?: AttachmentFailureReason.IO_ERROR
            return ImportResult(emptyList(), listOf(base), listOf(AttachmentFailure(base, reason)))
        }
        val copied = try {
            roomFailure(freeBytes, workspaceBytes, limits)?.let { throw AttachmentLimitException(it) }
            copyOne(workspace, gate, base, { roomFailure(freeBytes, workspaceBytes, limits) }, open, limits.maxFileBytes)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return failure(e)
        }
        return copied.use { file ->
            try {
                currentCoroutineContext().ensureActive()
                val entry = try { file.entry() } catch (e: Exception) {
                    file.delete()
                    return@use failure(e)
                }
                onCopied(entry)
                ImportResult(listOf(entry), emptyList())
            } catch (e: Throwable) {
                file.delete()
                throw e
            }
        }
    }

    private class AttachmentLimitException(val reason: AttachmentFailureReason) : IOException("Attachment storage limit reached: $reason")

    /** Keep the exact handles until the phone accepts the task, so a failed batch leaves no partial input. */
    suspend fun <T> withTaskFiles(
        sources: List<Pair<String, File>>, workspace: File, gate: WorkspaceFileGate, tree: SandboxTree,
        room: () -> Boolean, limits: AttachmentLimits = AttachmentLimits.DEFAULT,
        launch: (List<Pair<String, Long>>) -> T,
    ): T = tree.shared {
        val created = mutableListOf<GatedFile>()
        try {
            for ((name, source) in sources) {
                if (!room()) throw IOException("Not enough space for task attachments")
                created += copyOne(workspace, gate, safeName(name), { if (room()) null else AttachmentFailureReason.IO_ERROR }, { source.inputStream() }, limits.maxFileBytes)
            }
            launch(created.map { it.entry() })
        } catch (e: Throwable) {
            created.forEach { it.delete() }
            throw e
        } finally { created.forEach { it.close() } }
    }

    private suspend fun copyOne(workspace: File, gate: WorkspaceFileGate, base: String, room: () -> AttachmentFailureReason?,
        open: () -> InputStream, maxFileBytes: Long = MAX_BYTES): GatedFile {
        workspace.mkdirs()
        val (_, g) = gate.createNumbered(workspace, INBOX, base, max = 1000)
        var size = 0L
        try {
            open().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val r = input.read(buf)
                    if (r < 0) break
                    size += r
                    if (size > maxFileBytes) throw AttachmentLimitException(AttachmentFailureReason.TOO_LARGE)
                    if (size % CHECK_EVERY < r) room()?.let { throw AttachmentLimitException(it) }
                    g.write(if (r == buf.size) buf else buf.copyOf(r))
                }
            }
            return g
        } catch (e: Throwable) {
            try { g.delete() } finally { g.close() }
            throw e
        }
    }

    private fun GatedFile.entry() = "${SandboxPaths.WORKSPACE}/$INBOX/$name" to currentSize()

    private const val INBOX = "inbox"

    private fun displayName(context: Context, uri: Uri): String? =
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
}
