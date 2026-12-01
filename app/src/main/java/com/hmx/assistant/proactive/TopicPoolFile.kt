package com.hmx.assistant.proactive

import com.hmx.assistant.core.proactive.TopicPoolData
import com.hmx.assistant.core.workspace.AtomicFiles
import com.hmx.assistant.settings.KeyCipher
import java.io.File
import java.io.IOException

/**
 * The summarized topic pool is encrypted in its entirety into `proactive/topics.bin` (AES-GCM, officially used as `KeystoreKeyCipher("mika-proactive-topics")`).
 * It only contains the topic name, category, count and time, without the original text of the notice. Follow [com.hmx.assistant.memory.EncryptedMemoryFile]'s approach:
 * After writing the temporary file, rename it atomically; if it is indeed broken, rename it and save it from scratch; if it cannot be read at the moment (the keystore is busy, there is an error in retrieving the key), it will be thrown as usual, and the file will not move (which is considered bad [StoreCodec]).
 * The old saved file cannot be seen on the interface and cannot be read back. It is just left behind: when the user deletes anything, it will be deleted ([dropBroken]), and when the user "clears all", the entire file will be deleted ([wipe]).
 */
class TopicPoolFile(dir: File, private val cipher: KeyCipher, private val clock: () -> Long = System::currentTimeMillis) : TopicPoolStore {
    private val poolDir = File(dir, "proactive")
    private val file = File(poolDir, FILE)
    private val tmp = File(poolDir, "$FILE.tmp")

    /** Read out; no files for empty pool. Bad files will also be empty pools after being saved. */
    @Synchronized
    override fun load(): TopicPoolData {
        if (!file.exists()) return TopicPoolData()
        val bytes = file.readBytes() // failure to read is an IO fault; throw as usual
        return StoreCodec.read(bytes, cipher, TopicPoolData.serializer(), VERSION) ?: run {
            moveAside()
            TopicPoolData()
        }
    }

    @Synchronized
    override fun save(data: TopicPoolData) {
        poolDir.mkdirs()
        val bytes = cipher.encrypt(StoreCodec.write(TopicPoolData.serializer(), data, versionOf(data)))
        AtomicFiles.write(file, bytes, durable = true, temp = tmp)
    }

    /** Delete the old saved file (`$FILE.broken-…`). */
    @Synchronized
    override fun dropBroken() {
        poolDir.listFiles { f -> f.name.startsWith("$FILE.broken-") }.orEmpty().forEach(::delete)
    }

    /** Delete the entire file: files, temporary files, and old files saved elsewhere. */
    @Synchronized
    override fun wipe() {
        delete(file)
        delete(tmp)
        dropBroken()
    }

    private fun delete(f: File) {
        if (f.exists() && !f.delete()) throw IOException("could not delete ${f.name}")
    }

    private fun moveAside() {
        AtomicFiles.quarantine(file, AtomicFiles.Quarantine.MoveBroken, now = clock())
    }

    companion object {
        /**
         * What version is this save currently written in? If you read a newer version, don’t touch it (see [StoreCodec]). Add one when the writing method has been changed, old code will make errors when reading, or things are lost.
         * Version 2: Added merged topic names ([TopicPoolData.merged]). Only the code of version 1 can be read in, but it will be lost the next time it is saved.
         * The merged name will be renamed into a new topic.
         */
        const val VERSION = 2

        /** Which version should this content be written in? If it is exactly the same as the first version without deleted names, just write 1 (it can still be read if you switch back to the old version). */
        fun versionOf(data: TopicPoolData): Int = if (data.merged.isEmpty()) 1 else VERSION
        const val FILE = "topics.bin"
        const val KEY_ALIAS = "mika-proactive-topics"
    }
}
