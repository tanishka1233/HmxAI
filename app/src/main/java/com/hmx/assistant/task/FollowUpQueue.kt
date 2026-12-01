package com.hmx.assistant.task

import com.hmx.assistant.core.run.Attendance
import com.hmx.assistant.core.run.ChannelPeer
import com.hmx.assistant.core.run.RunOrigin
import com.hmx.assistant.core.run.RunProvenance
import com.hmx.assistant.core.workspace.AtomicFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File

/** The origin of queued items: The user explicitly selected "queue", or the guide did not catch up with the end of the current task and could only queue to the next item. */
enum class QueuedSource { Explicit, Fallback }

/**
 * If you are waiting for the next thing to start in this dialogue: the user selected the queue, or did not have time to hand over the guidance of the current task.
 * [claimed] Only in memory: the service has been taken away and is being registered to run; the process is killed at this time, and it is still pending after restarting (it would rather be rerun than lost).
 */
data class QueuedFollowUp(
    val id: String,
    val conversationId: String,
    val text: String,
    val createdAt: Long = 0L,
    val source: QueuedSource = QueuedSource.Explicit,
    val claimed: Boolean = false,
    /** Queuing cannot change the task identity; after recovery, it will still be executed, restored and applied according to the original channel, and the corresponding unlocking policy will be applied. */
    val provenance: RunProvenance = RunProvenance(),
    val channelPeer: ChannelPeer? = null,
    val channelMessageId: String? = null,
)

/** The method of placing queued items into disk was replaced by memory implementation in the test. */
interface FollowUpQueueStore {
    fun load(): List<QueuedFollowUp>
    fun save(items: List<QueuedFollowUp>)
}

/** Only exists for in-memory queues, tests and the default dependencies of `FollowUpQueue`. */
class MemoryFollowUpQueueStore(initial: List<QueuedFollowUp> = emptyList()) : FollowUpQueueStore {
    private var items = initial.toList()
    @Synchronized override fun load(): List<QueuedFollowUp> = items
    @Synchronized override fun save(items: List<QueuedFollowUp>) { this.items = items.toList() }
}

/**
 * App Queuing ledger in the private directory: for each addition or deletion, a temporary file is first written, placed on the disk, and then replaced atomically.
 * When it cannot be read, move the original file to `.corrupt-<timestamp>` and keep it as an empty queue, without covering files that the user may still want to see.
 * `claimed` Not dropped: The process is killed after it is taken away but before it is run and registered. This item is still to be processed after restarting.
 */
class FileFollowUpQueueStore(private val file: File) : FollowUpQueueStore {
    @Synchronized override fun load(): List<QueuedFollowUp> {
        if (!file.isFile) return emptyList()
        return runCatching {
            Json.parseToJsonElement(file.readText()).jsonArray.mapNotNull { element ->
                val o = element as? JsonObject ?: return@mapNotNull null
                val id = o["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val conversationId = o["conversationId"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val text = o["text"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                QueuedFollowUp(
                    id = id,
                    conversationId = conversationId,
                    text = text,
                    createdAt = o["createdAt"]?.jsonPrimitive?.longOrNull ?: 0L,
                    source = QueuedSource.entries.firstOrNull { it.name == o["source"]?.jsonPrimitive?.contentOrNull }
                        ?: QueuedSource.Explicit,
                    provenance = provenance(o),
                    channelPeer = channelPeer(o),
                    channelMessageId = o["channelMessageId"]?.jsonPrimitive?.contentOrNull,
                )
            }.distinctBy { it.id }
        }.getOrElse {
            // Keep bad files, don't let the next write overwrite them; add a serial number when the same millisecond repeats
            runCatching { AtomicFiles.quarantine(file, AtomicFiles.Quarantine.RenameCorrupt) }
            emptyList()
        }
    }

    @Synchronized override fun save(items: List<QueuedFollowUp>) {
        file.parentFile?.mkdirs()
        val json = JsonArray(items.map { q ->
            buildJsonObject {
                put("id", q.id)
                put("conversationId", q.conversationId)
                put("text", q.text)
                put("createdAt", q.createdAt)
                put("source", q.source.name)
                put("provenance", buildJsonObject {
                    put("origin", q.provenance.origin.name)
                    put("attendance", q.provenance.attendance.name)
                })
                q.channelPeer?.let { peer -> put("channelPeer", buildJsonObject {
                    put("channelId", peer.channelId)
                    put("peerId", peer.peerId)
                    put("threadId", peer.threadId)
                }) }
                put("channelMessageId", q.channelMessageId)
            }
        }).toString()
        if (!AtomicFiles.write(file, json, durable = true, move = AtomicFiles.Move.Rename)) {
            AtomicFiles.tempFor(file).delete()
            error("follow-up queue rename failed")
        }
    }

