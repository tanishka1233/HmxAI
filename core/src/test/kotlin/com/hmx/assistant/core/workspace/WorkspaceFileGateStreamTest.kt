package com.hmx.assistant.core.workspace

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission

class WorkspaceFileGateStreamTest {
    @get:Rule val tmp = TemporaryFolder()
    private val gate = WorkspaceFileGate(NioFdSys)

    @Test fun writesAStreamAndAppliesTheMode() {
        val root = tmp.newFolder("rootfs")
        val body = ByteArray(200_000) { (it % 251).toByte() }
        gate.writeStream(root, "root/.opencode/bin/opencode", 0x1ed /* 0755 */) { it.write(body) }
        val file = root.resolve("root/.opencode/bin/opencode")
        assertArrayEquals(body, file.readBytes())
        val perms = Files.getPosixFilePermissions(file.toPath())
        assertTrue(PosixFilePermission.OWNER_EXECUTE in perms)
        assertTrue(PosixFilePermission.GROUP_READ in perms)
        assertFalse(PosixFilePermission.OTHERS_WRITE in perms)
    }

    @Test fun replacesAnExistingFileWithoutTouchingOtherFiles() {
        val root = tmp.newFolder("rootfs2")
        root.resolve("a").writeText("keep")
        gate.writeStream(root, "bin/opencode", 0x1a4) { it.write("one".toByteArray()) }
        gate.writeStream(root, "bin/opencode", 0x1ed) { it.write("two".toByteArray()) }
        assertEquals("two", root.resolve("bin/opencode").readText())
        assertEquals("keep", root.resolve("a").readText())
    }

    @Test fun aFailingWriterLeavesNoPartialFile() {
        val root = tmp.newFolder("rootfs3")
        try {
            gate.writeStream(root, "bin/opencode") {
                it.write("half".toByteArray())
                throw IOException("boom")
            }
            fail("expected IOException")
        } catch (_: IOException) {
        }
        assertFalse(Files.exists(root.resolve("bin/opencode").toPath()))
        assertTrue(gate.list(root, "bin").isEmpty())
    }

    @Test fun rejectsPathsOutsideTheRoot() {
        val root = tmp.newFolder("rootfs4")
        try {
            gate.writeStream(root, "../escape") { it.write(1) }
            fail("expected SandboxError")
        } catch (_: SandboxError) {
        }
        assertFalse(tmp.root.resolve("escape").exists())
    }
}
