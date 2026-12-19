package com.hmx.assistant.opencode

import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.Base64

class OpenCodeIntegrityException(message: String) : Exception(message)

/**
 * SHA-512 check for the CLI tarball. The npm registry publishes `dist.integrity` as `sha512-<base64>`; the download is
 * hashed on the fly (the file is ~80 MB on disk) so a corrupted or swapped tarball never reaches the root file system.
 */
object OpenCodeIntegrity {
    fun verify(file: File, integrity: String) {
        val expected = expectedDigest(integrity)
        val actual = MessageDigest.getInstance("SHA-512").apply {
            file.inputStream().use { input -> pump(input, this) }
        }.digest()
        if (!MessageDigest.isEqual(expected, actual)) {
            throw OpenCodeIntegrityException("The OpenCode download does not match its published checksum; try again.")
        }
    }

    fun verify(input: InputStream, integrity: String) {
        val expected = expectedDigest(integrity)
        val actual = MessageDigest.getInstance("SHA-512").apply { pump(input, this) }.digest()
        if (!MessageDigest.isEqual(expected, actual)) {
            throw OpenCodeIntegrityException("The OpenCode download does not match its published checksum; try again.")
        }
    }

    private fun expectedDigest(integrity: String): ByteArray {
        val value = integrity.trim()
        if (!value.startsWith("sha512-")) throw OpenCodeIntegrityException("The OpenCode checksum is not SHA-512.")
        return runCatching { Base64.getDecoder().decode(value.removePrefix("sha512-")) }
            .getOrElse { throw OpenCodeIntegrityException("The OpenCode checksum is malformed.") }
    }

    private fun pump(input: InputStream, digest: MessageDigest) {
        val buf = ByteArray(256 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) return
            digest.update(buf, 0, n)
        }
    }
}
