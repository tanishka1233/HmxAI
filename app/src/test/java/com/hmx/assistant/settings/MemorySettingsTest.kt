package com.hmx.assistant.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MemorySettingsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun learnSkillsOnByDefault() {
        assertTrue(MemorySettings(File(tmp.root, "memory.json")).switches.value.learnSkills)
    }

    @Test fun olderSettingsUpgradeOnceThenUserChoiceSticks() {
        val file = File(tmp.root, "memory.json")
        file.writeText("""{"useMemory":true,"autoRemember":false,"learnSkills":false}""")
        val settings = MemorySettings(file)
        assertTrue(settings.switches.value.learnSkills)
        assertFalse(settings.switches.value.autoRemember)
        settings.update { it.copy(learnSkills = false) }
        assertFalse(MemorySettings(file).switches.value.learnSkills)
    }

    @Test fun inferMemoriesOffByDefaultAndSticks() {
        val file = File(tmp.root, "memory.json")
        assertFalse(MemorySettings(file).switches.value.inferMemories)
        file.writeText("""{"useMemory":true,"autoRemember":true,"learnSkills":true}""")
        assertFalse(MemorySettings(file).switches.value.inferMemories)
        val settings = MemorySettings(file)
        settings.update { it.copy(inferMemories = true) }
        assertTrue(MemorySettings(file).switches.value.inferMemories)
        assertTrue(MemorySettings(file).switches.value.autoRemember)
    }

    @Test fun rememberTasksOnByDefaultAndSticks() {
        val file = File(tmp.root, "memory.json")
        file.writeText("""{"useMemory":true,"autoRemember":true,"learnSkills":true}""")
        assertTrue(MemorySettings(file).switches.value.rememberTasks)
        val settings = MemorySettings(file)
        settings.update { it.copy(rememberTasks = false) }
        assertFalse(MemorySettings(file).switches.value.rememberTasks)
    }

    @Test fun taskMemoryRequiresBothSwitchesAndKeepsTheStoredPreference() {
        val file = File(tmp.root, "memory.json")
        file.writeText("""{"useMemory":false}""")
        val settings = MemorySettings(file)
        assertTrue(settings.switches.value.rememberTasks)
        assertFalse(settings.switches.value.taskMemoryEnabled)
        settings.update { it.copy(useMemory = true) }
        assertTrue(settings.switches.value.taskMemoryEnabled)
        settings.update { it.copy(rememberTasks = false) }
        assertFalse(MemorySettings(file).switches.value.taskMemoryEnabled)
    }

    @Test fun fullMemoryIsAnExplicitPersistedOptIn() {
        val file = tmp.root.resolve("memory-settings.json")
        assertFalse(MemorySettings(file).switches.value.fullMemory)
        MemorySettings(file).update { it.copy(fullMemory = true) }
        assertTrue(MemorySettings(file).switches.value.fullMemory)
    }
}
