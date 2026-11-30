package com.hmx.assistant.proactive

import com.hmx.assistant.core.proactive.NoticeJournal
import com.hmx.assistant.core.proactive.NoticeJournalData
import com.hmx.assistant.core.workspace.AtomicFiles
import com.hmx.assistant.settings.KeyCipher
import java.io.File
import java.io.IOException

/**
 * Notification log (the original text of the notification used to summarize the day's messages, see [com.hmx.assistant.core.proactive.NoticeJournal]) is encrypted in its entirety.
 * `proactive/journal.bin`(AES-GCM, officially `KeystoreKeyCipher("mika-proactive-journal")`), uses separate keys for topic pools and contacts.
 * Inside is the title and text of the notice, which should be kept for up to two days. Atomic rename after writing temporary file.
 *
 * One thing that is different from the topic pool: files that are really broken are deleted directly and are saved without changing the name - this is the original text sent by others, and there is no copy that cannot be seen or deleted.
 * If it cannot be read at the moment (the keystore is busy, there is an error in retrieving the key), it will be thrown out as usual, and the file will not move (which is considered bad, see [StoreCodec]); if it cannot be read all the time, and the file has not been written for two days, delete it.
 */
class NoticeJournalFile(dir: File, private val cipher: KeyCipher, private val clock: () -> Long = System::currentTimeMillis) : NoticeJournalStore {
    private val poolDir = File(dir, "proactive")
    private val file = File(poolDir, FILE)
    private val tmp = File(poolDir, "$FILE.tmp")

    /** Read out; there is no file, or the file is damaged (deleted) as null. */
    @Synchronized
    override fun load(): NoticeJournalData? {
        if (!file.exists()) return null
        val data = try {
            StoreCodec.read(file.readBytes(), cipher, NoticeJournalData.serializer(), VERSION)
        } catch (e: Exception) {
            // It cannot be read at the moment: the file does not move and is thrown as usual. But the original text should only be kept for two days - this document has not been written for two days, and it is all expired.
            // I can’t read it all the time and I can’t let it lie there forever: delete it.
            if (clock() - file.lastModified() > NoticeJournal.KEEP_MS) wipe()
            throw e
        }
        if (data == null) wipe()
        return data
    }

    @Synchronized
    override fun save(data: NoticeJournalData) {
        poolDir.mkdirs()
        val bytes = cipher.encrypt(StoreCodec.write(NoticeJournalData.serializer(), data, VERSION))
        AtomicFiles.write(file, bytes, durable = true, temp = tmp)
    }

    /** Delete the entire file (files and temporary files); you can also delete it even if it cannot be read. */
    @Synchronized
    override fun wipe() {
        for (f in listOf(file, tmp)) if (f.exists() && !f.delete()) throw IOException("could not delete ${f.name}")
    }

    companion object {
        /** What version is this save currently written in? If you read a newer version, don’t touch it (see [StoreCodec]). Add one when the writing method has been changed, old code will make errors when reading, or things are lost. */
        const val VERSION = 1
        const val FILE = "journal.bin"
        const val KEY_ALIAS = "mika-proactive-journal"
    }
}
