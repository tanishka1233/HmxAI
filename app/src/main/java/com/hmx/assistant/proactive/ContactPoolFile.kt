package com.hmx.assistant.proactive

import com.hmx.assistant.core.proactive.ContactPoolData
import com.hmx.assistant.core.workspace.AtomicFiles
import com.hmx.assistant.settings.KeyCipher
import java.io.File
import java.io.IOException

/**
 * The summarized contacts are encrypted in their entirety into `proactive/contacts.bin`(AES-GCM, officially used `KeystoreKeyCipher("mika-proactive-contacts")`),
 * Separate from the topic pool ([TopicPoolFile]), each uses its own key. It contains other people’s display names (notification titles), type and relationship tickets, dates, and connected topics id,
 * There is also an identity id that has been deleted and "no longer recorded"; there is no original message. Follow [com.hmx.assistant.memory.EncryptedMemoryFile]'s approach:
 * After writing the temporary file, rename it atomically; if it is indeed broken, rename it and save it from scratch; if it cannot be read at the moment (the keystore is busy, there is an error in retrieving the key), it will be thrown as usual, and the file will not move (which is considered bad [StoreCodec]).
 * The old files saved are the same as [TopicPoolFile] and will be deleted when the user deletes things.
 */
class ContactPoolFile(dir: File, private val cipher: KeyCipher, private val clock: () -> Long = System::currentTimeMillis) : ContactPoolStore {
    private val poolDir = File(dir, "proactive")
    private val file = File(poolDir, FILE)
    private val tmp = File(poolDir, "$FILE.tmp")

    /** Read out; no file is empty. Bad files will also be empty after being saved. */
    @Synchronized
    override fun load(): ContactPoolData {
        if (!file.exists()) return ContactPoolData()
        val bytes = file.readBytes() // failure to read is an IO fault; throw as usual
        return StoreCodec.read(bytes, cipher, ContactPoolData.serializer(), VERSION) ?: run {
            moveAside()
            ContactPoolData()
        }
    }

    @Synchronized
    override fun save(data: ContactPoolData) {
        poolDir.mkdirs()
        val bytes = cipher.encrypt(StoreCodec.write(ContactPoolData.serializer(), data, VERSION))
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
        /** What version is this save currently written in? If you read a newer version, don’t touch it (see [StoreCodec]). Add one when the writing method has been changed, old code will make errors when reading, or things are lost. */
        const val VERSION = 1
        const val FILE = "contacts.bin"
        const val KEY_ALIAS = "mika-proactive-contacts"
    }
}
