package com.hmx.assistant.settings

import com.hmx.assistant.core.prompt.PersonaPrompt
import com.hmx.assistant.core.prompt.PersonaStyle
import com.hmx.assistant.core.workspace.AtomicFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * A personality: name, introduction, a set of options and a prompt text. The options and text are spelled into the system prompt words by [com.hmx.assistant.core.prompt.PersonaPrompt].
 * The fixed header and tail are hard-coded. Personality carries no tools, powers, memories, or models, nor does it participate in their selection.
 */
@Serializable
data class Persona(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val description: String = "",
    val prompt: String,
    /** The option selected on the interface; if there is no such item in the old file, it will be the default value. */
    val style: PersonaStyle = PersonaStyle.DEFAULT,
    /** Title: The assistant’s self-proclaimed name; if left blank, the default is MAX. The prompt word is preceded by [PersonaPrompt.nickname] to clean it. */
    val nickname: String = "",
    /** +1 for each save; v1 Only the latest text will be retained, old revisions will not be retained. */
    val revision: Int = 1,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
    /** v1 Do not publish built-in examples; fields are reserved for future release with the package. */
    val builtin: Boolean = false,
)

/** This set of self-titles: a cleaned title, if not filled in, it is MAX. */
val Persona.assistant: String get() = PersonaPrompt.nickname(nickname)

/** In fact, nothing is changed in this set: all options are default, there are no instructions, and the title is also default. */
val Persona.changesNothing: Boolean
    get() = style.isDefault && prompt.isBlank() && assistant == PersonaPrompt.DEFAULT_NICKNAME

@Serializable
private data class PersonaFile(
    val version: Int = 1,
    val personas: List<Persona> = emptyList(),
    /** The id of the set currently in use selected in the settings; is not null (the old file does not have this item, which means it is not in use). */
    val active: String? = null,
)

/**
 * Personality settings: `files/settings/personas.json`. Atomic writing, with version number. If it cannot be read, save the original file as `.bad-<time>` and use it as an empty list.
 * In addition to the personality list, also remember the "current set" selected in the settings ([activeId]); it is dropped together with the list in the same disk write.
 * Therefore, it will not appear that the current use refers to a personality that is no longer there.
 * Does not contain a key and is not encrypted; a copy of the same process is given by [com.hmx.assistant.MaxApp].
 */
