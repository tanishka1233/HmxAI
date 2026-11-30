package com.hmx.assistant.proactive

import com.hmx.assistant.settings.KeyCipher
import java.io.IOException
import javax.crypto.AEADBadTagException
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationException
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * This save was written in a newer version: the current code does not recognize how it is written. Keep the read layer as it is, without reading it in, changing it, or saving it as a separate file; you can still read it after switching back to the new version.
 * (Delete whatever the user wants to delete: "Clear All" will delete the entire save that cannot be read, regardless of the reason why it cannot be read.)
 */
class NewerStoreVersion(val found: Int, val known: Int) : IOException("store written by a newer version: $found > $known")

/**
 * The common reading method for the four encrypted saves of the active ability (topics, contacts, original text of notifications, and summary at all levels): Distinguish between "the file is indeed corrupted" and "cannot be read at this time."
 *
 * It is considered bad only if the evidence can be obtained: the authentication has not passed (the ciphertext has been changed, or the key has been changed, and it can no longer be decrypted), and it is too short to be a ciphertext.
 * Any other errors will be considered as being unable to be read at this time, and will be thrown as usual, and the file will not move:
 * - The keystore is busy, an error occurs when retrieving the key IO, and it is not unlocked... These do not mean that the ciphertext is corrupted;
 * - It’s not bad if you unlock it but can’t read it: it’s authenticated, which means this is the one written by MAX. If you can’t read it, it’s probably written by another version.
 * (The enumeration value added in the new version, the changed writing method), it can still be read if it is changed to a version that can read it, but it will be gone if it is deleted.
 * On the other hand (only a few exceptions are recognized as "cannot be read", and the rest are deleted or saved as bad files), a IO error when retrieving the key can delete the two-year monthly summary.
 *
 * Version number: The outermost layer of each save is written as `version` ([write] is always written, regardless of the default value of the data class - the default value will be omitted during serialization).
 * When reading, look at it first, and then read into the data class: if it is newer than what you recognize now, throw [NewerStoreVersion]. If you don’t read it first, the new version of the file will probably still be readable.
 * (Unknown fields are ignored). The next time you save, you will rewrite it according to the old writing method, and the things added in the new version will be gone. If the version number is not written, it will be counted as 1.
 */
internal object StoreCodec {
    val json = Json { ignoreUnknownKeys = true }

    private const val VERSION = "version"

    /** Plain text for saving: [data] content, with [version] on the outermost layer. */
    fun <T> write(serializer: SerializationStrategy<T>, data: T, version: Int): ByteArray {
        val body = json.encodeToJsonElement(serializer, data) as JsonObject
        return JsonObject(mapOf(VERSION to JsonPrimitive(version)) + (body - VERSION)).toString().toByteArray(Charsets.UTF_8)
    }

    /**
     * Read it out; the file is indeed broken and is null (the caller deletes it or saves it as another file). Those that cannot be read at this time are thrown out as usual;
     * Version newer than [known] throws [NewerStoreVersion].
     */
    fun <T> read(bytes: ByteArray, cipher: KeyCipher, serializer: DeserializationStrategy<T>, known: Int): T? {
        val plain = try {
            cipher.decrypt(bytes)
        } catch (e: AEADBadTagException) {
            return null
        } catch (e: IllegalArgumentException) {
            // Too short to fit IV and the certification tag
            return null
        }
        // If it cannot be read, it will be thrown as usual (SerializationException), and the file will not move.
        val root = json.parseToJsonElement(plain.toString(Charsets.UTF_8)) as? JsonObject ?: throw SerializationException("store is not an object")
        val version = when (val v = root[VERSION]) {
            null -> 1
            else -> (v as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull ?: throw SerializationException("store version is not a number")
        }
        if (version > known) throw NewerStoreVersion(version, known)
        return json.decodeFromJsonElement(serializer, root)
    }
}