    private fun provenance(o: JsonObject): RunProvenance {
        val value = o["provenance"] as? JsonObject ?: return RunProvenance()
        return RunProvenance(
            origin = RunOrigin.entries.firstOrNull { it.name == value["origin"]?.jsonPrimitive?.contentOrNull }
                ?: RunOrigin.Ui,
            attendance = Attendance.entries.firstOrNull { it.name == value["attendance"]?.jsonPrimitive?.contentOrNull }
                ?: Attendance.Present,
        )
    }

    private fun channelPeer(o: JsonObject): ChannelPeer? {
        val peer = o["channelPeer"] as? JsonObject ?: return null
        return runCatching {
            ChannelPeer(
                peer.getValue("channelId").jsonPrimitive.content,
                peer.getValue("peerId").jsonPrimitive.content,
                peer.getValue("threadId").jsonPrimitive.content,
            )
        }.getOrNull()
    }
}

/**
 * Persistence FIFO: of the next task in the same conversation that the user explicitly queued and bootstrapped fallback are here.
 * The service only takes one item at a time according to the conversation ([claimNext]); register and run after taking it, and then [remove] when it actually starts to execute.
 * `changes` is the only source seen by the interface (including items that have been claim and not yet remove, and the interface is hidden by `claimed`).
 */
class FollowUpQueue(private val store: FollowUpQueueStore = MemoryFollowUpQueueStore()) {
    private val _changes = MutableStateFlow(store.load())
    val changes: StateFlow<List<QueuedFollowUp>> = _changes.asStateFlow()

    /** Press id idempotent: when the same sentence is added to the queue again, it will be replaced by a new version without claim (for sending and finishing races). */
    @Synchronized
    fun add(item: QueuedFollowUp): Boolean {
        val current = _changes.value
        val next = if (current.any { it.id == item.id }) {
            current.map { if (it.id == item.id) item.copy(claimed = false) else it }
        } else current + item.copy(claimed = false)
        return publish(next)
    }

    /** User cancellation: Already claim (starting) cannot be canceled. */
    @Synchronized
    fun cancel(id: String): QueuedFollowUp? {
        val item = _changes.value.firstOrNull { it.id == id && !it.claimed } ?: return null
        return if (publish(_changes.value.filterNot { it.id == id })) item else null
    }

    /**
     * Remove an item: Only give items that are free in the current conversation and do not have claim; only look at that conversation when [onlyConversation] is given.
     * When no dialogue is given, at most one item can be taken from each dialogue (in order of queue). claim Does not drop the disk: If it dies before registration, it will be retried. After registration, followUpId in the running record will be used to remove duplicates.
     */
    @Synchronized
    fun claimNext(isFree: (String) -> Boolean, onlyConversation: String? = null,
        alreadyStarted: (QueuedFollowUp) -> Boolean = { false }): List<QueuedFollowUp> {
        val picked = mutableListOf<QueuedFollowUp>()
        val conversations = mutableSetOf<String>()
        for (item in _changes.value) {
            if (item.claimed || alreadyStarted(item)) continue
            if (onlyConversation != null && item.conversationId != onlyConversation) continue
            if (!conversations.add(item.conversationId)) continue
            if (!isFree(item.conversationId)) { conversations.remove(item.conversationId); continue }
            picked += item
            if (onlyConversation != null) break
        }
        if (picked.isEmpty()) return emptyList()
        val ids = picked.map { it.id }.toSet()
        _changes.value = _changes.value.map { if (it.id in ids) it.copy(claimed = true) else it }
        return picked
    }

    /** The run is started, the registered run needs to be deduplicated, or the capacity queue is cancelled: remove this item from the ledger and place it on the disk. */
    @Synchronized
    fun remove(id: String): Boolean {
        val current = _changes.value
        if (current.none { it.id == id }) return false
        return publish(current.filterNot { it.id == id })
    }

    /** The user paused MAX: to clear the entire queue and drop it to disk. It will not start running on its own after recovery. Return the removed item. */
    @Synchronized
    fun clear(): List<QueuedFollowUp> {
        val current = _changes.value
        if (current.isEmpty() || !publish(emptyList())) return emptyList()
        return current
    }

    @Synchronized
    fun dropConversation(conversationId: String) {
        val current = _changes.value
        if (current.none { it.conversationId == conversationId }) return
        publish(current.filterNot { it.conversationId == conversationId })
    }

    /** The queue items of this conversation that have not been taken away are arranged in order. */
    @Synchronized
    fun pendingFor(conversationId: String): List<QueuedFollowUp> =
        _changes.value.filter { it.conversationId == conversationId && !it.claimed }

    @Synchronized
    fun containsId(id: String): Boolean = _changes.value.any { it.id == id }

    @Synchronized
    fun contains(conversationId: String): Boolean =
        _changes.value.any { it.conversationId == conversationId && !it.claimed }

    /** Write to the disk first and then release the memory status; when the disk writing fails, the caller must not report this item as permanently queued. */
    private fun publish(items: List<QueuedFollowUp>): Boolean {
        val next = items.toList()
        return runCatching {
            store.save(next)
            _changes.value = next
        }.isSuccess
    }
}