class PersonaStore(private val dir: File) {
    private val file = File(dir, "personas.json")
    // coerceInputValues:Unrecognized values in the options (future versions, manually modified files) are read by default to prevent the entire file from being regarded as a bad file.
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true }
    private val _personas: MutableStateFlow<List<Persona>>
    private val _activeId: MutableStateFlow<String?>

    init {
        val loaded = load()
        _personas = MutableStateFlow(loaded.personas)
        _activeId = MutableStateFlow(loaded.active)
    }

    val personas: StateFlow<List<Persona>> = _personas.asStateFlow()

    /** The currently used set selected in the settings is id; it is not selected, or the selected set has been deleted as null. */
    val activeId: StateFlow<String?> = _activeId.asStateFlow()

    /** That's what's going on; there's no way for null (MAX to speak in the usual way). */
    fun active(): Persona? = get(_activeId.value)

    /** Select a set ([id] must be in the list), or pass null to return the one not in use. If written, return true. */
    @Synchronized fun setActive(id: String?): Boolean {
        if (id != null && get(id) == null) return false
        if (id == _activeId.value) return true
        return runCatching { save(_personas.value, id); true }.getOrDefault(false)
    }

    fun get(id: String?): Persona? = id?.takeIf(ID::matches)?.let { key -> _personas.value.firstOrNull { it.id == key } }

    @Synchronized fun add(
        name: String, description: String, prompt: String, style: PersonaStyle = PersonaStyle.DEFAULT,
    ): Result<Persona> = runCatching {
        val now = System.currentTimeMillis()
        val persona = Persona(
            name = name.trim(), description = description.trim(), prompt = prompt.trim(), style = style,
            createdAt = now, updatedAt = now,
        )
        validate(persona)
        checkRoom()
        save(_personas.value + persona)
        persona
    }

    /**
     * Change the one you are currently using and write it down on the spot. If it is not in use yet, use [defaultName] to create a new set and set it as in use (write to the disk at the same time).
     * Users do not need to "create a personality" first and then adjust it; if nothing changes after modification (the options are all default, the command is empty, and the title is default), do not create it to avoid leaving an empty set.
     */
    @Synchronized fun editActive(defaultName: String, change: (Persona) -> Persona): Result<Persona> = runCatching {
        val current = active()
        if (current != null) return@runCatching update(change(current)).getOrThrow()
        val now = System.currentTimeMillis()
        val created = change(Persona(name = defaultName.trim().take(PersonaPrompt.MAX_NAME), prompt = "", createdAt = now, updatedAt = now))
        if (created.changesNothing) return@runCatching created
        validate(created)
        checkRoom()
        save(_personas.value + created, created.id)
        created
    }

    /** Create a new set of all defaults and set it to be in use: the user creates a new set for immediate adjustment. The all default set will not change MAX. */
    @Synchronized fun create(name: String): Result<Persona> = runCatching {
        val now = System.currentTimeMillis()
        val persona = Persona(name = name.trim(), prompt = "", createdAt = now, updatedAt = now)
        validate(persona)
        checkRoom()
        save(_personas.value + persona, persona.id)
        persona
    }

    @Synchronized fun rename(id: String, name: String): Result<Persona> = runCatching {
        update((get(id) ?: error("persona not found")).copy(name = name.trim())).getOrThrow()
    }

    @Synchronized fun update(persona: Persona): Result<Persona> = runCatching {
        validate(persona)
        val existing = _personas.value.firstOrNull { it.id == persona.id } ?: error("persona not found")
        // If the content has not changed, it will not be written or the revision number will not be increased (click on the currently selected one on the interface)
        if (persona.copy(revision = existing.revision, createdAt = existing.createdAt, updatedAt = existing.updatedAt, builtin = existing.builtin) == existing) {
            return@runCatching existing
        }
        val next = persona.copy(
            revision = existing.revision + 1,
            createdAt = existing.createdAt,
            updatedAt = System.currentTimeMillis(),
            builtin = existing.builtin,
        )
        save(_personas.value.map { if (it.id == persona.id) next else it })
        next
    }

    /** Make a copy, and the name will be given by the interface ("copy" is written differently in each language). If it is too long, it will be cut off; the copied one is not for use. */
    @Synchronized fun duplicate(id: String, name: (String) -> String = { "$it (copy)" }): Result<Persona> = runCatching {
        val source = get(id) ?: error("persona not found")
        val now = System.currentTimeMillis()
        val copy = source.copy(
            id = UUID.randomUUID().toString(), name = name(source.name).trim().take(PersonaPrompt.MAX_NAME),
            revision = 1, createdAt = now, updatedAt = now, builtin = false,
        )
        validate(copy)
        checkRoom()
        save(_personas.value + copy)
        copy
    }

    @Synchronized fun delete(id: String): Boolean {
        val existing = get(id) ?: return false
        if (existing.builtin) return false
        val next = _personas.value.filterNot { it.id == id }
        // The one you are deleting is exactly the one you are using: clear the one you are using in the same write session.
        return runCatching { save(next, _activeId.value.takeIf { it != id }); true }.getOrDefault(false)
    }

    private fun checkRoom() = check(_personas.value.size < MAX_PERSONAS) { "too many personas" }

    private fun validate(persona: Persona) {
        require(ID.matches(persona.id)) { "invalid persona id" }
        require(persona.name.isNotBlank()) { "name is required" }
        require(persona.name.length <= PersonaPrompt.MAX_NAME) { "name is too long" }
        require(persona.description.length <= MAX_DESCRIPTION) { "description is too long" }
        require(persona.prompt.length <= PersonaPrompt.MAX_PROMPT_CHARS) { "prompt is too long" }
        require(PersonaPrompt.nicknameAccepted(persona.nickname)) { "nickname has characters that cannot be used" }
    }

    @Synchronized private fun save(list: List<Persona>, active: String? = _activeId.value) {
        dir.mkdirs()
        val text = json.encodeToString(PersonaFile(personas = list, active = active))
        AtomicFiles.write(file, text, durable = false, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.WriteDirect)
        _personas.value = list
        _activeId.value = active
    }

    private class Loaded(val personas: List<Persona>, val active: String?)

    private fun load(): Loaded {
        if (!file.isFile) return Loaded(emptyList(), null)
        return runCatching {
            val stored = json.decodeFromString<PersonaFile>(file.readText())
            val personas = stored.personas.filter { ID.matches(it.id) }
            // The one in use must point to a set that is still in the list (hand-modified files and dangling id left by old versions are treated as none)
            Loaded(personas, stored.active?.takeIf { id -> personas.any { it.id == id } })
        }.getOrElse {
            // Keep old files that you can't read and don't overwrite them the next time you save them.
            runCatching { AtomicFiles.quarantine(file, AtomicFiles.Quarantine.RenameBad, dedupe = false) }
            Loaded(emptyList(), null)
        }
    }

    companion object {
        const val MAX_DESCRIPTION = 160
        /** You can save up to this many sets; it’s enough, but it won’t make the list unreadable. */
        const val MAX_PERSONAS = 20
        private val ID = Regex("[A-Za-z0-9_-]{1,64}")

        fun isValidId(id: String?): Boolean = id != null && ID.matches(id)
    }
}
