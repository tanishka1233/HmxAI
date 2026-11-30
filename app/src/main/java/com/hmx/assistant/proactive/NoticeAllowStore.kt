package com.hmx.assistant.proactive

import com.hmx.assistant.core.workspace.AtomicFiles
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.*

/**
 * Active ability to read notifications of which App: package name whitelist, own JSON file, complete atomic replacement. Default is empty: read none.
 *
 * The file cannot be read (it is broken, it was written by a newer version) and is counted as empty - I would rather read less; but this does not mean that the user has not selected any one: [readable] At this time, it is false,
 * You cannot use this empty list to delete things that have been saved elsewhere (see LearnRunner.poke). The next time the user changes the list, write it as usual, and it will be readable later.
 *
 * When writing cannot continue (the storage is full, etc.), lean to the side with less reading: removing a App will still take effect in the memory (it will no longer be read in this run), adding a App will not take effect;
 * Both methods truthfully say that they are not saved ([setAllowed] return false) and are not thrown out. The unsaved "removal" must be made up after restarting, see [AllowEdits].
 */
class NoticeAllowStore(private val file: File) {
    /** Is the list really read out (if there is no file, it means it is read out: it is empty). */
    @Volatile var readable: Boolean = true
        private set

    private val mutable = MutableStateFlow(load())
    val state: StateFlow<Set<String>> = mutable.asStateFlow()

    fun current(): Set<String> = mutable.value

    /**
     * The list in the memory is less than the list in the file (there are "removed" names that are not saved): The next time you change the list, write it again regardless of whether it has changed or not.
     * The page prompts the user to make another selection - as long as it has not been written, it will continue to prompt, regardless of whether the most recent change was successful or not.
     */
    @Volatile var dirty = false
        private set

    /**
     * Read or not read this App notification. Return whether it has been saved (the list is already like this and the files are correct, so there is no need to write it down, it is considered saved).
     * When it is not saved: the removed items will still be removed from the memory, and the added items will not be added (this App is not affected and is still counted as it is already in the list).
     */
    @Synchronized fun setAllowed(pkg: String, allowed: Boolean): Boolean {
        val now = current()
        val next = if (allowed) now + pkg else now - pkg
        if (next == now && !dirty) return true
        if (persist(next)) return true
        if (!allowed) {
            mutable.value = next
            dirty = true
            return false
        }
        // What is not written is just the "remove" of other App: this App is already in the list and is also in the file.
        return next == now
    }

    @Synchronized fun clear(): Boolean {
        if (persist(emptySet())) return true
        mutable.value = emptySet()
        dirty = true
        return false
    }

    /** Write down the whole copy; only replace the copy in memory when it is done. If writing cannot continue (the storage is full and the directory cannot be written), false will be returned, and the memory will not move. */
    private fun persist(next: Set<String>): Boolean {
        try {
            file.parentFile?.mkdirs()
            val json = buildJsonObject {
                put("version", 1)
                put("allowed", JsonArray(next.sorted().map(::JsonPrimitive)))
            }
            // First download and then replace: After a power outage, an empty file will not be left to replace the original list.
            AtomicFiles.write(file, json.toString(), durable = true)
        } catch (e: java.io.IOException) {
            return false
        } catch (e: SecurityException) {
            return false
        }
        readable = true
        dirty = false
        mutable.value = next
        return true
    }

    private fun load(): Set<String> {
        if (!file.exists()) return emptySet()
        return runCatching {
            val o = Json.parseToJsonElement(file.readText()).jsonObject
            require(o["version"]?.jsonPrimitive?.int == 1)
            o.getValue("allowed").jsonArray.map { it.jsonPrimitive.content }.toSet()
        }.getOrElse {
            readable = false
            emptySet()
        }
    }
}

/** The user selected "Don't read" and the list file was not written App (only the package name): It is stored in the preferences and will be followed after restarting. */
interface AllowRevokes {
    var allowRevoked: Set<String>
}

/**
 * Two steps to change the list: write the list file; if "not read" is not written, record this App into [AllowRevokes].
 * If you don't remember it, it will not be read in this run, but it is still in the file. It will be read again when the process is restarted, and the user does not know.
 *
 * This note is just my best effort: if the list cannot be written down, it is probably because the storage is full, and at that time, the preferences may not be written down (I don’t know whether it is written down or not).
 * The real clue is the sentence on the page "Not saved, please choose again" - as long as the list has not been written, it will always be there ([NoticeAllowStore.dirty]).
 */
internal object AllowEdits {
    /** Read or not read this App: returns whether the list file is saved (see [NoticeAllowStore.setAllowed]). */
    fun set(store: NoticeAllowStore, revokes: AllowRevokes, pkg: String, allowed: Boolean): Boolean {
        val saved = store.setAllowed(pkg, allowed)
        val pending = revokes.allowRevoked
        val next = when {
            !allowed && !saved -> pending + pkg
            saved -> pending - pkg
            else -> pending
        }
        if (next != pending) revokes.allowRevoked = next
        return saved
    }

    /** When starting up: Remove the "not read" items that were not saved last time from the list in the memory, and then try to write them again; those that have been written will not be remembered. Tune in before reading any notifications. */
    fun replay(store: NoticeAllowStore, revokes: AllowRevokes) {
        val pending = revokes.allowRevoked
        if (pending.isEmpty()) return
        val left = pending.filterNot { store.setAllowed(it, false) }.toSet()
        if (left != pending) revokes.allowRevoked = left
    }
}
