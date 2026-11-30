package com.hmx.assistant.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.KeyGenerator

class McpSettingsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private fun settings() = McpSettings(tmp.root, AesGcmKeyCipher { key })

    @Test fun offByDefaultAndTheSwitchSurvivesARestart() {
        assertFalse(settings().enabled.value)
        assertEquals(McpSettings.DEFAULT_PORT, settings().port)
        settings().setEnabled(true)
        assertTrue(settings().enabled.value)
        settings().setEnabled(false)
        assertFalse(settings().enabled.value)
    }

    @Test fun historyConsentIsOffForOldSettingsAndPersistsIndependently() {
        val original = settings()
        original.setEnabled(true)
        assertFalse(original.historyEnabled.value)
        original.setHistoryEnabled(true)
        assertTrue(settings().historyEnabled.value)
        original.setEnabled(false)
        assertTrue(settings().historyEnabled.value)
        original.setHistoryEnabled(false)
        assertFalse(settings().historyEnabled.value)
        assertFalse(settings().enabled.value)
    }

    @Test fun unreadableFileMeansOff() {
        tmp.root.resolve("mcp.json").writeText("{oops")
        assertFalse(settings().enabled.value)
    }

    @Test fun tokenIsRandomStableAndStoredEncrypted() {
        val token = settings().token()
        assertTrue(token.length >= 40)
        assertEquals(token, settings().token())
        // The file contains cipher text and the original text cannot be read.
        val raw = tmp.root.resolve("mcp-token.bin").readBytes()
        assertFalse(String(raw, Charsets.ISO_8859_1).contains(token))
        // If you change the key (for example, the keystore is gone after reinstallation) and the old token cannot be read, another one will be generated.
        val other = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        assertNotEquals(token, McpSettings(tmp.root, AesGcmKeyCipher { other }).token())
    }

    @Test fun regenerateReplacesTheToken() {
        val s = settings()
        val old = s.token()
        val fresh = s.regenerate()
        assertNotEquals(old, fresh)
        assertEquals(fresh, s.token())
        assertEquals(fresh, settings().token())
    }

    @Test fun portChangePersistsAndReloads() {
        val s = settings()
        assertEquals(McpSettings.DEFAULT_PORT, s.port)
        s.setPort(9123)
        assertEquals(9123, s.port)
        // Rereading (next startup) remains the same, and other settings such as switches are not affected.
        s.setEnabled(true)
        val reloaded = settings()
        assertEquals(9123, reloaded.port)
        assertTrue(reloaded.enabled.value)
    }

    @Test fun portOutsideRangeIsRejected() {
        val s = settings()
        for (bad in listOf(1023, 65536, 0, -1)) {
            try {
                s.setPort(bad); fail("port $bad should be rejected")
            } catch (_: IllegalArgumentException) {}
        }
        assertEquals(McpSettings.DEFAULT_PORT, s.port)
        assertEquals(McpSettings.DEFAULT_PORT, settings().port)
    }

    @Test fun handEditedPortInFileStillRead() {
        // You can only manually edit port in mcp.json before making changes; continue to read this kind of stock configuration.
        tmp.root.resolve("mcp.json").writeText("""{"enabled":false,"port":9123,"historyEnabled":false}""")
        assertEquals(9123, settings().port)
    }
}
