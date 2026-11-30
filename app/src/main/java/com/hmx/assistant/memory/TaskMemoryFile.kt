package com.hmx.assistant.memory

import android.security.keystore.UserNotAuthenticatedException
import com.hmx.assistant.core.learn.memory.TaskMemory
import com.hmx.assistant.core.learn.memory.TaskMemoryPersistence
import com.hmx.assistant.core.workspace.AtomicFiles
import com.hmx.assistant.settings.KeyCipher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.security.KeyStoreException
import java.security.ProviderException

/**
 * The cross-session task summary is encrypted into `task_memory/task_memory.bin`(AES-GCM, the key is given by the caller, and it is officially used `KeystoreKeyCipher("mika-memory")`).
 * The same method as the memory file: rename the temporary file atomically after writing it. If it cannot be opened (the key is lost) or the content is damaged, it will not be overwritten. Rename it and save it, and start from scratch.
 * This is the experience cache written by the machine. If it is broken, it will silently start from empty and no prompt will be played.
 */
class TaskMemoryFile(
    dir: File,
    private val cipher: KeyCipher,
    private val clock: () -> Long,
) : TaskMemoryPersistence {
    private val memDir = File(dir, "task_memory")
    private val file = File(memDir, FILE)
    private val tmp = File(memDir, "$FILE.tmp")
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(TaskMemory.serializer())

    @Synchronized
    override fun load(): List<TaskMemory> {
        if (!file.exists()) return emptyList()
        val bytes = file.readBytes()
        return try {
            json.decodeFromString(serializer, cipher.decrypt(bytes).toString(Charsets.UTF_8))
        } catch (e: Exception) {
            // The temporary unavailability of the keystore does not mean that the file is damaged: throw it, read it again next time, and never save it separately.
            if (e is UserNotAuthenticatedException || e is KeyStoreException || e is ProviderException) throw e
            moveAside()
            emptyList()
        }
    }

    @Synchronized
    override fun save(items: List<TaskMemory>) {
        memDir.mkdirs()
        val bytes = cipher.encrypt(json.encodeToString(serializer, items).toByteArray(Charsets.UTF_8))
        AtomicFiles.write(file, bytes, durable = true, temp = tmp)
    }

    /** "Clear All": Delete task summary files (including saved bad files). Key reconstruction is done by the caller after deleting the alias. */
    @Synchronized
    fun wipe() {
        memDir.listFiles()?.forEach { it.delete() }
    }

    private fun moveAside() {
        AtomicFiles.quarantine(file, AtomicFiles.Quarantine.MoveBroken, now = clock())
    }

    private companion object {
        const val FILE = "task_memory.bin"
    }
}
