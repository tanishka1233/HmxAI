package com.hmx.assistant.cap.root

import com.hmx.assistant.core.cap.root.RootRun
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class RootCommandsTest {
    /** If you turn off the setting after the task has obtained the port, the old port cannot be re-activated su, nor can it be recorded as authorization denied. */
    @Test
    fun turningTheSettingOffStopsAnExistingPort() = runBlocking {
        var suCalls = 0
        var refusalCalls = 0
        val commands = RootCommands(
            su = { suCalls++; "/system/xbin/su" },
            allowed = { false },
            refused = { refusalCalls++ },
        )

        assertEquals(RootRun.Denied, commands.run("id", 1_000))
        assertEquals(0, suCalls)
        assertEquals(0, refusalCalls)
    }
}
