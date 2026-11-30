package com.hmx.assistant.memory

import com.hmx.assistant.core.learn.memory.ProfileBackend
import com.hmx.assistant.core.learn.memory.ProfileEntry
import com.hmx.assistant.core.workspace.AtomicFiles
import com.hmx.assistant.settings.KeyCipher
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/** User portrait file separate from ordinary memory; full atomic replacement, retaining the replaced entries. */
class FileProfileBackend(private val file: File, private val cipher: KeyCipher) : ProfileBackend {
    private val codec = ListSerializer(ProfileEntry.serializer())

    @Synchronized override fun read(): List<ProfileEntry> =
        if (!file.exists()) emptyList() else Json.decodeFromString(codec, cipher.decrypt(file.readBytes()).toString(Charsets.UTF_8))

    @Synchronized override fun write(entries: List<ProfileEntry>) {
        file.parentFile.mkdirs()
        AtomicFiles.write(file, cipher.encrypt(Json.encodeToString(codec, entries).toByteArray(Charsets.UTF_8)), durable = false)
    }
}
