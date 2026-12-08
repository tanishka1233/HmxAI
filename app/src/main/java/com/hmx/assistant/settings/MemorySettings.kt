package com.hmx.assistant.settings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/**
 * "Memory and Skills" switch: [useMemory] Master switch (off = no retrieval, no injection, no extraction, no memory tools);
 * [autoRemember]"Automatically remember what I said";[learnSkills]"Learn skills from completed tasks" (on by default, the user must accept what they have learned before using it).
 */
data class MemorySwitches(
    val useMemory: Boolean = true,
    val autoRemember: Boolean = true,
    val learnSkills: Boolean = true,
    /** At the end of the task, a cross-session summary will be automatically recorded for retrieval for the next similar task; if turned off, it will neither remember nor provide retrieval tools. */
    val rememberTasks: Boolean = true,
    /**
     * "Let MAX summarize and memorize it by itself": When the user asks it to memorize it, even if there are specific values in the content that the user has not said personally (which it has summarized and inferred by itself), it will also be saved.
     * Sources are also marked as MAX inductively. Default off: Only what the user says personally will be remembered, and nothing else will be accepted.
     */
    val inferMemories: Boolean = false,
    /** Inject all available memory (subject to the Full-mode cap) instead of only relevant entries. */
    val fullMemory: Boolean = false,
) {
    val taskMemoryEnabled: Boolean get() = useMemory && rememberTasks
}

/**
 * The switch is saved as a small JSON file; if you cannot read it, press the default value.
 * Files saved in the old version do not have [LEARN_DEFAULT_APPLIED]: At that time, "Learn Skills" was off by default, and it was opened once when reading; after that, it was brought in as soon as it was saved, and it remained closed when the user manually turned it off.
 */
class MemorySettings(private val file: File) {
    private val _switches = MutableStateFlow(read())
    val switches: StateFlow<MemorySwitches> = _switches.asStateFlow()

    @Synchronized fun update(transform: (MemorySwitches) -> MemorySwitches) {
        val next = transform(_switches.value)
        file.parentFile?.mkdirs()
        file.writeText(buildJsonObject {
            put("useMemory", next.useMemory); put("autoRemember", next.autoRemember); put("learnSkills", next.learnSkills)
            put("rememberTasks", next.rememberTasks); put("inferMemories", next.inferMemories); put("fullMemory", next.fullMemory)
            put(LEARN_DEFAULT_APPLIED, true)
        }.toString())
        _switches.value = next
    }

    private fun read(): MemorySwitches {
        val o = runCatching { Json.parseToJsonElement(file.readText()) as? JsonObject }.getOrNull() ?: return MemorySwitches()
        fun b(k: String, d: Boolean) = (o[k] as? JsonPrimitive)?.booleanOrNull ?: d
        val def = MemorySwitches()
        val upgraded = b(LEARN_DEFAULT_APPLIED, false)
        return MemorySwitches(b("useMemory", def.useMemory), b("autoRemember", def.autoRemember),
            if (upgraded) b("learnSkills", def.learnSkills) else def.learnSkills,
            b("rememberTasks", def.rememberTasks), b("inferMemories", def.inferMemories), b("fullMemory", def.fullMemory))
    }

    private companion object {
        const val LEARN_DEFAULT_APPLIED = "learnDefaultApplied"
    }
}
