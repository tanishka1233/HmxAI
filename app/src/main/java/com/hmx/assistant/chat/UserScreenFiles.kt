package com.hmx.assistant.chat

import android.content.Context
import com.hmx.assistant.cap.sandbox.SandboxDirs
import com.hmx.assistant.cap.sandbox.WorkspaceKey
import com.hmx.assistant.core.screen.user.CapturedScreen
import com.hmx.assistant.core.screen.user.UserScreen
import com.hmx.assistant.core.screen.user.UserScreenJson
import com.hmx.assistant.core.screen.user.UserScreenSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * The screen sent by the user is stored along with the conversation: in the workspace of that conversation (`/workspace/screens/<number>.jpg` and `.json`), in the same place as the attachment.
 * When the dialog workspace is deleted, it disappears; commands in the sandbox can also read this picture. Reading and writing all go through the file gate in the workspace (if the command in the sandbox is replaced with a link, it cannot be read or written elsewhere).
 * Write with permission of the tree lock (and reset mutex).
 */
class UserScreenFiles(
    private val dirs: SandboxDirs,
    private val resolveWorkspace: (String) -> WorkspaceKey = WorkspaceKey::Conversation,
) {
    constructor(context: Context) : this(SandboxDirs(context), WorkspaceResolver.resolver(context))

    /** Save the conversation [conversationId] and return a numbered description. */
    suspend fun save(conversationId: String, shot: CapturedScreen): UserScreen = dirs.tree.shared {
        withContext(Dispatchers.IO) {
            val id = "s" + UUID.randomUUID().toString().replace("-", "").take(12)
            val screen = shot.screen.copy(id = id)
            val ws = dirs.workspace(resolveWorkspace(conversationId))
            ws.mkdirs()
            shot.jpeg?.let { dirs.gate.replace(ws, "$DIR/$id.jpg", it) }
            dirs.gate.replace(ws, "$DIR/$id.json", UserScreenJson.encode(screen).toByteArray())
            screen
        }
    }

    suspend fun screen(conversationId: String, id: String): UserScreen? = read(conversationId, "$id.json")?.let { UserScreenJson.decode(String(it)) }

    suspend fun image(conversationId: String, id: String): ByteArray? = read(conversationId, "$id.jpg")

    /** On the screen in this dialogue, assign the task to be taken by number. */
    fun source(conversationId: String): UserScreenSource = object : UserScreenSource {
        override suspend fun screen(id: String) = this@UserScreenFiles.screen(conversationId, id)
        override suspend fun image(id: String) = this@UserScreenFiles.image(conversationId, id)
    }

    private suspend fun read(conversationId: String, name: String): ByteArray? = withContext(Dispatchers.IO) {
        if (!SAFE.matches(name)) return@withContext null
        runCatching {
            dirs.gate.openRead(dirs.workspace(resolveWorkspace(conversationId)), "$DIR/$name").use { f ->
                if (f.size > MAX_BYTES) null else f.read(0, f.size.toInt())
            }
        }.getOrNull()
    }

    private companion object {
        const val DIR = "screens"
        const val MAX_BYTES = 20L shl 20
        val SAFE = Regex("^[A-Za-z0-9_-]{1,64}\\.(jpg|json)$")
    }
}
