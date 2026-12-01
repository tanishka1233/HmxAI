package com.hmx.assistant.proactive

import com.hmx.assistant.core.proactive.DigestData
import com.hmx.assistant.core.workspace.AtomicFiles
import com.hmx.assistant.settings.KeyCipher
import java.io.File
import java.io.IOException

/**
 * The sentences summarized from the day's news (see [com.hmx.assistant.core.proactive.DigestPool]) are encrypted in their entirety into `proactive/digest.bin`
 * (AES-GCM, formally `KeystoreKeyCipher("mika-proactive-digest")`). The sentence is written by the model according to the notice, and it talks about things sent by others:
 * Just like the notification log, files that are indeed corrupted are deleted directly and saved without changing the name; files that cannot be read at the moment (the keystore is busy or there is an error in retrieving the key) are thrown as usual, and the file does not move——
 * What are considered bad views [StoreCodec].
 */
class DigestFile(dir: File, private val cipher: KeyCipher) : DigestStore {
    private val poolDir = File(dir, "proactive")
    private val file = File(poolDir, FILE)
    private val tmp = File(poolDir, "$FILE.tmp")

    @Synchronized
    override fun load(): DigestData {
        if (!file.exists()) return DigestData()
        val bytes = file.readBytes() // failure to read is an IO fault; throw as usual
        return StoreCodec.read(bytes, cipher, DigestData.serializer(), VERSION) ?: run {
            wipe()
            DigestData()
        }
    }

    @Synchronized
    override fun save(data: DigestData) {
        poolDir.mkdirs()
        val bytes = cipher.encrypt(StoreCodec.write(DigestData.serializer(), data, VERSION))
        AtomicFiles.write(file, bytes, durable = true, temp = tmp)
    }

    @Synchronized
    override fun wipe() {
        for (f in listOf(file, tmp)) if (f.exists() && !f.delete()) throw IOException("could not delete ${f.name}")
    }

    companion object {
        /** What version is this save currently written in? If you read a newer version, don’t touch it (see [StoreCodec]). Add one when the writing method has been changed, old code will make errors when reading, or things are lost. */
        const val VERSION = 1
        const val FILE = "digest.bin"
        const val KEY_ALIAS = "mika-proactive-digest"
    }
}
