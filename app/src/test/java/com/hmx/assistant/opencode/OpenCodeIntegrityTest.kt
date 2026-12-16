package com.hmx.assistant.opencode

import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.util.Base64

class OpenCodeIntegrityTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun integrity(bytes: ByteArray): String =
        "sha512-" + Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-512").digest(bytes))

    @Test
    fun acceptsAMatchingTarball() {
        val bytes = "opencode tarball".toByteArray()
        val file = tmp.newFile("oc.tgz").apply { writeBytes(bytes) }
        OpenCodeIntegrity.verify(file, integrity(bytes))
        OpenCodeIntegrity.verify(ByteArrayInputStream(bytes), integrity(bytes))
    }

    @Test
    fun rejectsATarballThatWasSwapped() {
        val file = tmp.newFile("oc.tgz").apply { writeBytes("tampered".toByteArray()) }
        assertThrows(OpenCodeIntegrityException::class.java) {
            OpenCodeIntegrity.verify(file, integrity("opencode tarball".toByteArray()))
        }
        assertThrows(OpenCodeIntegrityException::class.java) {
            OpenCodeIntegrity.verify(ByteArrayInputStream("tampered".toByteArray()), integrity("opencode tarball".toByteArray()))
        }
    }

    @Test
    fun rejectsADifferentAlgorithmOrBrokenBase64() {
        val file = tmp.newFile("oc.tgz").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        assertThrows(OpenCodeIntegrityException::class.java) { OpenCodeIntegrity.verify(file, "sha256-abcdef") }
        assertThrows(OpenCodeIntegrityException::class.java) { OpenCodeIntegrity.verify(file, "sha512-***") }
    }
}
