package com.hmx.assistant.teach

import com.hmx.assistant.core.learn.teach.TeachCodec
import com.hmx.assistant.core.learn.teach.TeachSession
import com.hmx.assistant.core.learn.teach.TeachSkill
import com.hmx.assistant.core.learn.teach.TeachTrace
import com.hmx.assistant.core.workspace.AtomicFiles
import java.io.File

/** A demonstration track, leaving only the merged steps. Abandon, reject, delete or delete the entire directory after acceptance. */
class TeachFiles(dir: File) {
    private val root = File(dir, "teach")
    private val file = File(root, "session.json")

    @Synchronized fun load(): TeachSession? {
        if (!file.isFile) return null
        val text = try {
            file.readText()
        } catch (e: Exception) {
            delete()
            return null
        }
        val session = try {
            TeachCodec.decode(text)
        } catch (e: Exception) {
            delete()
            return null
        }
        if (!TeachSkill.ID.matches(session.id)) {
            delete()
            return null
        }
        val redacted = TeachTrace.redactStored(session)
        if (redacted != session) runCatching { save(redacted) }
        return redacted
    }

    @Synchronized fun save(session: TeachSession) {
        if (!TeachSkill.ID.matches(session.id)) return
        root.mkdirs()
        AtomicFiles.write(file, TeachCodec.encode(session), durable = false)
    }

    @Synchronized fun delete() {
        root.deleteRecursively()
    }
}
