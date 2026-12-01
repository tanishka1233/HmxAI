package com.hmx.assistant.chat

import android.content.Context
import com.hmx.assistant.core.workspace.AtomicFiles
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * Project Group: A group of conversations that share the same sandbox workspace.
 * v1 Only retain the core identity, name and timestamp; more configurations (default personality, project description) will be added later as optional fields JSON.
 */
@Serializable
data class Project(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

@Serializable
private data class ProjectFile(val version: Int = 1, val projects: List<Project> = emptyList())

/**
 * Project list:`files/projects/projects-v1.json`. Atomic writing, with version number. If it cannot be read, save the original file as `.bad-<timestamp>` and use it as an empty list.
 * One copy for the same process, given by [com.hmx.assistant.MaxApp].
 */
class ProjectStore(
    private val dir: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    constructor(context: Context) : this(File(context.filesDir, "projects"))

    private val file = File(dir, "projects-v1.json")
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
    private val _projects = MutableStateFlow(load())
    val projects: StateFlow<List<Project>> = _projects.asStateFlow()
    private val _deletions = MutableSharedFlow<String>(extraBufferCapacity = 32)
    val deletions: SharedFlow<String> = _deletions.asSharedFlow()

    fun get(id: String?): Project? = id?.takeIf(Companion::isValidId)?.let { key -> _projects.value.firstOrNull { it.id == key } }

    @Synchronized
    fun create(name: String): Result<Project> = runCatching {
        val trimmed = normalizeName(name)
        val now = clock()
        val project = Project(
            id = UUID.randomUUID().toString(),
            name = trimmed,
            createdAt = now,
            updatedAt = now,
        )
        validate(project)
        save(_projects.value + project)
        project
    }

    @Synchronized
    fun rename(id: String, name: String): Result<Project> = runCatching {
        require(isValidId(id)) { "invalid project id" }
        val trimmed = normalizeName(name)
        val existing = _projects.value.firstOrNull { it.id == id } ?: error("project not found")
        val next = existing.copy(name = trimmed, updatedAt = clock())
        validate(next)
        save(_projects.value.map { if (it.id == id) next else it })
        next
    }

    @Synchronized
    fun delete(id: String): Boolean {
        val existing = get(id) ?: return false
        val next = _projects.value.filterNot { it.id == existing.id }
        return runCatching { save(next); _deletions.tryEmit(existing.id); true }.getOrDefault(false)
    }

    private fun normalizeName(raw: String): String = raw.trim().also {
        require(it.isNotEmpty()) { "name is required" }
        require(it.length <= MAX_NAME) { "name is too long" }
    }

    private fun validate(project: Project) {
        require(isValidId(project.id)) { "invalid project id" }
        require(project.name.isNotBlank()) { "name is required" }
        require(project.name.length <= MAX_NAME) { "name is too long" }
    }

    @Synchronized
    private fun save(list: List<Project>) {
        dir.mkdirs()
        val text = json.encodeToString(ProjectFile(projects = list))
        AtomicFiles.write(file, text, durable = false, move = AtomicFiles.Move.AtomicThenRename, fallback = AtomicFiles.Fallback.WriteDirect)
        _projects.value = list
    }

    private fun load(): List<Project> {
        if (!file.isFile) return emptyList()
        return runCatching {
            json.decodeFromString<ProjectFile>(file.readText())
                .projects
                .filter { isValidId(it.id) && it.name.isNotBlank() }
                .distinctBy { it.id }
        }.getOrElse {
            // Keep old files that you can't read and don't overwrite them the next time you save them.
            runCatching { AtomicFiles.quarantine(file, AtomicFiles.Quarantine.RenameBad, now = clock(), dedupe = false) }
            emptyList()
        }
    }

    companion object {
        const val MAX_NAME = 80
        private val ID = Regex("[A-Za-z0-9_-]{1,64}")

        fun isValidId(id: String?): Boolean = id != null && ID.matches(id)
    }
}
