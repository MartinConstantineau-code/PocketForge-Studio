package com.example.data.local

import android.content.Context
import android.util.Base64
import com.example.crypto.KeystoreCryptoEngine
import java.security.SecureRandom

/**
 * Provides the random 256-bit SQLCipher passphrase for the project database.
 *
 * The passphrase is generated once on first launch, wrapped (encrypted) with the
 * AndroidKeyStore-backed AES-256-GCM key from [KeystoreCryptoEngine], and only the
 * wrapped form is persisted in private shared preferences. The raw passphrase therefore
 * never touches disk and cannot be read off a backup or a rooted file copy without the
 * device keystore key.
 */
object DatabasePassphraseProvider {
    private const val PREFS_NAME = "forgelocal_db_passphrase_store"
    private const val KEY_CIPHER = "passphrase_cipher"
    private const val KEY_IV = "passphrase_iv"

    @Synchronized
    fun getOrCreatePassphrase(context: Context): ByteArray {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val crypto = KeystoreCryptoEngine()
        val storedCipher = prefs.getString(KEY_CIPHER, null)
        val storedIv = prefs.getString(KEY_IV, null)
        if (storedCipher != null && storedIv != null) {
            try {
                return Base64.decode(crypto.decrypt(storedCipher, storedIv), Base64.NO_WRAP)
            } catch (e: Exception) {
                throw IllegalStateException(
                    "The database passphrase could not be unwrapped. The device keystore key " +
                        "may have been invalidated; existing encrypted data cannot be recovered.",
                    e
                )
            }
        }
        if (storedCipher != null || storedIv != null) {
            throw IllegalStateException("Incomplete key metadata. Existing data preserved.")
        }
        // A pre-existing database is legitimate exactly when it is a pre-encryption
        // plaintext database: the recoverable migration in LegacyDatabaseMigration will
        // convert it before first use. An encrypted database without key metadata is
        // unrecoverable and must fail loudly rather than be replaced.
        val dbFile = context.getDatabasePath("forgelocal_encrypted_studio.db")
        if (dbFile.exists() && !LegacyDatabaseMigration.isPlaintextSqlite(dbFile)) {
            throw IllegalStateException(
                "The database exists in encrypted form but its key metadata is missing. " +
                    "Existing data preserved; no replacement was made."
            )
        }
        val raw = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val encrypted = crypto.encrypt(Base64.encodeToString(raw, Base64.NO_WRAP))
        check(prefs.edit()
            .putString(KEY_CIPHER, encrypted.cipherTextBase64)
            .putString(KEY_IV, encrypted.ivBase64)
            .commit()) { "Could not persist database credentials" }
        return raw
    }
}
