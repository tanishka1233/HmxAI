package com.hmx.assistant.cap.phone.shell.adb

import android.content.Context
import android.net.ssl.SSLSockets
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import com.hmx.assistant.core.device.adb.AdbIdentity
import com.hmx.assistant.core.device.adb.AdbIdentitySource
import com.hmx.assistant.core.device.adb.AdbKeyStore
import com.hmx.assistant.core.device.adb.AdbTls
import com.hmx.assistant.core.device.adb.KeyingMaterialExporter
import com.hmx.assistant.core.device.adb.WrappedKeyFile
import java.io.File
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.net.ssl.SSLException

/** The adb identity and TLS: key on Android are wrapped with the AES key in Keystore and placed in the App private directory; export the key through the platform TLS. */
object AndroidAdb {
    private const val KEYSTORE = "AndroidKeyStore"
    private const val WRAP_ALIAS = "mika_adb_key_wrap"
    private const val TAG = "MaxAdbKey"

    // When exporting on the device side without context;TLS 1.3, empty context will have the same result as without context (RFC 8446 §7.5
    // The platform export interface requires Android 12; the built-in shell itself is only enabled in 12
    val exporter = KeyingMaterialExporter { socket, label, length ->
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) throw SSLException("keying material export needs Android 12")
        SSLSockets.exportKeyingMaterial(socket, label, ByteArray(0), length) ?: throw SSLException("keying material export failed")
    }

    @Volatile private var source: AdbIdentitySource? = null

    /** The only source of identity in this process: pairing and connection are obtained from here, and the same key is obtained. */
    fun identities(context: Context): AdbIdentitySource = source ?: synchronized(this) {
        source ?: AdbIdentitySource(keyStore(context), { "hmx@${Build.MODEL}" }) { msg, e -> Log.w(TAG, msg, e) }.also { source = it }
    }

    /** The identity used for connection; [com.hmx.assistant.core.device.adb.AdbKeyUnreadableException] is thrown when the stored key cannot be read. */
    fun identity(context: Context): AdbIdentity = identities(context).forConnect()

    /** Identity for pairing: Replace with a new one if the stored key cannot be read (see [AdbIdentitySource.forPairing]). */
    fun pairingIdentity(context: Context): AdbIdentity = identities(context).forPairing()

    fun tls(identity: AdbIdentity) = AdbTls(identity, exporter)

    /** Delete the key and the cache in this process (for "unpairing"); the authorization record on the device must be revoked by the user in the system settings. */
    fun forget(context: Context) = identities(context).forget()

    /** Key file + the Keystore key that wraps it: both are deleted when cleared. */
    private fun keyStore(context: Context): AdbKeyStore {
        val file = WrappedKeyFile(File(context.applicationContext.noBackupFilesDir, "adb/adbkey.bin")) { wrappingKey() }
        return object : AdbKeyStore by file {
            override fun clear() {
                file.clear()
                runCatching { KeyStore.getInstance(KEYSTORE).apply { load(null) }.deleteEntry(WRAP_ALIAS) }
            }
        }
    }

    private fun wrappingKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getKey(WRAP_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(WRAP_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }
}
