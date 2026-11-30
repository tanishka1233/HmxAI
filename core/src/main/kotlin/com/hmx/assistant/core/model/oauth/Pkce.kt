package com.hmx.assistant.core.model.oauth

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * PKCE(RFC 7636) and the random value used for callback verification. It is newly generated every time you log in and is not saved.
 * The check string uses base64url to write 32 random bytes (43 characters, falling between 43-128 required by the specification, and the characters are all within the allowed range).
 */
object Pkce {
    private val random = SecureRandom()

    /** New check string (code_verifier). */
    fun verifier(bytes: Int = 32): String = randomString(bytes)

    /** The S256: check string SHA-256, base64url does not have padding. */
    fun challenge(verifier: String): String =
        b64url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    /** The random string (state) that is used to identify whether this is the login is returned as it is in the callback. */
    fun state(): String = randomString(24)

    private fun randomString(bytes: Int): String = ByteArray(bytes).also(random::nextBytes).let(::b64url)

    private fun b64url(b: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(b)
}
