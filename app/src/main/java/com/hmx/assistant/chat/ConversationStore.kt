package com.hmx.assistant.chat

import android.content.Context
import com.hmx.assistant.core.agent.AssistantMode
import com.hmx.assistant.core.agent.NoticeTurn
import com.hmx.assistant.core.run.record.RunMetricsStore
import com.hmx.assistant.core.model.usage.ConversationMeter
import com.hmx.assistant.core.model.usage.ConversationUsage
import com.hmx.assistant.core.agent.Turn
import com.hmx.assistant.core.workspace.AtomicFiles
import com.hmx.assistant.settings.ModelChoice
import com.hmx.assistant.settings.PersonaStore
import com.hmx.assistant.core.agent.GeneratedAudio
import com.hmx.assistant.core.agent.GeneratedPhoto
import com.hmx.assistant.core.learn.memory.MemoryNote
import com.hmx.assistant.core.learn.memory.NoteKind
import com.hmx.assistant.core.learn.skills.SkillNote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.UUID

/** Each conversation has a small JSON file, placed in the App private directory; it remains after restarting. */
class ConversationStore(
    private val dir: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val readConversation: (File) -> String = { it.readText() },
) {
    constructor(context: Context) : this(File(context.filesDir, "conversations"))

    fun newConversation(): String = UUID.randomUUID().toString()

    // Separate invalidation: model requests must not reload the transcript, reorder chats or reset auto-archive.
    private val usageRevision = MutableStateFlow(0L)
    private val metrics = RunMetricsStore(File(dir.parentFile, RunMetricsStore.FILE_NAME))
    private val usageJson = Json { ignoreUnknownKeys = true }

    fun observeUsage(id: String): Flow<ConversationUsage> =
        usageRevision.map { usageSnapshot(id) }.distinctUntilChanged().flowOn(Dispatchers.IO)

    fun meter(id: String) = ConversationMeter { change -> updateUsage(id, change) }

    private fun usageFile(id: String) = File(dir, "${file(id).name}.usage")

    @Synchronized
    internal fun usageSnapshot(id: String): ConversationUsage {
        val saved = usageFile(id)
        if (saved.isFile) return usageJson.decodeFromString(ConversationUsage.serializer(), saved.readText())
        val branch = branchOrigin(id)
        val inherited = branch?.let { it.parentTurn + if (it.afterTurn) 1 else 0 } ?: 0
        val history = turns(id).drop(inherited).filterNot(NoticeTurn::isNotice)
        if (history.isEmpty()) return ConversationUsage()
        val summaries = metrics.byIds(history.mapNotNull { it.runId }.toSet()).values
        // Historical summaries lack cache-report coverage and may omit calls made after a task ended.
        return ConversationUsage(input = summaries.sumOf { it.allInputTokens ?: it.inputTokens },
            output = summaries.sumOf { it.allOutputTokens ?: it.outputTokens }, partial = true)
    }

    @Synchronized
    private fun updateUsage(id: String, change: (ConversationUsage) -> ConversationUsage) {
        var changed = applyUsageUpdate(id, change)
        // The subtasks dispatched by the frontend run in the hidden subsession, and the usage and the latest main model request are synchronously recorded back to the corresponding frontend session.
        if (hiddenDeskChild(id)) {
            deskParent(id)?.takeIf { it != safe(id) }?.let { parent ->
                if (applyUsageUpdate(parent, change)) changed = true
            }
        }
        if (changed) usageRevision.value++
    }

    private fun applyUsageUpdate(id: String, change: (ConversationUsage) -> ConversationUsage): Boolean {
        if (safe(id) in deleted) return false
        val old = usageSnapshot(id)
        val next = change(old)
        if (old == next) return false
        dir.mkdirs()
        AtomicFiles.write(usageFile(id), usageJson.encodeToString(ConversationUsage.serializer(), next), durable = false)
        return true
    }

    private val _changes = MutableSharedFlow<String>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /**
     * Written dialogue numbers: sent once when saving a round, changing a certain round, and removing memory prompts, no matter who wrote it (dialogue page, suspension capsule, timed task).
     * The conversation page and sidebar are reread accordingly, and what's on the screen is the saved copy.
     */
    val changes: SharedFlow<String> = _changes.asSharedFlow()

    private val _deletions = MutableSharedFlow<String>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Deleted conversation number: sent once every [delete] ([changes] will also be sent as usual. The suspension capsule accordingly removes the task that just ended the conversation, and the card no longer continues it. */
    val deletions: SharedFlow<String> = _deletions.asSharedFlow()

    /**
     * Which conversation the user is currently in, see [CurrentChat]. The `current` file exists in the conversation directory (not `.json`, do not enter [list]);
     * After the process is restarted, it can still be read back. The capsule does not have to wait for the session file to be written down to know which one is newly opened.
     */
    private val _current = MutableStateFlow(readCurrent())

    val current: StateFlow<CurrentChat?> = _current.asStateFlow()

    fun currentChat(): CurrentChat? = _current.value

    /** Remember which conversation the user is in at the moment; deleted conversations cannot be remembered. Once written in, send [current]. */
    @Synchronized
    fun setCurrent(chat: CurrentChat?) {
        val target = when (chat) {
            is CurrentChat.Open -> if (safe(chat.id) in deleted) null else chat
            else -> chat
        }
        if (target == _current.value) return
        dir.mkdirs()
        runCatching {
            when (target) {
                null -> currentFile().delete()
                CurrentChat.Fresh -> currentFile().writeText(CURRENT_FRESH)
                is CurrentChat.Open -> currentFile().writeText(safe(target.id))
            }
        }
        _current.value = target
    }

    private fun readCurrent(): CurrentChat? {
        val f = currentFile().takeIf { it.isFile } ?: return null
        val text = runCatching { f.readText().trim() }.getOrNull().orEmpty()
        return when {
            text.isEmpty() -> null
            text == CURRENT_FRESH -> CurrentChat.Fresh
            else -> safe(text).takeIf(String::isNotEmpty)?.let(CurrentChat::Open)
        }
    }

    /**
     * Dialogue list, the most recently modified one is first; [ConversationSummary.title] is the title (modified or created by the user), if not, it is the first sentence;
     * [ConversationSummary.pinnedAt] is the top time; [ConversationSummary.page] is the page from which it started;
     * [ConversationSummary.branchOf] is the round from which conversation it was separated from; [ConversationSummary.archivedAt] is the archive time;
     * [ConversationSummary.restoredAt] is the most recent time when archiving was manually canceled (automatic archiving will give a grace period based on this).
     * Conversations without content are not listed; archived conversations are not listed by default, see [includeArchived].
     */
    fun list(includeArchived: Boolean = false): List<ConversationSummary> =
        listPage(0, Int.MAX_VALUE, includeArchived = includeArchived)

    /**
     * Text index for sidebar search: The title is passed in by the caller along with [ConversationSummary], and the text is cached according to the modification time of the conversation file.
     * Reading files does not occupy the lock of this class and does not block the rewriting of the final task.
     */
    val search: ConversationSearch = ConversationSearch(::file) { read(it)?.map { record -> record.first } }

    /** Active conversations that have not yet saved their first round are listed first and share a set of tabs with conversations on disk. Archived conversations are not listed by default. */
    @Synchronized
    fun listPage(
        offset: Int,
        limit: Int,
        pending: List<ConversationSummary> = emptyList(),
        includeArchived: Boolean = false,
    ): List<ConversationSummary> {
        val unsaved = pending.asSequence()
            .filter { firstMessage(file(it.id)) == null }
            .filter { includeArchived || archivedAt(it.id) == null }
            .filterNot { hiddenDeskChild(it.id) }
        val saved = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") && !f.name.endsWith(SETTINGS_SUFFIX) }.orEmpty()
            .map { it to it.lastModified() }
            .sortedWith(compareByDescending<Pair<File, Long>> { it.second }.thenBy { it.first.name })
            .asSequence().mapNotNull { (f, updatedAt) ->
                val first = firstMessage(f) ?: return@mapNotNull null
                val id = f.nameWithoutExtension
                // The sub-dialogues activated by the front-end dispatch can be seen in the front-end dialogue and are not listed separately (if there is no front-end dialogue, they will be listed separately, see hiddenDeskChild)
                if (hiddenDeskChild(id)) return@mapNotNull null
                val archivedAt = archivedAt(id)
                if (!includeArchived && archivedAt != null) return@mapNotNull null
                ConversationSummary(id, title(id) ?: first, updatedAt, pinnedAt(id), pageOrigin(id), branchOrigin(id), archivedAt, restoredAt(id), projectId(id))
            }
        return (unsaved + saved).drop(offset).take(limit).toList()
    }

    /** Read-only console uses: recent conversations (excluding archives), returned together with the round number. */
    @Synchronized
    fun listForConsole(limit: Int): List<ConversationSummary> =
        listPage(0, limit).map { s -> s.copy(turnCount = read(file(s.id))?.size ?: 0) }

    private data class FirstMessage(val modified: Long, val size: Long, val text: String?)
    private val firstMessages = mutableMapOf<String, FirstMessage>()

    private fun firstMessage(f: File): String? {
        if (!f.isFile) return null
        val modified = f.lastModified()
        val size = f.length()
        firstMessages[f.name]?.let { if (it.modified == modified && it.size == size) return it.text }
        val text = read(f)?.firstOrNull()?.first?.userText
        firstMessages[f.name] = FirstMessage(modified, size, text)
        return text
    }

    /** A good title for the conversation (see [ConversationTitler]); if not, it cannot be read as null. The title is placed in the `.title` file next to the conversation file, leaving the format of the conversation file unchanged. */
    @Synchronized
    fun title(conversationId: String): String? =
        runCatching { titleFile(conversationId).takeIf { it.isFile }?.readText()?.trim() }.getOrNull()?.takeIf(String::isNotEmpty)

    /**
     * Deleted conversations. The "rewrite" that comes after deletion (the title created in the background, the ending and explanation after the task is completed) will no longer be written back;
     * Add another round of deposit ([append]) to start using this number again and remove it from here. Only recorded in the process.
     */
    private val deleted = mutableSetOf<String>()
    // Only used within this process and this lock to prevent conversations written after filtering from being archived by old snapshots.
    private val archiveVersions = mutableMapOf<String, Long>()
    private data class MessageTime(val modified: Long, val size: Long, val time: Long?)
    private val messageTimes = mutableMapOf<String, MessageTime>()
    private fun bumpArchiveVersion(id: String) {
        val key = safe(id)
        archiveVersions[key] = (archiveVersions[key] ?: 0L) + 1L
    }

    /**
     * Delete everything that's left of a conversation: conversation files, titles, pins, page sources, branch sources, as well as half-written temporary files and damaged files that have been moved aside.
     * Delete everything and send it once [changes] and [deletions].
     * The dialog workspace, scheduled tasks, and running tasks are not managed here, see [ConversationDeleter].
     */
    @Synchronized
    fun delete(conversationId: String) {
        bumpArchiveVersion(conversationId)
        val main = file(conversationId).name
        val metadata = setOf(titleFile(conversationId).name, pinFile(conversationId).name,
            pageFile(conversationId).name, branchFile(conversationId).name, archiveFile(conversationId).name,
            restoreFile(conversationId).name, personaFile(conversationId).name, personaFile(conversationId).name + ".tmp",
            projectFile(conversationId).name, projectFile(conversationId).name + ".tmp", deskParentFile(conversationId).name,
            settingsFile(conversationId).name, settingsFile(conversationId).name + ".tmp")
        val files = dir.listFiles { f -> f.name == main || f.name.startsWith("$main.") || f.name in metadata }
            ?: if (Files.notExists(dir.toPath())) emptyArray() else throw IOException("Cannot list conversation files")
        // Leave the history in place if any of its companion files cannot be removed.
        files.sortedBy { it.name == main }.forEach { file ->
            val path = file.toPath()
            if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) throw IOException("Unexpected conversation directory: ${file.name}")
            Files.deleteIfExists(path)
        }
        usageRevision.value++
        deleted += safe(conversationId)
        liveDeskParents.remove(safe(conversationId))
        pendingMainChoices.remove(safe(conversationId))
        pendingAgents.remove(safe(conversationId))
        firstMessages.remove(main)
        messageTimes.remove(main)
        // What is deleted is exactly what the user is currently looking at: no longer pointing at it, the capsule falls back to the most recent one
        if (_current.value == CurrentChat.Open(safe(conversationId))) setCurrent(null)
        _changes.tryEmit(conversationId)
        _deletions.tryEmit(conversationId)
    }

    /**
     * Write down the title for the conversation; if there is already a title (given or modified by the user), it will not be changed (the title will only be given once). If written, true is returned.
     * Therefore, when the background title is late, the name that the user changed first will not be blocked.
     */
    @Synchronized
    fun setTitle(conversationId: String, title: String): Boolean {
        if (title(conversationId) != null) return false
        return writeTitle(conversationId, title)
    }

    /** The user renames the conversation: regardless of whether there is a title, it will be replaced with [title]; if it is empty, it will not be changed. If written, return true. */
    @Synchronized
    fun rename(conversationId: String, title: String): Boolean = writeTitle(conversationId, title)

    private fun writeTitle(conversationId: String, title: String): Boolean {
        val t = title.trim()
        if (t.isEmpty() || safe(conversationId) in deleted) return false
        dir.mkdirs()
        val ok = runCatching { titleFile(conversationId).writeText(t) }.isSuccess
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    /** The time when the conversation is pinned to the top; if it is not pinned or cannot be read, it is null. Place it in the `.pin` file next to the conversation file. */
    @Synchronized
    fun pinnedAt(conversationId: String): Long? =
        runCatching { pinFile(conversationId).takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() }.getOrNull()

    /** Pin it to the top ([pinned] is true, note the time [at]) or cancel the pin. Deleted conversations remain unchanged. Changed to return true. */
    @Synchronized
    fun setPinned(conversationId: String, pinned: Boolean, at: Long = System.currentTimeMillis()): Boolean {
        if (safe(conversationId) in deleted) return false
        bumpArchiveVersion(conversationId)
        val f = pinFile(conversationId)
        val ok = if (pinned) {
            dir.mkdirs()
            runCatching { f.writeText(at.toString()) }.isSuccess
        } else !f.exists() || f.delete()
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    /** The time when the conversation was archived; if it is not archived and cannot be read, it is null. Place it in the `.archive` file next to the conversation file. */
    @Synchronized
    fun archivedAt(conversationId: String): Long? =
        runCatching { archiveFile(conversationId).takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() }.getOrNull()

    /**
     * The most recent time to manually cancel the archive; it has not been canceled and cannot be read as null. Put it in the `.restored` file.
     * Automatic archiving accordingly gives a grace period to manually restored conversations, so that they will not be taken away again as soon as they are restored.
     */
    @Synchronized
    fun restoredAt(conversationId: String): Long? =
        runCatching { restoreFile(conversationId).takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() }.getOrNull()

    /** Archive([archived] is true, note the time [at]) or cancel archiving. Also note the recovery time when canceling the archive, see [restoredAt]. Deleted conversations remain unchanged. Changed to return true. */
    @Synchronized
    fun setArchived(conversationId: String, archived: Boolean, at: Long = System.currentTimeMillis()): Boolean {
        if (safe(conversationId) in deleted) return false
        bumpArchiveVersion(conversationId)
        val f = archiveFile(conversationId)
        val ok = if (archived) {
            dir.mkdirs()
            runCatching { f.writeText(at.toString()) }.isSuccess
        } else {
            val removed = !f.exists() || f.delete()
            // Remember the time of manual recovery separately: when the automatic archive sees it, it will give this conversation a period of grace.
            if (removed && dir.isDirectory) runCatching { restoreFile(conversationId).writeText(at.toString()) }
            removed
        }
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    /** Old records with missing message times use the file time; background overwriting should not change the last message time of records with time. */
    private fun lastMessageAt(f: File): Long? {
        val records = read(f)?.takeIf { it.isNotEmpty() } ?: return null
        return records.maxOf { it.first.atMs ?: f.lastModified() }
    }

    internal data class ArchiveCandidate(val id: String, val version: Long)

    /** Snapshot file name and version only, read all conversation text without lock. */
    @Synchronized
    internal fun autoArchiveCandidates(): List<ArchiveCandidate> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".json") && !f.name.endsWith(SETTINGS_SUFFIX) }.orEmpty().map { f ->
            val id = f.nameWithoutExtension
            ArchiveCandidate(id, archiveVersions[id] ?: 0L)
        }

    /** The text is read outside the lock, and the status and file are checked again for changes before writing. */
    internal fun archiveIfStillEligible(
        candidate: ArchiveCandidate,
        cutoff: Long,
        at: Long,
        isRunning: (String) -> Boolean = { false },
    ): Boolean {
        val id = candidate.id
        val f = file(id)
        fun eligible(): Boolean = !isRunning(id) &&
            (archiveVersions[id] ?: 0L) == candidate.version &&
            pinnedAt(id) == null && archivedAt(id) == null &&
            (restoredAt(id)?.let { it >= cutoff } != true) &&
            currentChat() != CurrentChat.Open(id)

        val snapshot = synchronized(this) {
            if (!eligible() || !f.isFile) return false
            val modified = f.lastModified()
            val size = f.length()
            val cached = messageTimes[f.name]?.takeIf { it.modified == modified && it.size == size }
            (cached ?: MessageTime(modified, size, null)) to (cached != null)
        }
        val (fileState, cached) = snapshot
        val time = if (cached) fileState.time else runCatching { lastMessageAt(f) }.getOrNull()
        return synchronized(this) {
            if (!eligible() || !f.isFile || f.lastModified() != fileState.modified || f.length() != fileState.size) return false
            if (time == null) return false
            messageTimes[f.name] = fileState.copy(time = time)
            if (time >= cutoff) return false
            setArchived(id, archived = true, at = at)
        }
    }

    /**
     * Which page did the conversation start from (the user asked MAX on the browser page); no, it cannot be read as null.
     * Place it in the `.page` file next to the dialogue file (JSON:url, host, title), and do not change the format of the dialogue file; old dialogues do not have this file.
     */
    @Synchronized
    fun pageOrigin(conversationId: String): PageOrigin? = runCatching {
        val f = pageFile(conversationId).takeIf { it.isFile } ?: return@runCatching null
        val o = Json.parseToJsonElement(f.readText()) as? JsonObject ?: return@runCatching null
        PageOrigin(str(o, "url") ?: return@runCatching null, str(o, "host") ?: return@runCatching null, str(o, "title").orEmpty())
    }.getOrNull()

    /** Note which page the conversation begins on (change to the latest page when you continue on the same page). Deleted conversations remain unchanged. If written, true is returned. */
    @Synchronized
    fun setPageOrigin(conversationId: String, origin: PageOrigin): Boolean {
        if (safe(conversationId) in deleted) return false
        dir.mkdirs()
        val json = buildJsonObject { put("url", origin.url); put("host", origin.host); put("title", origin.title) }
        val ok = runCatching { pageFile(conversationId).writeText(json.toString()) }.isSuccess
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    /**
     * The personality used in this dialogue; does not exist, cannot be read, id is illegal as null. Place it in `<id>.persona` (JSON:version, current, history).
     * After the personality is deleted, the side files are still there: the caller takes [PersonaBinding.personaId] and goes to PersonaStore and cannot find it, so it is treated as missing.
     */
    @Synchronized
    fun persona(conversationId: String): PersonaBinding? = runCatching {
        val f = personaFile(conversationId).takeIf { it.isFile } ?: return@runCatching null
        val o = Json.parseToJsonElement(f.readText()) as? JsonObject ?: return@runCatching null
        val current = str(o, "current")?.takeIf(PersonaStore::isValidId) ?: return@runCatching null
        val history = objects(o, "history").mapNotNull { h ->
            val to = str(h, "to")?.takeIf(PersonaStore::isValidId) ?: return@mapNotNull null
            val at = (h["at"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: return@mapNotNull null
            PersonaSwitch(at, str(h, "from")?.takeIf(PersonaStore::isValidId), to)
        }
        PersonaBinding(current, history.takeLast(MAX_PERSONA_HISTORY))
    }.getOrNull()

    /**
     * Change the personality used in this dialogue; null means returning to the default (delete the side files). If written, return true.
     * Switch to append one history (maximum [MAX_PERSONA_HISTORY]). Repeated writing of the same personality will not append; first write the temporary file and then change the name.
     */
    @Synchronized
    fun setPersona(conversationId: String, personaId: String?, at: Long = System.currentTimeMillis()): Boolean {
        if (safe(conversationId) in deleted) return false
        val f = personaFile(conversationId)
        if (personaId == null) {
            val ok = !f.exists() || f.delete()
            if (ok) _changes.tryEmit(conversationId)
            return ok
        }
        if (!PersonaStore.isValidId(personaId)) return false
        val previous = persona(conversationId)
        val history = buildList {
            addAll(previous?.history.orEmpty())
            previous?.personaId?.takeIf { it != personaId }?.let { add(PersonaSwitch(at, it, personaId)) }
        }.takeLast(MAX_PERSONA_HISTORY)
        val json = buildJsonObject {
            put("version", 1)
            put("current", personaId)
            put("history", buildJsonArray {
                history.forEach { h ->
                    add(buildJsonObject {
                        put("at", h.at)
                        h.from?.let { put("from", it) }
                        put("to", h.to)
                    })
                }
            })
        }
        dir.mkdirs()
        val ok = runCatching {
            AtomicFiles.write(f, json.toString(), durable = false, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.WriteDirect)
        }.isSuccess
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    /** Which foreground dialogue does the sub-dialogue opened by the foreground [id] belong to? It is not a sub-dialogue and cannot be read as null. Put it in `<id>.desk_parent`. */
    @Synchronized
    fun deskParent(id: String): String? =
        runCatching { deskParentFile(id).takeIf { it.isFile }?.readText()?.trim() }.getOrNull()?.let(::safe)?.takeIf(String::isNotEmpty)

    /** A live foreground dialogue is dispatched in this process: its first round may not have been saved, and the sub-dialogue is still hidden under it. */
    private val liveDeskParents = mutableSetOf<String>()

    /** Note that the sub-dialogue [child] is sent by the foreground dialogue [parent]; after that, when the foreground dialogue is still there, [child] will not enter the dialogue list. Deleted conversations remain unchanged. */
    @Synchronized
    fun setDeskParent(child: String, parent: String) {
        if (safe(child) in deleted || safe(parent).isEmpty()) return
        dir.mkdirs()
        liveDeskParents += safe(parent)
        if (runCatching { deskParentFile(child).writeText(safe(parent)) }.isSuccess) _changes.tryEmit(child)
    }

    /**
     * The sub-dialogue is only hidden while its foreground dialogue is still there (viewed in the foreground dialogue): the foreground dialogue is deleted or never saved after restarting.
     * The sub-conversation will be returned to the list and will not be found again.
     */
    private fun hiddenDeskChild(id: String): Boolean {
        val parent = deskParent(id) ?: return false
        if (parent in deleted) return false
        return file(parent).isFile || parent in liveDeskParents
    }

    /**
     * The item this conversation belongs to; does not exist, cannot be read, id is illegal as null. Put it in `<id>.project`.
     * If the side files unexpectedly still exist after the project is deleted, the caller will check it with [WorkspaceResolver] before using it again.
     */
    @Synchronized
    fun projectId(conversationId: String): String? =
        runCatching { projectFile(conversationId).takeIf { it.isFile }?.readText()?.trim() }
            .getOrNull()?.takeIf(ProjectStore::isValidId)

    /** The item to which the binding conversation belongs; null means unbinding (deleting the side files). Deleted conversations or illegal item numbers remain unchanged. If written, return true. */
    @Synchronized
    fun setProject(conversationId: String, projectId: String?): Boolean {
        if (safe(conversationId) in deleted) return false
        val f = projectFile(conversationId)
        if (projectId == null) {
            val existed = f.exists()
            val ok = !existed || f.delete()
            if (existed && ok) _changes.tryEmit(conversationId)
            return ok
        }
        if (!ProjectStore.isValidId(projectId)) return false
        dir.mkdirs()
        val ok = runCatching {
            AtomicFiles.write(f, projectId, durable = false, move = AtomicFiles.Move.AtomicThenRename, fallback = AtomicFiles.Fallback.WriteDirect)
        }.isSuccess
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    /**
     * Main model selection for unmaterialized conversations; saved in-process, null keys indicate new conversations that are not yet numbered.
     * It belongs to the same process-level storage as the side files, so the interface reconstruction will not be lost, nor will the ViewModel life cycle be brought into the model settings.
     */
    private val pendingMainChoices = mutableMapOf<String?, ModelChoice?>()

    @Synchronized internal fun hasPendingMainChoice(id: String?): Boolean = pendingMainChoices.containsKey(id)

    @Synchronized internal fun pendingMainChoice(id: String?): ModelChoice? = pendingMainChoices[id]

    @Synchronized internal fun setPendingMainChoice(id: String?, choice: ModelChoice?) {
        pendingMainChoices[id] = choice
    }

    @Synchronized internal fun clearPendingMainChoice(id: String?) {
        pendingMainChoices.remove(id)
    }

    @Synchronized internal fun movePendingMainChoice(from: String?, to: String?) {
        if (!pendingMainChoices.containsKey(from)) return
        val choice = pendingMainChoices.remove(from)
        pendingMainChoices[to] = choice
    }

    /** Unmaterialized conversations keep their mode/agent selection in memory until the first save, like pending main choices. */
    private val pendingAgents = mutableMapOf<String?, PendingAgent>()

    private data class PendingAgent(val mode: AssistantMode, val agentId: String?)

    @Synchronized internal fun hasPendingAgent(id: String?): Boolean = pendingAgents.containsKey(id)

    @Synchronized internal fun pendingAgent(id: String?): Pair<AssistantMode, String?>? =
        pendingAgents[id]?.let { it.mode to it.agentId }

    @Synchronized internal fun setPendingAgent(id: String?, mode: AssistantMode, agentId: String?) {
        pendingAgents[id] = PendingAgent(mode, agentId)
    }

    @Synchronized internal fun clearPendingAgent(id: String?) {
        pendingAgents.remove(id)
    }

    @Synchronized internal fun movePendingAgent(from: String?, to: String?) {
        if (!pendingAgents.containsKey(from)) return
        val value = pendingAgents.remove(from)
        pendingAgents[to] = value
    }

    /** When global roles, backups, or group memberships change, the model configuration directly referenced by the conversation remains under effective ownership. */
    @Synchronized
    internal fun referencedModelConfigIds(): Set<String> {
        val saved = dir.listFiles { f -> f.isFile && f.name.endsWith(SETTINGS_SUFFIX) }.orEmpty().mapNotNull { f ->
            val id = f.name.removeSuffix(SETTINGS_SUFFIX)
            (settings(id).main as? ModelChoice.Model)?.configId
        }
        val pending = pendingMainChoices.values.mapNotNull { (it as? ModelChoice.Model)?.configId }
        return (saved + pending).toSet()
    }

    /**
     * This conversation is the main model used to start the next mission. If you have selected it individually, use your own; if the sub-dialogue sent by the front desk is not selected, follow the corresponding front desk dialogue.
     * Select which file to recognize first if it has not been written into the side file (the same as when fetching the model at the front desk). When there are none, it is null, following the global situation.
     * Do not write side files to sub-dialogues: sub-dialogues are hidden under the foreground dialogue. If written, these configurations will be counted as being in use by [referencedModelConfigIds].
     */
    fun runMainChoice(conversationId: String): ModelChoice? {
        settings(conversationId).main?.let { return it }
        val parent = deskParent(conversationId)?.takeIf { it != safe(conversationId) } ?: return null
        return if (hasPendingMainChoice(parent)) pendingMainChoice(parent) else settings(parent).main
    }

    /** This dialog's own running settings; if there are no side files or cannot be read, all will be followed. */
    @Synchronized
    fun settings(conversationId: String): ConversationSettings = runCatching {
        val f = settingsFile(conversationId).takeIf { it.isFile } ?: return@runCatching ConversationSettings()
        val o = Json.parseToJsonElement(f.readText()) as? JsonObject ?: return@runCatching ConversationSettings()
        val main = (o["main"] as? JsonObject)?.let { choice ->
            val id = str(choice, "id")?.takeIf(String::isNotEmpty) ?: return@let null
            when (str(choice, "kind")) {
                "model" -> ModelChoice.Model(id)
                "group" -> ModelChoice.Group(id)
                else -> null
            }
        }
        val mode = AssistantMode.fromWire(str(o, "mode"))
        val agentId = str(o, "agentId")?.trim()?.takeIf(String::isNotEmpty)
        ConversationSettings(main, mode, agentId)
    }.getOrDefault(ConversationSettings())

    /**
     * Change the running settings for the next task of this conversation; the default setting deletes side files and leaves no empty files.
     * The non-default setting writes the temporary file first and then replaces it atomically, retaining the previous complete selection on failure.
     */
    @Synchronized
    fun setSettings(conversationId: String, settings: ConversationSettings): Boolean {
        if (safe(conversationId) in deleted) return false
        val f = settingsFile(conversationId)
        val ok = runCatching {
            if (settings == ConversationSettings()) {
                !f.exists() || Files.deleteIfExists(f.toPath()).let { true }
            } else {
                dir.mkdirs()
                val json = buildJsonObject {
                    settings.main?.let { choice ->
                        put("main", buildJsonObject {
                            put("kind", if (choice is ModelChoice.Model) "model" else "group")
                            put("id", when (choice) {
                                is ModelChoice.Model -> choice.configId
                                is ModelChoice.Group -> choice.groupId
                            })
                        })
                    }
                    put("mode", settings.mode.wire)
                    settings.agentId?.takeIf { it.isNotBlank() }?.let { put("agentId", it) }
                }
                AtomicFiles.write(f, json.toString(), durable = false)
                true
            }
        }.getOrDefault(false)
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    /**
     * Copy the turns of [sourceId] into a new conversation [targetId], up to [throughTurn](0-based, inclusive).
     * If the source does not exist, the source file is damaged, [throughTurn] is out of bounds, or the target already has a conversation file, it returns false and writes nothing.
     * [title] is written as the new conversation title when it is not empty; [origin] is written as `<targetId>.branch` when it is not empty.
     * The title, web page source, and branch source are all side files. If you cannot write them in, it will not affect the conversation itself, which has been copied.
     */
    @Synchronized
    fun branch(
        sourceId: String,
        targetId: String,
        throughTurn: Int,
        title: String? = null,
        origin: BranchOrigin? = null,
    ): Boolean = copyBranch(sourceId, targetId, throughTurn, includeTurn = true, title, origin)

    /**
     * Copy the rounds [sourceId] before [beforeTurn] (excluding this round) into a new conversation [targetId] for "reask from user message".
     * When [beforeTurn] is 0, the new dialogue has not yet had a turn (the same as the newly opened dialogue, which does not enter the side column list). The first round of this dialogue will not be counted until the first sentence is saved.
     * The remaining conditions are the same as [branch].
     */
    @Synchronized
    fun branchBefore(
        sourceId: String,
        targetId: String,
        beforeTurn: Int,
        title: String? = null,
        origin: BranchOrigin? = null,
    ): Boolean = copyBranch(sourceId, targetId, beforeTurn, includeTurn = false, title, origin)

    /** [branch] and [branchBefore] are shared: copy the first [turn] round of [sourceId] (when [includeTurn] continues this round), then write the title, web page source, and branch source. */
    private fun copyBranch(sourceId: String, targetId: String, turn: Int, includeTurn: Boolean, title: String?, origin: BranchOrigin?): Boolean {
        val source = file(sourceId)
        if (!source.isFile) return false
        val records = read(source) ?: return false
        if (turn !in records.indices) return false
        if (file(targetId).exists()) return false
        deleted -= safe(targetId)
        write(targetId, records.take(if (includeTurn) turn + 1 else turn))
        title?.let { writeTitle(targetId, it) }
        pageOrigin(sourceId)?.let { setPageOrigin(targetId, it) }
        // Personality and project ownership follow the conversation; switching records does not copy, and the new conversation starts from the current one.
        persona(sourceId)?.let { setPersona(targetId, it.personaId) }
        projectId(sourceId)?.let { setProject(targetId, it) }
        // Branches only copy the selections made when they were created; the source conversation and the branch are subsequently modified independently.
        val inherited = settings(sourceId)
        if (inherited != ConversationSettings()) setSettings(targetId, inherited)
        origin?.let { writeBranchOrigin(targetId, it) }
        return true
    }

    /** Branch source: which round of dialogue it branched from; no, cannot be read as null. Put it in `<id>.branch`. */
    @Synchronized
    fun branchOrigin(conversationId: String): BranchOrigin? = runCatching {
        val f = branchFile(conversationId).takeIf { it.isFile } ?: return@runCatching null
        val o = Json.parseToJsonElement(f.readText()) as? JsonObject ?: return@runCatching null
        val parentId = str(o, "parent")?.takeIf(String::isNotEmpty) ?: return@runCatching null
        val parentTurn = (o["turn"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()?.takeIf { it >= 0 } ?: return@runCatching null
        val afterTurn = (o["after"] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull() ?: return@runCatching null
        val at = (o["at"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: return@runCatching null
        BranchOrigin(parentId, parentTurn, afterTurn, at)
    }.getOrNull()

    /** Write the branch source; write the temporary file first and then change the name. If it is killed in the middle of writing, half the file will not be left. */
    private fun writeBranchOrigin(conversationId: String, origin: BranchOrigin) {
        dir.mkdirs()
        val json = buildJsonObject {
            put("parent", origin.parentId); put("turn", origin.parentTurn); put("after", origin.afterTurn); put("at", origin.at)
        }
        runCatching {
            AtomicFiles.write(branchFile(conversationId), json.toString(), durable = false,
                move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.WriteDirect)
        }
    }

    /** When a file is damaged, it will be treated as an empty dialog and will not block new tasks. */
    @Synchronized
    fun turns(conversationId: String): List<Turn> = records(conversationId).map { it.first }

    private fun callsFile(id: String) = File(dir, "${file(id).name}.calls")
    private val callsJson = Json { ignoreUnknownKeys = true }

    /** For voice calls in this conversation ([ConversationCall]), press the call order; it will be empty if there is no call or cannot be read. */
    fun calls(conversationId: String): List<ConversationCall> = runCatching {
        val f = callsFile(conversationId).takeIf { it.isFile } ?: return@runCatching emptyList()
        callsJson.decodeFromString(ListSerializer(ConversationCall.serializer()), f.readText())
    }.getOrDefault(emptyList())

    /** Note down (or update the same number) a call; delete it together with the conversation file. After writing, send it once [changes]. */
    @Synchronized
    fun recordCall(conversationId: String, call: ConversationCall) {
        if (safe(conversationId) in deleted) return
        val next = calls(conversationId).upsert(call)
        dir.mkdirs()
        val ok = runCatching {
            AtomicFiles.write(callsFile(conversationId), callsJson.encodeToString(ListSerializer(ConversationCall.serializer()), next), durable = false)
        }.isSuccess
        if (ok) _changes.tryEmit(conversationId)
    }

    /** The call record of this conversation should be re-read once you have written it down. */
    fun observeCalls(conversationId: String): Flow<List<ConversationCall>> =
        changes.filter { it == conversationId }.map { calls(conversationId) }
            .onStart { emit(calls(conversationId)) }.distinctUntilChanged().flowOn(Dispatchers.IO)

    /** The content of this conversation has been saved (there is a conversation file); the empty number and unreadable number are false. */
    @Synchronized
    fun exists(conversationId: String): Boolean = file(conversationId).isFile

    /** Each round is accompanied by the files (file cards) exported for that round. */
    @Synchronized
    fun records(conversationId: String): List<Pair<Turn, List<SharedFile>>> {
        val f = file(conversationId)
        if (!f.isFile) return emptyList()
        return read(f).orEmpty()
    }

    internal data class RecordsSnapshot(
        val conversations: List<Pair<String, List<Pair<Turn, List<SharedFile>>>>>,
        val hasReadFailures: Boolean,
    )

    /** Read all saved conversations; if a single file cannot be read, retain the remaining results and mark failure. */
    @Synchronized
    internal fun allRecords(): RecordsSnapshot {
        val exists = runCatching { dir.exists() }.getOrElse { return RecordsSnapshot(emptyList(), true) }
        if (!exists) return RecordsSnapshot(emptyList(), false)
        val files = runCatching { dir.listFiles { f -> f.isFile && f.name.endsWith(".json") && !f.name.endsWith(SETTINGS_SUFFIX) } }.getOrNull()
            ?: return RecordsSnapshot(emptyList(), true)
        var failed = false
        val conversations = files.sortedBy { it.name }.mapNotNull { f ->
            val records = runCatching { read(f) }.getOrNull()
            if (records == null) {
                failed = true
                null
            } else f.nameWithoutExtension to records
        }
        return RecordsSnapshot(conversations, failed)
    }

    /** If it cannot be read (not JSON array), it returns null. */
    private fun read(f: File): List<Pair<Turn, List<SharedFile>>>? = try {
        (Json.parseToJsonElement(readConversation(f)) as? JsonArray)?.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            fun field(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
            val turn = Turn(
                field("userText") ?: return@mapNotNull null, field("outcome").orEmpty(), field("status") ?: return@mapNotNull null, field("note"), field("runId"),
                memoryNotes = objects(o, "memoryNotes").mapNotNull { n ->
                    val kind = NoteKind.entries.find { it.name == str(n, "kind") } ?: return@mapNotNull null
                    MemoryNote(kind, str(n, "memoryId") ?: return@mapNotNull null, str(n, "undoToken"), str(n, "pendingId"))
                },
                usedMemory = (o["usedMemory"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList(),
                skillNotes = objects(o, "skillNotes").map { n -> SkillNote(str(n, "text").orEmpty(), str(n, "draftId"), str(n, "suspended")) },
                unconfirmed = (o["unconfirmed"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList(),
                result = field("result"),
                steers = (o["steers"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList(),
                interruptedReplies = (o["interruptedReplies"] as? JsonArray)?.map { (it as? JsonPrimitive)?.contentOrNull.orEmpty() } ?: emptyList(),
                finishedReplies = (o["finishedReplies"] as? JsonArray)?.map { (it as? JsonPrimitive)?.contentOrNull.orEmpty() } ?: emptyList(),
                groups = (o["groups"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList(),
                keptPage = field("keptPage"),
                keptPageClosed = field("keptPageClosed"),
                atMs = field("atMs")?.toLongOrNull(),
                audios = objects(o, "audios").mapNotNull(::audioOf),
                photos = objects(o, "photos").mapNotNull(::photoOf),
                videos = objects(o, "videos").mapNotNull(::videoOf),
                verified = field("verified")?.toBooleanStrictOrNull(),
                remoteTaskId = field("remoteTaskId"),
                outcomeSystemType = field("outcomeSystemType"),
                deskTasks = (o["deskTasks"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList(),
                callId = field("callId"),
            )
            turn to (o["files"] as? JsonArray).orEmpty().mapNotNull(::fileOf)
        }
    } catch (e: SerializationException) {
        null
    }

    private fun fileOf(e: kotlinx.serialization.json.JsonElement): SharedFile? {
        val o = e as? JsonObject ?: return null
        fun field(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
        return SharedFile(field("name") ?: return null, field("size")?.toLongOrNull() ?: 0, field("savedAs").orEmpty(), field("uri").orEmpty(), field("sha256"))
    }

    /**
     * Add one round to the conversation. When there is a new round, there is another movement, and archived conversations are automatically unarchived (consistent with mainstream chat software);
     * Just changing [updateTurn] for the existing round does not count.
     */
    private fun audioOf(o: JsonObject): GeneratedAudio? {
        val path = str(o, "path") ?: return null
        return GeneratedAudio(path, str(o, "durationMs")?.toLongOrNull(), str(o, "text"), str(o, "atMs")?.toLongOrNull())
    }

    private fun photoOf(o: JsonObject): GeneratedPhoto? {
        val path = str(o, "path") ?: return null
        return GeneratedPhoto(path, str(o, "width")?.toIntOrNull() ?: 0, str(o, "height")?.toIntOrNull() ?: 0, str(o, "prompt"), str(o, "atMs")?.toLongOrNull())
    }

    private fun videoOf(o: JsonObject): com.hmx.assistant.core.agent.GeneratedVideo? {
        val path = str(o, "path") ?: return null
        return com.hmx.assistant.core.agent.GeneratedVideo(
            path,
            str(o, "durationMs")?.toLongOrNull(),
            str(o, "width")?.toIntOrNull() ?: 0,
            str(o, "height")?.toIntOrNull() ?: 0,
            str(o, "prompt"),
            str(o, "atMs")?.toLongOrNull(),
        )
    }

    @Synchronized
    fun append(conversationId: String, turn: Turn, files: List<SharedFile> = emptyList()) {
        bumpArchiveVersion(conversationId)
        deleted -= safe(conversationId)
        // Unarchive first and then write: write The changes sent by changes reads the status after unarchiving.
        archiveFile(conversationId).delete()
        val f = file(conversationId)
        val prior = if (f.isFile) read(f) else emptyList()
        if (prior == null) {
            // Move the damaged files aside and do not overwrite them with new content.
            AtomicFiles.quarantine(f, AtomicFiles.Quarantine.RenameCorrupt, dedupe = false)
        }
        // The new round records the time it was saved; the timestamps that come with them are kept as they are.
        val stored = if (turn.atMs == null) turn.copy(atMs = clock()) else turn
        write(conversationId, insertByTime(prior.orEmpty(), stored to files))
    }

    /**
     * Insert the conversation according to the time of speaking: put the last one no later than the round after it, and press the save in at the same time.
     * The usual round (the time is now) is still received at the end; the late round (the round in the call is written only after hanging up, and the chat reply is finished)
     * Arrange it back to the position where it was said, and do not run behind the task report that was written in during the period. There is no time when old records do not block the position.
     */
    private fun insertByTime(records: List<Pair<Turn, List<SharedFile>>>, record: Pair<Turn, List<SharedFile>>): List<Pair<Turn, List<SharedFile>>> {
        val at = record.first.atMs ?: return records + record
        val after = records.indexOfLast { (it.first.atMs ?: Long.MIN_VALUE) <= at }
        if (after == records.lastIndex) return records + record
        return records.take(after + 1) + record + records.drop(after + 1)
    }

    /** Change the round numbered to [runId] (the ending, memory and skill tips will be added after the mission); if you can’t find it, don’t move. */
    @Synchronized
    fun updateTurn(conversationId: String, runId: String, transform: (Turn) -> Turn) {
        val f = file(conversationId)
        if (!f.isFile) return
        val records = read(f) ?: return
        if (records.none { it.first.runId == runId }) return
        write(conversationId, records.map { (t, fs) -> (if (t.runId == runId) transform(t) else t) to fs })
    }

    /** When the memory is deleted or cleared entirely: the prompts and "used" records pointing to these entries are removed; when [ids] is null, all are removed. */
    @Synchronized
    fun stripMemory(ids: Set<String>?) {
        dir.listFiles { f -> f.isFile && f.name.endsWith(".json") && !f.name.endsWith(SETTINGS_SUFFIX) }.orEmpty().forEach { f ->
            val records = read(f) ?: return@forEach
            fun keep(id: String) = ids != null && id !in ids
            val stripped = records.map { (t, fs) -> t.copy(memoryNotes = t.memoryNotes.filter { keep(it.memoryId) }, usedMemory = t.usedMemory.filter(::keep)) to fs }
            if (stripped != records) write(f.name.removeSuffix(".json"), stripped)
        }
    }

    private fun write(conversationId: String, all: List<Pair<Turn, List<SharedFile>>>) {
        bumpArchiveVersion(conversationId)
        messageTimes.remove(file(conversationId).name)
        dir.mkdirs()
        val json = JsonArray(all.map { (it, fs) ->
            buildJsonObject {
                put("userText", it.userText); put("outcome", it.outcome); put("status", it.status)
                it.note?.let { n -> put("note", n) }; it.runId?.let { r -> put("runId", r) }; it.result?.let { r -> put("result", r) }
                it.verified?.let { v -> put("verified", v) }
                it.remoteTaskId?.let { id -> put("remoteTaskId", id) }
                it.outcomeSystemType?.let { type -> put("outcomeSystemType", type) }
                // Only the type and number are saved: the memory content is only in the encrypted memory file, and the interface can be accessed immediately
                if (it.memoryNotes.isNotEmpty()) put("memoryNotes", JsonArray(it.memoryNotes.map { n ->
                    buildJsonObject {
                        put("kind", n.kind.name); put("memoryId", n.memoryId)
                        n.undoToken?.let { t -> put("undoToken", t) }; n.pendingId?.let { p -> put("pendingId", p) }
                    }
                }))
                if (it.usedMemory.isNotEmpty()) put("usedMemory", JsonArray(it.usedMemory.map(::JsonPrimitive)))
                if (it.unconfirmed.isNotEmpty()) put("unconfirmed", JsonArray(it.unconfirmed.map(::JsonPrimitive)))
                if (it.steers.isNotEmpty()) put("steers", JsonArray(it.steers.map(::JsonPrimitive)))
                if (it.interruptedReplies.any(String::isNotEmpty)) put("interruptedReplies", JsonArray(it.interruptedReplies.map(::JsonPrimitive)))
                if (it.finishedReplies.any(String::isNotEmpty)) put("finishedReplies", JsonArray(it.finishedReplies.map(::JsonPrimitive)))
                if (it.groups.isNotEmpty()) put("groups", JsonArray(it.groups.map(::JsonPrimitive)))
                if (it.deskTasks.isNotEmpty()) put("deskTasks", JsonArray(it.deskTasks.map(::JsonPrimitive)))
                it.callId?.let { c -> put("callId", c) }
                it.keptPage?.let { h -> put("keptPage", h) }; it.keptPageClosed?.let { r -> put("keptPageClosed", r) }
                it.atMs?.let { t -> put("atMs", t) }
                if (it.audios.isNotEmpty()) put("audios", JsonArray(it.audios.map { a ->
                    buildJsonObject {
                        put("path", a.path); a.durationMs?.let { d -> put("durationMs", d) }
                        a.text?.let { t -> put("text", t) }; a.atMs?.let { t -> put("atMs", t) }
                    }
                }))
                if (it.photos.isNotEmpty()) put("photos", JsonArray(it.photos.map { p ->
                    buildJsonObject {
                        put("path", p.path); put("width", p.width); put("height", p.height)
                        p.prompt?.let { text -> put("prompt", text) }
                        p.atMs?.let { t -> put("atMs", t) }
                    }
                }))
                if (it.videos.isNotEmpty()) put("videos", JsonArray(it.videos.map { v ->
                    buildJsonObject {
                        put("path", v.path); v.durationMs?.let { d -> put("durationMs", d) }
                        put("width", v.width); put("height", v.height)
                        v.prompt?.let { t -> put("prompt", t) }; v.atMs?.let { t -> put("atMs", t) }
                    }
                }))
                if (it.skillNotes.isNotEmpty()) put("skillNotes", JsonArray(it.skillNotes.map { n ->
                    buildJsonObject { put("text", n.text); n.draftId?.let { d -> put("draftId", d) }; n.suspended?.let { x -> put("suspended", x) } }
                }))
                if (fs.isNotEmpty()) put("files", JsonArray(fs.map { f ->
                    buildJsonObject {
                        put("name", f.name); put("size", f.size); put("savedAs", f.savedAs); put("uri", f.uri)
                        f.sha256?.let { put("sha256", it) }
                    }
                }))
            }
        })
        // Write the temporary file first and then rename it. If it is killed in the middle of writing, half of the file will not be left.
        AtomicFiles.write(file(conversationId), json.toString(), durable = false,
            move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.WriteDirect)
        firstMessages.remove(file(conversationId).name)
        _changes.tryEmit(conversationId)
    }

    private fun objects(o: JsonObject, k: String) = (o[k] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
    private fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.contentOrNull

    companion object {
        /** App The share shared by the process (reading and writing are serialized in its lock). */
        fun shared(context: Context): ConversationStore = (context.applicationContext as com.hmx.assistant.MaxApp).conversations

        /** `current` The value in the file that indicates "open a new conversation that has not yet been spoken" (the conversation number will only be alphanumeric, `-`, `_`, and will not collide). */
        private const val CURRENT_FRESH = "fresh"

        /** The maximum number of personality switching records left is this many. */
        private const val MAX_PERSONA_HISTORY = 50
        /** Conversation's own run settings; not a conversation round, not listed, archived or exported. */
        private const val SETTINGS_SUFFIX = ".settings.json"
    }

    // id comes from newConversation or is passed in from outside, leaving only safe characters to avoid spelling out paths outside the directory.
    private fun file(id: String) = File(dir, "${safe(id)}.json")
    private fun titleFile(id: String) = File(dir, "${safe(id)}.title")
    private fun pinFile(id: String) = File(dir, "${safe(id)}.pin")
    private fun pageFile(id: String) = File(dir, "${safe(id)}.page")
    private fun branchFile(id: String) = File(dir, "${safe(id)}.branch")
    private fun archiveFile(id: String) = File(dir, "${safe(id)}.archive")
    private fun restoreFile(id: String) = File(dir, "${safe(id)}.restored")
    private fun personaFile(id: String) = File(dir, "${safe(id)}.persona")
    private fun projectFile(id: String) = File(dir, "${safe(id)}.project")
    private fun deskParentFile(id: String) = File(dir, "${safe(id)}.desk_parent")
    private fun settingsFile(id: String) = File(dir, "${safe(id)}$SETTINGS_SUFFIX")

    /** Which conversation the user is currently in, see [CurrentChat]; if not `.json`, do not enter [list]. */
    private fun currentFile() = File(dir, "current")
    private fun safe(id: String) = id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
}

data class ConversationSummary(
    val id: String,
    val title: String,
    val updatedAt: Long,
    val pinnedAt: Long? = null,
    val page: PageOrigin? = null,
    val branchOf: BranchOrigin? = null,
    val archivedAt: Long? = null,
    /** The time of the last manual unarchiving; auto-archiving gives it a grace period. */
    val restoredAt: Long? = null,
    /** Project number; independent conversation is null. */
    val projectId: String? = null,
    /** The number of rounds this conversation has been in; filled in when querying the read-only console, 0 for normal lists. */
    val turnCount: Int = 0,
)

/** Personality and switching records for dialogue; the personality itself is in PersonaStore, and only id is stored here. */
data class PersonaBinding(val personaId: String, val history: List<PersonaSwitch> = emptyList())

/** A personality switch: [from] to null means switching from the default. */
data class PersonaSwitch(val at: Long, val from: String?, val to: String)

/** Branch source: branched from [parentId] in the [parentTurn] round (starting from 0); when [afterTurn] is false, it is copied to before this round (stage 2 is re-asked from the user message). */
data class BranchOrigin(val parentId: String, val parentTurn: Int, val afterTurn: Boolean, val at: Long)

/**
 * Which conversation the user is currently in: App The newly opened and unspoken conversation is [Fresh], and the current conversation is [Open]; the one that has no record (has not entered MAX, old version) is null.
 * Based on this, the floating capsule picks up the one it should pick up, instead of guessing based on "which conversation file was last written" - the newly opened conversation does not have a file yet, and the guessed one will be the previous one.
 */
sealed interface CurrentChat {
    data object Fresh : CurrentChat

    data class Open(val id: String) : CurrentChat
}

/** Which page the conversation starts from: URL, host name, page title (empty string if not). */
data class PageOrigin(val url: String, val host: String, val title: String = "")
