package com.hmx.assistant.cap.sandbox

import com.hmx.assistant.core.workspace.SandboxTree
import com.hmx.assistant.core.cap.sandbox.SandboxPathContract
import com.hmx.assistant.core.cap.sandbox.SandboxPort
import com.hmx.assistant.core.cap.sandbox.SandboxStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The path rule of AndroidSandbox is run on JVM: the directory is changed to a temporary directory, and the process cannot be started. */
class AndroidSandboxContractTest : SandboxPathContract() {
    private val tmp: File = Files.createTempDirectory("android-sandbox").toFile()
    private fun dirs() = SandboxDirs(File(tmp, "files/sandbox"), File(tmp, "cache/proot-tmp"), File(tmp, "lib"), JVM_GATE, SandboxTree())
    override fun sandbox(): SandboxPort = AndroidSandbox(dirs(), { SandboxStatus.Ready(false) }, { emptyList() })
    override fun outsideDir(): File = File(tmp, "outside").apply { mkdirs() }

    // Reading files, searching files, and checking upload paths do not have the permission to write the tree: if they create the workspace directory smoothly, the last rmdir will be ENOTEMPTY when the reset is halfway deleted.
    @Test fun lookingUpPathsNeverCreatesTheWorkspace() {
        val sb = AndroidSandbox(dirs(), { SandboxStatus.Ready(false) }, { emptyList() })
        assertNotNull(sb.hostRoot("fresh", "/workspace/a.txt", forWrite = false))
        sb.uploadCheck("fresh", "/workspace/a.txt")
        assertFalse(dirs().workspace(WorkspaceKey.Conversation("fresh")).exists())
        assertFalse(dirs().work.exists())
    }
}
